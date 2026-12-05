import type { GeoPoint, Id, Instant } from './common'
import type { ParamValue } from './terminalOps'

export type CommandStatus =
  'PENDING' | 'SUCCESS' | 'FAILURE' | 'UNSUPPORTED' | 'OFFLINE' | 'TIMEOUT' | 'ERROR'

export type AreaKind = 'CIRCLE' | 'RECTANGLE' | 'POLYGON' | 'ROUTE'

export interface Area {
  id: number
  attributes: number
  points: GeoPoint[]
  radius: number
  maxSpeed: number
  startTime: string | null
  endTime: string | null
  name: string | null
}

/**
 * 页面可下发的指令（后端 CommandJson.Type），字段对应 core 里同名 record 的分量。
 * 注意 SEND_TEXT 的类型字段叫 textType、UPGRADE 的叫 upgradeType（和 JSON 类型标识冲突，后端改了名）。
 */
export type DeviceCommand =
  | { type: 'QUERY_LOCATION' }
  | { type: 'TRACK_LOCATION'; intervalSeconds: number; validSeconds: number }
  | { type: 'SEND_TEXT'; flags: number; textType: number; text: string }
  | { type: 'QUERY_PARAMETERS'; ids: number[] }
  | { type: 'SET_PARAMETERS'; parameters: Record<string, ParamValue> }
  | { type: 'QUERY_ATTRIBUTES' }
  | { type: 'QUERY_AV_ATTRIBUTES' }
  | { type: 'CONTROL_TERMINAL'; command: number; arguments: string }
  | { type: 'CONTROL_VEHICLE'; lockDoor: boolean }
  | { type: 'CALL_BACK'; monitor: boolean; phone: string }
  | { type: 'CONFIRM_ALARM'; alarmSerialNo: number; alarmTypes: number }
  | {
      type: 'TAKE_PHOTO'
      channel: number
      count: number
      interval: number
      save: boolean
      resolution: number
      quality: number
    }
  | { type: 'COLLECT_RECORDER'; command: number; payload: string }
  | { type: 'UPGRADE'; upgradeType: number; makerId: string; version: string; firmware: string }
  | { type: 'SET_AREAS'; kind: AreaKind; action: number; areas: Area[] }
  | { type: 'DELETE_AREAS'; kind: AreaKind; areaIds: number[] }

export type CommandType = DeviceCommand['type']

export interface SendCommandRequest {
  terminalId?: string
  vehicleId?: Id
  command: DeviceCommand
  timeoutSeconds?: number
  async?: boolean
}

export interface CommandView {
  id: Id
  terminalId: string
  vehicleId: Id | null
  commandType: string
  commandName: string
  payload: string | null
  status: CommandStatus
  replyMessageId: number | null
  replyBody: string | null
  error: string | null
  async: boolean
  operatorName: string | null
  sentAt: Instant
  repliedAt: Instant | null
}

export interface CommandQuery {
  terminalId?: string
  vehicleId?: Id
  status?: CommandStatus
  from?: string
  to?: string
}
