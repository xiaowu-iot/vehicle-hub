import { inject, provide, ref, shallowRef, type InjectionKey, type Ref, type ShallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import { commandApi } from '@/api/command'
import { t } from '@/locales'
import type { CommandStatus, CommandView, DeviceCommand } from '@/types/command'
import type { ParamVersion } from '@/types/terminalOps'

/** 运维面板各页签共用：当前终端、是否在线、参数按哪个版本编码，以及下发指令 */
export interface TerminalOpsContext {
  terminalId: Ref<string>
  makerId: Ref<string | null>
  online: Ref<boolean>
  version: Ref<ParamVersion>
  /** 最近一次下发的记录（面板底部显示） */
  last: ShallowRef<CommandView | undefined>
  sending: Ref<boolean>
  /**
   * 同步下发并等应答。成功返回记录；终端失败、不支持、超时等返回记录并提示；请求本身出错（已由请求层提示）返回 undefined。
   * 返回离线时把面板标成离线。
   */
  send: (command: DeviceCommand, timeoutSeconds?: number) => Promise<CommandView | undefined>
}

const KEY: InjectionKey<TerminalOpsContext> = Symbol('terminalOps')

export function commandStatusLabel(status: CommandStatus): string {
  return t(`terminalOps.status.${status}`)
}

export function provideTerminalOps(
  terminalId: Ref<string>,
  makerId: Ref<string | null>,
  online: Ref<boolean>,
  version: Ref<ParamVersion>,
): TerminalOpsContext {
  const last = shallowRef<CommandView>()
  const sending = ref(false)

  async function send(command: DeviceCommand, timeoutSeconds?: number) {
    sending.value = true
    try {
      const record = await commandApi.send({ terminalId: terminalId.value, command, timeoutSeconds })
      last.value = record
      if (record.status === 'OFFLINE') online.value = false
      if (record.status !== 'SUCCESS') {
        ElMessage.warning(
          t('terminalOps.message.commandNotSuccess', { status: commandStatusLabel(record.status) }),
        )
      }
      return record
    } catch {
      return undefined
    } finally {
      sending.value = false
    }
  }

  const ctx: TerminalOpsContext = { terminalId, makerId, online, version, last, sending, send }
  provide(KEY, ctx)
  return ctx
}

export function useTerminalOps(): TerminalOpsContext {
  const ctx = inject(KEY)
  if (!ctx) throw new Error('useTerminalOps() must be used inside TerminalOpsDrawer')
  return ctx
}
