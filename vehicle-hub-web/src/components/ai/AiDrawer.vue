<script setup lang="ts">
import { computed, nextTick, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { aiApi } from '@/api/ai'
import { useAppStore } from '@/stores/app'
import { useAiStore } from '@/stores/ai'
import type { Id } from '@/types/common'
import type { ActionView, AgentEvent, ConversationView, MessageView } from '@/types/ai'
import { formatRelative } from '@/utils/format'
import ActionCard from './ActionCard.vue'
import AiDisabledAlert from './AiDisabledAlert.vue'
import MarkdownText from './MarkdownText.vue'
import JsonBlock from '@/components/common/JsonBlock.vue'

/**
 * 平台助手：任意页面右上角呼出的抽屉。流式显示回答；工具调用过程可以展开看；
 * Agent 想做的写操作显示成待确认卡片，人点了才执行。
 */
interface ToolStep {
  callId: string
  tool: string
  arguments: unknown
  outcome?: 'DATA' | 'ACTION' | 'ERROR'
  summary?: string
  durationMs?: number
}

interface ChatItem {
  role: 'user' | 'assistant'
  text: string
  tools: ToolStep[]
  actions: ActionView[]
  error?: string
  streaming?: boolean
}

const { t } = useI18n()
/** 模型中途停止的原因，文案在 ai.drawer.stop.<原因> */
const STOP_REASONS: string[] = ['STEP_LIMIT', 'TOKEN_BUDGET', 'TIMEOUT', 'TRUNCATED', 'REFUSED']
const SUGGESTION_KEYS = ['online', 'topAlarms', 'lastLocation', 'offline1h', 'command'] as const

const app = useAppStore()
const ai = useAiStore()
const items = ref<ChatItem[]>([])
const input = ref('')
const conversationId = ref<Id>()
/** 会话标题：新会话时为空，界面上显示默认名（随语言变） */
const title = ref('')
const displayTitle = computed(() => title.value || t('ai.drawer.defaultTitle'))
const busy = ref(false)
const history = shallowRef<ConversationView[]>([])
const historyVisible = ref(false)
const scroller = ref<HTMLDivElement>()
let abort: AbortController | null = null

const ready = computed(() => ai.status?.enabled && ai.status.chatReady)

function scrollDown() {
  void nextTick(() => scroller.value?.scrollTo({ top: scroller.value.scrollHeight }))
}

function onEvent(item: ChatItem, e: AgentEvent) {
  switch (e.type) {
    case 'start':
      conversationId.value = e.conversationId
      title.value = e.title || title.value
      break
    case 'delta':
      item.text += e.text
      break
    case 'tool_call':
      item.tools.push({ callId: e.callId, tool: e.tool, arguments: e.arguments })
      break
    case 'tool_result': {
      const step = item.tools.find((s) => s.callId === e.callId)
      if (step) Object.assign(step, { outcome: e.outcome, summary: e.summary, durationMs: e.durationMs })
      if (e.action) item.actions.push(e.action)
      break
    }
    case 'final':
      // 流式文本可能被截断，以 final 的完整文本为准
      if (e.text) item.text = e.text
      if (e.stop !== 'FINISHED')
        item.error = STOP_REASONS.includes(e.stop) ? t(`ai.drawer.stop.${e.stop}`) : e.stop
      break
    case 'error':
      item.error = e.message
      break
    case 'done':
      break
  }
  scrollDown()
}

async function send(text = input.value) {
  const message = text.trim()
  if (!message || busy.value) return
  input.value = ''
  items.value.push({ role: 'user', text: message, tools: [], actions: [] })
  items.value.push({ role: 'assistant', text: '', tools: [], actions: [], streaming: true })
  // 推进数组后再取出，拿到的是响应式代理，流式更新才能刷新界面
  const item = items.value[items.value.length - 1]!
  scrollDown()
  busy.value = true
  abort = new AbortController()
  try {
    await aiApi.chat({ conversationId: conversationId.value, message }, (e) => onEvent(item, e), abort.signal)
  } catch (e) {
    if ((e as Error).name !== 'AbortError') item.error = (e as Error).message
    else item.error = t('ai.drawer.stopped')
  } finally {
    item.streaming = false
    busy.value = false
    abort = null
  }
}

function stop() {
  abort?.abort()
}

function newConversation() {
  stop()
  items.value = []
  conversationId.value = undefined
  title.value = ''
}

async function openHistory() {
  historyVisible.value = true
  history.value = (await aiApi.conversations({ page: 1, size: 30 }).catch(() => null))?.items ?? []
}

/** 把存档的消息还原成界面上的对话（工具结果挂到上一条助手消息下） */
async function loadConversation(c: ConversationView) {
  historyVisible.value = false
  stop()
  const messages: MessageView[] = await aiApi.messages(c.id)
  const restored: ChatItem[] = []
  let current: ChatItem | null = null
  for (const m of messages) {
    if (m.role === 'USER') {
      current = null
      // 去掉保存时加在前面的上下文行（当前时间、用户）
      restored.push({
        role: 'user',
        text: (m.content ?? '').replace(/^\[当前时间[^\]]*\]\n/, ''), // i18n-ignore
        tools: [],
        actions: [],
      })
    } else if (m.role === 'ASSISTANT') {
      if (!current) {
        current = { role: 'assistant', text: '', tools: [], actions: [] }
        restored.push(current)
      }
      if (m.content) current.text += (current.text ? '\n\n' : '') + m.content
      m.toolCalls?.forEach((call) =>
        current!.tools.push({ callId: call.id, tool: call.name, arguments: call.arguments }),
      )
    } else if (current) {
      const step = current.tools.find((s) => s.callId === m.toolCallId)
      if (step)
        Object.assign(step, {
          outcome: m.error ? 'ERROR' : m.actionId ? 'ACTION' : 'DATA',
          summary: m.content?.slice(0, 200),
        })
      if (m.actionId) {
        const target = current
        void aiApi
          .action(m.actionId)
          .then((a) => target.actions.push(a))
          .catch(() => undefined)
      }
    }
  }
  items.value = restored
  conversationId.value = c.id
  title.value = c.title
  scrollDown()
}

async function removeConversation(c: ConversationView) {
  await aiApi.removeConversation(c.id)
  history.value = history.value.filter((h) => h.id !== c.id)
  if (conversationId.value === c.id) newConversation()
}

function replaceAction(item: ChatItem, updated: ActionView) {
  const i = item.actions.findIndex((a) => a.id === updated.id)
  if (i >= 0) item.actions[i] = updated
}

function onKeydown(evt: Event | KeyboardEvent) {
  const e = evt as KeyboardEvent
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault()
    void send()
  }
}

// 打开时：刷新功能状态；别的页面通过 ai.ask() 带过来的问题直接发送
watch(
  () => app.aiDrawerOpen,
  async (open) => {
    if (!open) return
    await ai.loadStatus(true)
    const q = ai.take()
    if (q) {
      newConversation()
      void send(q.text)
    } else if (app.aiDraft) {
      // 只预填不发送，等用户补全要做什么
      input.value = app.aiDraft
      app.aiDraft = ''
    }
  },
)
</script>

<template>
  <el-drawer v-model="app.aiDrawerOpen" size="520px" :with-header="false" class="ai-drawer">
    <div class="chat">
      <header class="chat__head">
        <el-icon :size="18" color="var(--el-color-primary)"><MagicStick /></el-icon>
        <span class="ellipsis flex-1">{{ displayTitle }}</span>
        <el-button text size="small" :title="t('ai.drawer.history')" @click="openHistory">
          <el-icon><Clock /></el-icon>
        </el-button>
        <el-button text size="small" :title="t('ai.drawer.newChat')" @click="newConversation">
          <el-icon><Plus /></el-icon>
        </el-button>
        <el-button text size="small" :title="t('common.action.close')" @click="app.aiDrawerOpen = false">
          <el-icon><Close /></el-icon>
        </el-button>
      </header>
      <AiDisabledAlert need="chat" />
      <div ref="scroller" class="chat__body">
        <div v-if="!items.length" class="chat__welcome">
          <p>{{ t('ai.drawer.welcome') }}</p>
          <el-button
            v-for="k in SUGGESTION_KEYS"
            :key="k"
            size="small"
            round
            :disabled="!ready"
            @click="send(t(`ai.drawer.suggestion.${k}`))"
          >
            {{ t(`ai.drawer.suggestion.${k}`) }}
          </el-button>
          <p class="chat__hint">{{ t('ai.drawer.commandHint') }}</p>
        </div>
        <div v-for="(item, i) in items" :key="i" class="msg" :class="item.role">
          <div v-if="item.role === 'user'" class="msg__bubble">{{ item.text }}</div>
          <template v-else>
            <el-collapse v-if="item.tools.length" class="msg__tools">
              <el-collapse-item :title="t('ai.drawer.toolCalls', { n: item.tools.length })">
                <div v-for="step in item.tools" :key="step.callId" class="tool">
                  <div class="tool__head">
                    <el-icon v-if="!step.outcome" class="is-loading"><Loading /></el-icon>
                    <el-icon v-else-if="step.outcome === 'ERROR'" color="var(--el-color-danger)">
                      <CircleClose />
                    </el-icon>
                    <el-icon v-else color="var(--el-color-success)"><CircleCheck /></el-icon>
                    <span class="mono">{{ step.tool }}</span>
                    <span v-if="step.durationMs != null" class="muted">{{ step.durationMs }} ms</span>
                  </div>
                  <JsonBlock :value="step.arguments" max-height="100px" />
                  <div v-if="step.summary" class="tool__summary muted">{{ step.summary }}</div>
                </div>
              </el-collapse-item>
            </el-collapse>
            <MarkdownText v-if="item.text" :text="item.text" />
            <div v-else-if="item.streaming" class="muted">
              <el-icon class="is-loading"><Loading /></el-icon>
              {{ t('ai.drawer.thinking') }}
            </div>
            <ActionCard
              v-for="a in item.actions"
              :key="a.id"
              :action="a"
              @updated="(u) => replaceAction(item, u)"
            />
            <el-alert
              v-if="item.error"
              :title="item.error"
              type="warning"
              :closable="false"
              class="msg__error"
            />
          </template>
        </div>
      </div>
      <footer class="chat__input">
        <el-input
          v-model="input"
          type="textarea"
          :autosize="{ minRows: 2, maxRows: 6 }"
          maxlength="4000"
          :disabled="!ready"
          :placeholder="t('ai.drawer.placeholder')"
          @keydown="onKeydown"
        />
        <el-button v-if="busy" type="danger" plain @click="stop">
          <el-icon><VideoPause /></el-icon>
          {{ t('ai.drawer.stopButton') }}
        </el-button>
        <el-button v-else type="primary" :disabled="!input.trim() || !ready" @click="send()">
          <el-icon><Promotion /></el-icon>
          {{ t('common.action.send') }}
        </el-button>
      </footer>
    </div>

    <el-dialog v-model="historyVisible" :title="t('ai.drawer.history')" width="440px" append-to-body>
      <el-empty v-if="!history.length" :description="t('ai.drawer.noHistory')" :image-size="56" />
      <div v-for="c in history" :key="c.id" class="history" @click="loadConversation(c)">
        <span class="ellipsis flex-1">{{ c.title }}</span>
        <span class="muted">{{ formatRelative(c.lastActiveAt) }}</span>
        <el-button link type="danger" @click.stop="removeConversation(c)">
          <el-icon><Delete /></el-icon>
        </el-button>
      </div>
    </el-dialog>
  </el-drawer>
</template>

<style scoped lang="scss">
.chat {
  display: flex;
  flex-direction: column;
  gap: 8px;
  height: 100%;

  &__head {
    display: flex;
    gap: 6px;
    align-items: center;
    padding-bottom: 8px;
    font-weight: 600;
    border-bottom: 1px solid var(--vh-border);
  }

  &__body {
    flex: 1;
    min-height: 0;
    padding-right: 4px;
    overflow-y: auto;
  }

  &__welcome {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    padding: 20px 4px;
    color: var(--el-text-color-secondary);

    .chat__hint {
      margin-top: 8px;
      font-size: 12px;
      line-height: 1.7;
    }

    p {
      width: 100%;
      margin: 0 0 8px;
      font-size: 13px;
    }

    .el-button {
      margin: 0;
    }
  }

  &__input {
    display: flex;
    gap: 8px;
    align-items: flex-end;
  }
}

.msg {
  margin: 10px 0;

  &.user {
    display: flex;
    justify-content: flex-end;
  }

  &__bubble {
    max-width: 85%;
    padding: 8px 12px;
    font-size: 13.5px;
    color: #fff;
    white-space: pre-wrap;
    background: var(--el-color-primary);
    border-radius: 10px 10px 2px 10px;
  }

  &__tools {
    margin-bottom: 6px;
    --el-collapse-header-height: 30px;
    --el-collapse-header-font-size: 12.5px;
  }

  &__error {
    margin-top: 6px;
  }
}

.tool {
  padding: 6px 0;
  border-bottom: 1px dashed var(--vh-border);

  &__head {
    display: flex;
    gap: 6px;
    align-items: center;
    margin-bottom: 4px;
    font-size: 12.5px;
  }

  &__summary {
    margin-top: 4px;
    font-size: 12px;
  }
}

.history {
  display: flex;
  gap: 8px;
  align-items: center;
  padding: 8px 6px;
  cursor: pointer;
  border-radius: 4px;

  &:hover {
    background: var(--el-fill-color-light);
  }
}
</style>
