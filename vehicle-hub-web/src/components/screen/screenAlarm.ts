import { alarmApi } from '@/api/alarm'
import { commandApi } from '@/api/command'
import type { AlarmRecord, AlarmSource, HandleStatus } from '@/types/alarm'
import type { Id, Instant } from '@/types/common'
import type { AlarmAdvice } from '@/types/screen'

/** 大屏报警列表的一行（来自分页查询或实时推送） */
export interface ScreenAlarm {
  id: Id
  vehicleId: Id | null
  terminalId: string
  plateNo: string | null
  type: string
  typeName: string
  level: number
  source: AlarmSource
  active: boolean
  startedAt: Instant
  lng: number | null
  lat: number | null
  handleStatus: HandleStatus
}

export function fromRecord(a: AlarmRecord): ScreenAlarm {
  return {
    id: a.id,
    vehicleId: a.vehicleId,
    terminalId: a.terminalId,
    plateNo: a.plateNo,
    type: a.type,
    typeName: a.typeName,
    level: a.level,
    source: a.source,
    active: a.active,
    startedAt: a.startedAt,
    lng: a.lastLng ?? a.startLng,
    lat: a.lastLat ?? a.startLat,
    handleStatus: a.handleStatus,
  }
}

/** 终端报警位产生的报警可以同时下发 0x8203 人工确认 */
export const canConfirmToTerminal = (a: ScreenAlarm) => a.source === 'TERMINAL'

/** 808 文本信息标志：终端显示器显示 + 终端 TTS 播读 */
const TEXT_FLAGS = (1 << 2) | (1 << 3)

export interface ExecuteOptions {
  result: AlarmAdvice['result']
  remark: string
  /** 要下发给驾驶员的语音提醒，空表示不下发 */
  driverMessage: string | null
  confirmToTerminal: boolean
}

export interface ExecuteOutcome {
  handled: boolean
  error: string | null
  /** 语音提醒是否已提交下发（异步，不等终端应答） */
  voiceSent: boolean
}

/**
 * 执行处置：先下发语音提醒（异步，不等应答），再提交处置结果。都走平台原有接口，权限照旧。
 */
export async function executeAdvice(alarm: ScreenAlarm, opts: ExecuteOptions): Promise<ExecuteOutcome> {
  let voiceSent = false
  if (opts.driverMessage?.trim() && (alarm.vehicleId || alarm.terminalId)) {
    try {
      await commandApi.send({
        vehicleId: alarm.vehicleId ?? undefined,
        terminalId: alarm.vehicleId ? undefined : alarm.terminalId,
        command: { type: 'SEND_TEXT', flags: TEXT_FLAGS, textType: 1, text: opts.driverMessage.trim() },
        async: true,
      })
      voiceSent = true
    } catch {
      // 终端不在线等，处置照常提交
    }
  }
  const [r] = await alarmApi.handleBatch([alarm.id], {
    result: opts.result,
    remark: opts.remark,
    confirmToTerminal: opts.confirmToTerminal && canConfirmToTerminal(alarm),
  })
  return { handled: !!r?.success, error: r?.error ?? null, voiceSent }
}
