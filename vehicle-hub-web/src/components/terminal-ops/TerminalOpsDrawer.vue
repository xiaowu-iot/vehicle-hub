<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { monitorApi } from '@/api/monitor'
import { usePermission } from '@/composables/usePermission'
import type { TerminalView } from '@/types/ledger'
import type { SessionView } from '@/types/monitor'
import type { ParamVersion } from '@/types/terminalOps'
import { formatTime } from '@/utils/format'
import CommandResult from '@/components/command/CommandResult.vue'
import { commandStatusLabel, provideTerminalOps } from './context'
import ControlPanel from './ControlPanel.vue'
import ParamsPanel from './ParamsPanel.vue'
import UpgradePanel from './UpgradePanel.vue'
import VideoPanel from './VideoPanel.vue'

/**
 * 终端运维面板（从终端列表打开）：参数设置 / 视频配置 / 远程控制 / 升级。
 * 在线状态和协议版本取自接入层的在线连接；不在线时只能看，不能下发。
 */
/** initialTab：打开时直接切到的页签（params / video / control / upgrade） */
const props = defineProps<{ terminal: TerminalView | null; initialTab?: string }>()
const visible = defineModel<boolean>({ default: false })
const { t } = useI18n()
const { can } = usePermission()

const terminalId = ref('')
const makerId = ref<string | null>(null)
const online = ref(false)
const version = ref<ParamVersion>('2013')
const session = ref<SessionView>()
const checking = ref(false)
const tab = ref('params')

const ops = provideTerminalOps(terminalId, makerId, online, version)

/** 版本从哪来：在线连接的消息头 > 台账里配置的 > 不知道（按 2013 处理，提示确认） */
const versionSource = computed<'session' | 'ledger' | 'unknown'>(() => {
  if (session.value?.protocolVersion) return 'session'
  return props.terminal?.protocolVersion ? 'ledger' : 'unknown'
})

const toVersion = (v: string | null | undefined): ParamVersion => (v === '2019' ? '2019' : '2013')

async function refreshSession() {
  if (!terminalId.value) return
  checking.value = true
  try {
    const page = await monitorApi.sessions({ keyword: terminalId.value, page: 1, size: 20 })
    session.value = page.items.find((s) => s.terminalId === terminalId.value)
  } catch {
    session.value = undefined
  } finally {
    checking.value = false
  }
  online.value = !!session.value
  version.value = toVersion(session.value?.protocolVersion ?? props.terminal?.protocolVersion)
}

watch(
  () => [visible.value, props.terminal?.terminalId] as const,
  ([open, id]) => {
    if (!open || !id) return
    if (id !== terminalId.value) {
      terminalId.value = id
      tab.value = 'params'
      ops.last.value = undefined
    }
    if (props.initialTab) tab.value = props.initialTab
    makerId.value = props.terminal?.makerId ?? null
    void refreshSession()
  },
  { immediate: true },
)
</script>

<template>
  <el-drawer v-model="visible" size="min(1080px, 94vw)" class="ops-drawer" destroy-on-close append-to-body>
    <template #header>
      <div class="ops-head">
        <div class="ops-head__title">
          <el-icon><Operation /></el-icon>
          {{ t('terminalOps.title') }}
          <span class="mono">{{ terminalId }}</span>
          <el-tag v-if="terminal?.plateNo" size="small" effect="plain">{{ terminal.plateNo }}</el-tag>
        </div>
        <div class="ops-head__meta">
          <span>
            <span class="status-dot" :class="online ? 'driving' : 'offline'" />
            <template v-if="online && session">
              {{ t('common.state.online') }}
              <span class="muted">
                · {{ session.remoteAddress }} ·
                {{
                  t('terminalOps.head.connectedAt', { time: formatTime(session.connectedAt, 'MM-DD HH:mm') })
                }}
              </span>
            </template>
            <template v-else>{{ t('common.state.offline') }}</template>
          </span>
          <span class="ops-head__version">
            <span class="muted">{{ t('terminalOps.head.format') }}</span>
            <el-radio-group v-model="version" size="small">
              <el-radio-button value="2019">2019</el-radio-button>
              <el-radio-button value="2013">2011 / 2013</el-radio-button>
            </el-radio-group>
            <el-tooltip
              :content="t(`terminalOps.head.versionSourceHelp.${versionSource}`)"
              placement="bottom"
            >
              <el-tag :type="versionSource === 'unknown' ? 'warning' : 'info'" size="small" effect="plain">
                {{ t(`terminalOps.head.versionSource.${versionSource}`) }}
              </el-tag>
            </el-tooltip>
          </span>
          <el-button link type="primary" :loading="checking" @click="refreshSession">
            <el-icon><Refresh /></el-icon>
            {{ t('terminalOps.head.refresh') }}
          </el-button>
        </div>
      </div>
    </template>

    <div class="ops-body">
      <el-alert
        v-if="!online && !checking"
        type="warning"
        show-icon
        :closable="false"
        :title="t('terminalOps.offline.title')"
        :description="t('terminalOps.offline.desc')"
      />
      <el-tabs v-model="tab" class="ops-body__tabs">
        <el-tab-pane :label="t('terminalOps.tab.params')" name="params" lazy>
          <ParamsPanel />
        </el-tab-pane>
        <el-tab-pane :label="t('terminalOps.tab.video')" name="video" lazy>
          <VideoPanel />
        </el-tab-pane>
        <el-tab-pane :label="t('terminalOps.tab.control')" name="control" lazy>
          <ControlPanel />
        </el-tab-pane>
        <el-tab-pane v-if="can('device:manage')" :label="t('terminalOps.tab.upgrade')" name="upgrade" lazy>
          <UpgradePanel />
        </el-tab-pane>
      </el-tabs>
    </div>

    <template #footer>
      <div class="ops-foot">
        <template v-if="ops.last.value">
          <span class="muted">{{ t('terminalOps.foot.last') }}</span>
          <b>{{ ops.last.value.commandName }}</b>
          <el-tag :type="ops.last.value.status === 'SUCCESS' ? 'success' : 'warning'" size="small">
            {{ commandStatusLabel(ops.last.value.status) }}
          </el-tag>
          <span class="muted">
            {{ formatTime(ops.last.value.repliedAt ?? ops.last.value.sentAt, 'HH:mm:ss') }}
          </span>
          <el-popover placement="top-start" :width="620" trigger="click">
            <template #reference>
              <el-button link type="primary">{{ t('common.action.detail') }}</el-button>
            </template>
            <CommandResult :record="ops.last.value" />
          </el-popover>
        </template>
        <span v-else class="muted">{{ t('terminalOps.foot.none') }}</span>
        <span class="ops-foot__spacer" />
        <el-icon v-if="ops.sending.value" class="is-loading"><Loading /></el-icon>
        <span v-if="ops.sending.value" class="muted">{{ t('terminalOps.foot.waiting') }}</span>
      </div>
    </template>
  </el-drawer>
</template>

<style scoped lang="scss">
.ops-head {
  display: flex;
  flex-direction: column;
  gap: 8px;
  color: var(--el-text-color-primary);

  &__title {
    display: flex;
    gap: 8px;
    align-items: center;
    font-size: 16px;
    font-weight: 600;

    .mono {
      font-size: 15px;
    }
  }

  &__meta {
    display: flex;
    flex-wrap: wrap;
    gap: 6px 18px;
    align-items: center;
    font-size: 13px;
  }

  &__version {
    display: inline-flex;
    gap: 8px;
    align-items: center;
  }
}

.ops-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: 100%;

  &__tabs {
    display: flex;
    flex: 1;
    flex-direction: column;
    min-height: 0;

    > :deep(.el-tabs__content) {
      flex: 1;
      min-height: 0;
      overflow: auto;
    }

    > :deep(.el-tabs__content > .el-tab-pane) {
      height: 100%;
    }
  }
}

.ops-foot {
  display: flex;
  gap: 8px;
  align-items: center;
  font-size: 13px;
  text-align: left;

  &__spacer {
    flex: 1;
  }
}
</style>

<style lang="scss">
// 各页签共用的工具栏、分节标题（子组件都在运维面板里，统一放这里）
.ops-drawer {
  .el-drawer__body {
    padding-top: 12px;
  }

  .el-drawer__footer {
    padding-top: 10px;
    border-top: 1px solid var(--vh-border);
  }

  .ops-toolbar {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    justify-content: space-between;

    &__left,
    &__right {
      display: flex;
      gap: 8px;
      align-items: center;
    }

    &__meta {
      margin-left: 4px;
      font-size: 12.5px;
    }
  }

  .ops-section__head {
    display: flex;
    gap: 8px;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 12px;

    > div {
      display: flex;
      gap: 8px;
      align-items: center;
    }
  }

  .ops-section__title {
    font-size: 15px;
    font-weight: 600;
  }

  .ops-section__ids {
    font-size: 12px;
  }

  .ops-section__sub {
    display: flex;
    gap: 8px;
    align-items: baseline;
    margin: 4px 0 12px;
    font-size: 14px;

    .mono {
      font-weight: normal;
      font-size: 12px;
    }
  }

  .ops-section__desc {
    margin: 0 0 10px;
    font-size: 13px;
  }

  .ops-section__alert {
    margin-bottom: 12px;
  }

  .ops-section__add {
    margin-top: 8px;
  }

  .ops-section__unit {
    margin-left: 6px;
    color: var(--el-text-color-secondary);
    font-size: 12.5px;
  }
}

// 确认弹窗：后果说明分行显示
.ops-confirm .el-message-box__message {
  white-space: pre-line;
}
</style>
