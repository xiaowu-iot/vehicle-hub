<script setup lang="ts">
import { computed, reactive } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { ParamValue } from '@/types/terminalOps'
import { useTerminalOps } from './context'
import ServerAddressInput from './ServerAddressInput.vue'

/**
 * 远程控制（0x8105）：复位、关机、恢复出厂、关闭通信，以及连接指定服务器（命令字 2）；
 * 切换服务器也可以改成写服务器参数（0x8103），终端以后一直连新服务器。
 */
const { t } = useI18n()
const ops = useTerminalOps()

interface Action {
  command: number
  key: string
  icon: string
  /** 要输入终端号确认（后果严重、需要到现场才能恢复） */
  strict: boolean
}

const ACTIONS: Action[] = [
  { command: 4, key: 'reboot', icon: 'RefreshRight', strict: false },
  { command: 6, key: 'closeData', icon: 'Connection', strict: false },
  { command: 3, key: 'shutdown', icon: 'SwitchButton', strict: true },
  { command: 7, key: 'closeWireless', icon: 'CircleClose', strict: true },
  { command: 5, key: 'factoryReset', icon: 'RefreshLeft', strict: true },
]

async function confirm(action: Action): Promise<boolean> {
  const title = t(`terminalOps.control.${action.key}.title`)
  const message = `${t(`terminalOps.control.${action.key}.effect`)}\n\n${t('terminalOps.control.confirmQuestion', { name: title, terminal: ops.terminalId.value })}`
  const options = {
    type: 'warning' as const,
    confirmButtonText: t('terminalOps.control.execute'),
    cancelButtonText: t('common.action.cancel'),
    confirmButtonClass: 'el-button--danger',
    customClass: 'ops-confirm',
  }
  try {
    if (action.strict) {
      await ElMessageBox.prompt(`${message}\n${t('terminalOps.control.typeToConfirm')}`, title, {
        ...options,
        inputPlaceholder: ops.terminalId.value,
        inputValidator: (v: string) =>
          v.trim() === ops.terminalId.value || t('terminalOps.control.typeMismatch'),
      })
    } else {
      await ElMessageBox.confirm(message, title, options)
    }
    return true
  } catch {
    return false
  }
}

async function run(action: Action) {
  if (!(await confirm(action))) return
  const record = await ops.send({ type: 'CONTROL_TERMINAL', command: action.command, arguments: '' })
  if (record?.status === 'SUCCESS') {
    ElMessage.success(t('terminalOps.control.done', { name: t(`terminalOps.control.${action.key}.title`) }))
  }
}

// ---------------- 切换服务器 ----------------

const server = reactive({
  mode: 'temporary' as 'temporary' | 'permanent',
  /** 0 切换到指定服务器 1 切回原服务器 */
  control: 0,
  authCode: '',
  apn: '',
  user: '',
  password: '',
  host: '',
  tcpPort: undefined as number | undefined,
  udpPort: undefined as number | undefined,
  timeLimit: 30,
  /** 2019 版写参数时：host:port;host:port */
  servers: '',
})

const is2019 = computed(() => ops.version.value === '2019')

/** 0x8105 命令字 2 的参数：连接控制;鉴权码;APN;用户名;密码;地址;TCP 端口;UDP 端口;时限（分钟） */
function temporaryArguments(): string {
  if (server.control === 1) return '1'
  const fields = [server.authCode, server.apn, server.user, server.password, server.host]
  if (fields.some((f) => f.includes(';'))) throw new Error(t('terminalOps.server.noSemicolon'))
  if (!server.host.trim() || !server.tcpPort) throw new Error(t('terminalOps.server.hostRequired'))
  return [
    0,
    server.authCode.trim(),
    server.apn.trim(),
    server.user.trim(),
    server.password,
    server.host.trim(),
    server.tcpPort,
    server.udpPort ?? 0,
    server.timeLimit,
  ].join(';')
}

/** 0x8103：2019 版地址带端口（0x0013 = host:port），2011 / 2013 版地址和端口分开（0x0013 + 0x0018 / 0x0019） */
function permanentParameters(): Record<string, ParamValue> {
  const params: Record<string, ParamValue> = {}
  if (is2019.value) {
    if (!server.servers.trim() || server.servers.split(';').some((s) => !/:\d+$/.test(s))) {
      throw new Error(t('terminalOps.server.serversRequired'))
    }
    params[0x0013] = server.servers
  } else {
    if (!server.host.trim() || !server.tcpPort) throw new Error(t('terminalOps.server.hostRequired'))
    params[0x0013] = server.host.trim()
    params[0x0018] = server.tcpPort
    if (server.udpPort) params[0x0019] = server.udpPort
  }
  if (server.apn.trim()) params[0x0010] = server.apn.trim()
  if (server.user.trim()) params[0x0011] = server.user.trim()
  if (server.password) params[0x0012] = server.password
  return params
}

async function switchServer() {
  let command
  try {
    command =
      server.mode === 'temporary'
        ? ({ type: 'CONTROL_TERMINAL', command: 2, arguments: temporaryArguments() } as const)
        : ({ type: 'SET_PARAMETERS', parameters: permanentParameters() } as const)
  } catch (e) {
    ElMessage.warning((e as Error).message)
    return
  }
  const effect =
    server.mode === 'permanent'
      ? t('terminalOps.server.permanentEffect')
      : server.control === 1
        ? t('terminalOps.server.restoreEffect')
        : t('terminalOps.server.temporaryEffect', { minutes: server.timeLimit })
  try {
    await ElMessageBox.prompt(
      `${effect}\n${t('terminalOps.control.typeToConfirm')}`,
      t('terminalOps.server.title'),
      {
        type: 'warning',
        confirmButtonText: t('terminalOps.control.execute'),
        cancelButtonText: t('common.action.cancel'),
        confirmButtonClass: 'el-button--danger',
        customClass: 'ops-confirm',
        inputPlaceholder: ops.terminalId.value,
        inputValidator: (v: string) =>
          v.trim() === ops.terminalId.value || t('terminalOps.control.typeMismatch'),
      },
    )
  } catch {
    return
  }
  const record = await ops.send(command)
  if (record?.status === 'SUCCESS') ElMessage.success(t('terminalOps.server.done'))
}
</script>

<template>
  <div class="ops-control">
    <section>
      <h4 class="ops-section__sub">
        {{ t('terminalOps.control.title') }}
        <span class="mono muted">0x8105</span>
      </h4>
      <div class="ops-control__grid">
        <div v-for="a in ACTIONS" :key="a.key" class="ops-control__card" :class="{ 'is-strict': a.strict }">
          <div class="ops-control__icon">
            <el-icon :size="20"><component :is="a.icon" /></el-icon>
          </div>
          <div class="ops-control__body">
            <div class="ops-control__name">
              {{ t(`terminalOps.control.${a.key}.title`) }}
              <span class="mono muted">{{ t('terminalOps.control.commandWord', { n: a.command }) }}</span>
            </div>
            <p class="muted">{{ t(`terminalOps.control.${a.key}.desc`) }}</p>
          </div>
          <el-button
            :type="a.strict ? 'danger' : 'warning'"
            plain
            :disabled="!ops.online.value || ops.sending.value"
            @click="run(a)"
          >
            {{ t('terminalOps.control.execute') }}
          </el-button>
        </div>
      </div>
    </section>

    <section class="ops-control__server">
      <h4 class="ops-section__sub">{{ t('terminalOps.server.title') }}</h4>
      <el-radio-group v-model="server.mode" class="ops-control__mode">
        <el-radio-button value="temporary">{{ t('terminalOps.server.temporary') }}</el-radio-button>
        <el-radio-button value="permanent">{{ t('terminalOps.server.permanent') }}</el-radio-button>
      </el-radio-group>
      <el-alert
        :type="server.mode === 'temporary' ? 'info' : 'warning'"
        :closable="false"
        show-icon
        :title="
          server.mode === 'temporary'
            ? t('terminalOps.server.temporaryTip')
            : t('terminalOps.server.permanentTip')
        "
      />

      <el-form label-width="150px" class="ops-control__form" @submit.prevent>
        <template v-if="server.mode === 'temporary'">
          <el-form-item :label="t('terminalOps.server.control')">
            <el-radio-group v-model="server.control">
              <el-radio :value="0">{{ t('terminalOps.server.controlSwitch') }}</el-radio>
              <el-radio :value="1">{{ t('terminalOps.server.controlRestore') }}</el-radio>
            </el-radio-group>
          </el-form-item>
        </template>

        <template v-if="server.mode === 'permanent' || server.control === 0">
          <el-form-item
            v-if="server.mode === 'permanent' && is2019"
            :label="t('terminalOps.param.mainServers')"
            required
          >
            <ServerAddressInput v-model="server.servers" />
          </el-form-item>
          <template v-else>
            <el-form-item :label="t('terminalOps.server.host')" required>
              <el-input v-model="server.host" :placeholder="t('terminalOps.params.hostPlaceholder')" />
            </el-form-item>
            <el-form-item :label="t('terminalOps.server.tcpPort')" required>
              <el-input-number v-model="server.tcpPort" :min="1" :max="65535" :controls="false" />
            </el-form-item>
            <el-form-item :label="t('terminalOps.server.udpPort')">
              <el-input-number v-model="server.udpPort" :min="1" :max="65535" :controls="false" />
            </el-form-item>
          </template>
          <el-form-item v-if="server.mode === 'temporary'" :label="t('terminalOps.server.authCode')">
            <el-input v-model="server.authCode" :placeholder="t('terminalOps.server.authCodeHint')" />
          </el-form-item>
          <el-form-item :label="t('terminalOps.server.apn')">
            <el-input v-model="server.apn" :placeholder="t('terminalOps.server.optional')" />
          </el-form-item>
          <el-form-item :label="t('terminalOps.server.user')">
            <el-input v-model="server.user" :placeholder="t('terminalOps.server.optional')" />
          </el-form-item>
          <el-form-item :label="t('terminalOps.server.password')">
            <el-input
              v-model="server.password"
              show-password
              :placeholder="t('terminalOps.server.optional')"
            />
          </el-form-item>
          <el-form-item v-if="server.mode === 'temporary'" :label="t('terminalOps.server.timeLimit')">
            <el-input-number v-model="server.timeLimit" :min="0" :max="65535" controls-position="right" />
            <span class="ops-section__unit">{{ t('terminalOps.unit.min') }}</span>
            <span class="muted ops-control__hint">{{ t('terminalOps.server.timeLimitHint') }}</span>
          </el-form-item>
        </template>

        <el-form-item>
          <el-button type="danger" :disabled="!ops.online.value || ops.sending.value" @click="switchServer">
            <el-icon><Position /></el-icon>
            {{
              server.mode === 'temporary'
                ? t('terminalOps.server.sendTemporary')
                : t('terminalOps.server.sendPermanent')
            }}
          </el-button>
        </el-form-item>
      </el-form>
    </section>
  </div>
</template>

<style scoped lang="scss">
.ops-control {
  display: flex;
  flex-direction: column;
  gap: 18px;

  &__grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
    gap: 10px;
  }

  &__card {
    display: flex;
    gap: 12px;
    align-items: center;
    padding: 12px 14px;
    background: var(--vh-panel-bg);
    border: 1px solid var(--vh-border);
    border-left: 3px solid var(--el-color-warning);
    border-radius: 6px;

    &.is-strict {
      border-left-color: var(--el-color-danger);
    }
  }

  &__icon {
    display: flex;
    flex: none;
    align-items: center;
    justify-content: center;
    width: 36px;
    height: 36px;
    color: var(--el-color-warning);
    background: var(--el-color-warning-light-9);
    border-radius: 50%;

    .is-strict & {
      color: var(--el-color-danger);
      background: var(--el-color-danger-light-9);
    }
  }

  &__body {
    flex: 1;
    min-width: 0;

    p {
      margin: 2px 0 0;
      font-size: 12.5px;
      line-height: 1.5;
    }
  }

  &__name {
    display: flex;
    gap: 8px;
    align-items: baseline;
    font-weight: 600;

    .mono {
      font-weight: normal;
      font-size: 11.5px;
    }
  }

  &__server {
    padding: 14px 16px;
    border: 1px solid var(--vh-border);
    border-radius: 6px;
  }

  &__mode {
    margin-bottom: 10px;
  }

  &__form {
    max-width: 640px;
    margin-top: 14px;
  }

  &__hint {
    margin-left: 10px;
    font-size: 12px;
  }
}
</style>
