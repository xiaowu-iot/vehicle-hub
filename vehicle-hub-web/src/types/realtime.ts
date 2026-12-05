import type { Id, Instant } from './common'
import type { SafetyAlarm } from './monitor'

/** WebSocket 推送的位置项（合并窗口内每车最新一条，批量推送） */
export interface LocationItem {
  vehicleId: Id | null
  terminalId: string
  plateNo: string | null
  orgId: Id | null
  lng: number
  lat: number
  speed: number
  direction: number
  altitude: number
  gpsTime: Instant
  receivedAt: Instant
  accOn: boolean
  alarmFlags: number
  statusFlags: number
  mileage: number | null
}

export interface DeviceRef {
  terminalId: string
  deviceId: Id | null
  vehicleId: Id | null
  plateNo: string | null
  plateColor: number | null
  vin: string | null
  orgId: Id | null
}

/** 平台报警的对外视图（core AlarmInfo） */
export interface AlarmInfo {
  alarmId: Id
  device: DeviceRef
  source: 'TERMINAL' | 'PLATFORM' | 'ACTIVE_SAFETY' | 'ENERGY' | 'UPPER_PLATFORM'
  type: string
  typeName: string
  level: number
  position: { lng: number; lat: number; speed: number; direction: number; gpsTime: Instant } | null
  startedAt: Instant
  endedAt: Instant | null
  detail: string | null
}

/** 服务端推来的消息 */
export type RealtimeMessage =
  | { type: 'welcome'; data: { mergeWindowMs: number } }
  | { type: 'location'; items: LocationItem[] }
  | { type: 'device.online'; data: { device: DeviceRef; occurredAt: Instant } }
  | { type: 'device.offline'; data: { device: DeviceRef; reason: string; occurredAt: Instant } }
  | { type: 'safety.alarm'; data: { device: DeviceRef; alarm: SafetyAlarm; occurredAt: Instant } }
  | { type: 'alarm.raised'; data: { alarm: AlarmInfo; occurredAt: Instant } }
  | { type: 'alarm.closed'; data: { alarm: AlarmInfo; occurredAt: Instant } }
  | {
      type: 'alarm.handled'
      data: { alarm: AlarmInfo; result: string; operator: string; occurredAt: Instant }
    }
  | { type: 'subscribed'; data: unknown }
  | { type: 'pong' }
  | { type: 'error'; data: string }

export type RealtimeEventType = RealtimeMessage['type']

export type RealtimeMessageOf<T extends RealtimeEventType> = Extract<RealtimeMessage, { type: T }>
