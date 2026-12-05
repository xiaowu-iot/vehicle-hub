<script setup lang="ts">
import { computed, h, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { ParamValue, ParamValues } from '@/types/terminalOps'
import { formatTime } from '@/utils/format'
import {
  displayValue,
  hexId,
  paramLabel,
  parseParamReply,
  PARAM_GROUPS,
  sameValue,
  VIDEO_PARAM_IDS,
} from '@/utils/terminalParams'
import { useTerminalOps } from './context'
import ParamField from './ParamField.vue'
import RawParams from './RawParams.vue'

/**
 * 参数设置：0x8104 读全部 / 0x8106 按 ID 读 → 分组表单编辑 → 只把改过的参数用 0x8103 写回。
 * 读出来的值和待保存的修改分开存，改回原值就不算修改。
 */
const { t } = useI18n()
const ops = useTerminalOps()

const loaded = ref<ParamValues>({})
const edits = ref<ParamValues>({})
const readAt = ref<string>()
const group = ref(PARAM_GROUPS[0]!.key)

/** 当前版本下可见的参数（服务器地址、端口的写法分版本） */
const groups = computed(() =>
  PARAM_GROUPS.map((g) => ({
    ...g,
    params: g.params.filter((p) => !p.version || p.version === ops.version.value),
  })),
)
const currentIds = computed(
  () => groups.value.find((g) => g.key === group.value)?.params.map((p) => p.id) ?? [],
)
const changedIds = computed(() => Object.keys(edits.value).map(Number))
const loadedCount = computed(() => Object.keys(loaded.value).length)

const valueOf = (id: number) => (id in edits.value ? edits.value[id] : loaded.value[id])

function setValue(id: number, value: ParamValue | undefined) {
  const next = { ...edits.value }
  if (value === undefined || sameValue(value, loaded.value[id])) delete next[id]
  else next[id] = value
  edits.value = next
}

const changedIn = (ids: number[]) => ids.filter((id) => id in edits.value).length

/** @param ids 为空读全部（0x8104），否则按 ID 读（0x8106） */
async function read(ids: number[] = []) {
  const record = await ops.send({ type: 'QUERY_PARAMETERS', ids })
  if (record?.status !== 'SUCCESS') return
  const values = parseParamReply(record.replyBody)
  loaded.value = ids.length ? { ...loaded.value, ...values } : values
  // 读回来的值和待保存的一样时，这项就不再算修改
  edits.value = Object.fromEntries(
    Object.entries(edits.value).filter(([id, v]) => !sameValue(v, loaded.value[Number(id)])),
  )
  readAt.value = record.repliedAt ?? record.sentAt
  const missing = ids.filter((id) => !(id in values))
  if (missing.length)
    ElMessage.info(t('terminalOps.params.notReturned', { ids: missing.map(hexId).join(', ') }))
  else ElMessage.success(t('terminalOps.params.readDone', { n: Object.keys(values).length }))
}

const readGroup = () => read(currentIds.value)

/** 改了服务器参数，终端可能断开并连到别的平台 */
const SERVER_IDS = [0x0010, 0x0011, 0x0012, 0x0013, 0x0017, 0x0018, 0x0019, 0x0023, 0x0026]

async function save() {
  const ids = changedIds.value
  if (!ids.length) return
  const version = ops.version.value
  const list = h(
    'ul',
    { class: 'ops-change-list' },
    ids.map((id) =>
      h('li', [
        h('b', paramLabel(id, version)),
        h('span', { class: 'muted' }, ` ${hexId(id)}  `),
        h(
          'span',
          `${displayValue(id, loaded.value[id], version)} → ${displayValue(id, edits.value[id], version)}`,
        ),
      ]),
    ),
  )
  const warning = ids.some((id) => SERVER_IDS.includes(id))
    ? h('p', { class: 'text-danger' }, t('terminalOps.params.serverWarning'))
    : null
  try {
    await ElMessageBox.confirm(
      h('div', [h('p', t('terminalOps.params.confirmSave', { n: ids.length })), list, warning]),
      t('terminalOps.params.confirmTitle'),
      {
        type: warning ? 'warning' : 'info',
        confirmButtonText: t('terminalOps.params.write'),
        cancelButtonText: t('common.action.cancel'),
      },
    )
  } catch {
    return
  }
  const parameters = Object.fromEntries(ids.map((id) => [String(id), edits.value[id]!]))
  const record = await ops.send({ type: 'SET_PARAMETERS', parameters })
  if (record?.status !== 'SUCCESS') return
  loaded.value = { ...loaded.value, ...edits.value }
  edits.value = {}
  ElMessage.success(t('terminalOps.params.saved'))
}

function discard() {
  edits.value = {}
}

defineExpose({ read })
</script>

<template>
  <div class="ops-params">
    <div class="ops-toolbar">
      <div class="ops-toolbar__left">
        <el-button
          type="primary"
          plain
          :disabled="!ops.online.value"
          :loading="ops.sending.value"
          @click="read()"
        >
          <el-icon><Download /></el-icon>
          {{ t('terminalOps.params.readAll') }}
        </el-button>
        <el-button
          v-if="group !== 'advanced'"
          :disabled="!ops.online.value || ops.sending.value"
          @click="readGroup"
        >
          {{ t('terminalOps.params.readGroup') }}
        </el-button>
        <span v-if="readAt" class="muted ops-toolbar__meta">
          {{ t('terminalOps.params.readAt', { time: formatTime(readAt, 'HH:mm:ss'), n: loadedCount }) }}
        </span>
        <span v-else class="muted ops-toolbar__meta">{{ t('terminalOps.params.notReadYet') }}</span>
      </div>
      <div class="ops-toolbar__right">
        <el-button :disabled="!changedIds.length" @click="discard">
          {{ t('terminalOps.params.discard') }}
        </el-button>
        <el-button
          type="primary"
          :disabled="!changedIds.length || !ops.online.value || ops.sending.value"
          @click="save"
        >
          <el-icon><Upload /></el-icon>
          {{ t('terminalOps.params.save', { n: changedIds.length }) }}
        </el-button>
      </div>
    </div>

    <el-tabs v-model="group" tab-position="left" class="ops-params__tabs">
      <el-tab-pane v-for="g in groups" :key="g.key" :name="g.key">
        <template #label>
          <span class="ops-params__tab">
            {{ t(`terminalOps.group.${g.key}`) }}
            <el-badge
              v-if="changedIn(g.params.map((p) => p.id))"
              :value="changedIn(g.params.map((p) => p.id))"
              type="warning"
            />
          </span>
        </template>
        <p class="muted ops-params__desc">{{ t(`terminalOps.groupHelp.${g.key}`) }}</p>
        <el-form label-width="200px" class="ops-params__form" @submit.prevent>
          <el-form-item v-for="p in g.params" :key="`${p.id}-${p.key}`">
            <template #label>
              <span class="ops-params__label" :class="{ 'is-changed': p.id in edits }">
                {{ t(`terminalOps.param.${p.key}`) }}
                <el-tooltip v-if="p.help" :content="t(`terminalOps.paramHelp.${p.key}`)" placement="top">
                  <el-icon class="ops-params__help"><QuestionFilled /></el-icon>
                </el-tooltip>
              </span>
            </template>
            <div class="ops-params__field">
              <ParamField
                :def="p"
                :model-value="valueOf(p.id)"
                @update:model-value="(v) => setValue(p.id, v)"
              />
              <span class="ops-params__id mono">{{ hexId(p.id) }}</span>
            </div>
            <div v-if="p.id in edits" class="ops-params__was">
              {{
                t('terminalOps.params.was', { value: displayValue(p.id, loaded[p.id], ops.version.value) })
              }}
              <el-button link type="primary" size="small" @click="setValue(p.id, loaded[p.id])">
                {{ t('terminalOps.params.undo') }}
              </el-button>
            </div>
          </el-form-item>
        </el-form>
      </el-tab-pane>

      <el-tab-pane name="advanced">
        <template #label>
          <span class="ops-params__tab">{{ t('terminalOps.group.advanced') }}</span>
        </template>
        <RawParams :loaded="loaded" :edits="edits" @read="read" @set="setValue" />
        <p class="muted ops-params__desc">
          {{ t('terminalOps.params.videoHint', { ids: VIDEO_PARAM_IDS.map(hexId).join(' ') }) }}
        </p>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped lang="scss">
.ops-params {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: 100%;

  &__tabs {
    flex: 1;
    min-height: 0;

    :deep(.el-tabs__content) {
      height: 100%;
      padding: 0 4px 0 16px;
      overflow: auto;
    }
  }

  &__tab {
    display: inline-flex;
    gap: 6px;
    align-items: center;
  }

  &__desc {
    margin: 0 0 14px;
    font-size: 13px;
  }

  &__form {
    max-width: 760px;

    :deep(.el-form-item) {
      margin-bottom: 14px;
    }
  }

  &__label {
    display: inline-flex;
    gap: 4px;
    align-items: center;

    &.is-changed {
      color: var(--el-color-warning);
      font-weight: 600;

      &::before {
        content: '';
        width: 6px;
        height: 6px;
        background: var(--el-color-warning);
        border-radius: 50%;
      }
    }
  }

  &__help {
    color: var(--el-text-color-secondary);
    cursor: help;
  }

  &__field {
    display: flex;
    gap: 10px;
    align-items: flex-start;
    width: 100%;
  }

  &__id {
    flex: none;
    width: 54px;
    padding-top: 6px;
    color: var(--el-text-color-placeholder);
    font-size: 11.5px;
    text-align: right;
  }

  &__was {
    width: 100%;
    color: var(--el-text-color-secondary);
    font-size: 12px;
    line-height: 1.6;
  }
}
</style>

<style lang="scss">
// 确认弹窗里的修改清单（弹窗挂在 body 上，不能用 scoped）
.ops-change-list {
  max-height: 260px;
  margin: 8px 0;
  padding-left: 18px;
  overflow: auto;
  font-size: 13px;
  line-height: 1.8;
}
</style>
