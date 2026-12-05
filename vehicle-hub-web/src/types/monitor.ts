import type { Id, Instant } from './common'

export type VehicleRunStatus = 'DRIVING' | 'PARKED' | 'OFFLINE' | 'NEVER'

export type SafetyCategory = 'ADAS' | 'DSM' | 'TPMS' | 'BSD'

/** 主动安全报警（core SafetyAlarm） */
export interface SafetyAlarm {
  category: SafetyCategory
  typeCode: number
  typeName: string
  level: number
  status: number
  alarmId: string
  alarmKey: string | null
  attachmentCount: number
  dialect: string | null
  occurredAt: Instant
  details: Record<string, unknown>
}

export interface DriverIdentity {
  state: number
  time: Instant | null
  readResult: number
  name: string | null
  certificateNo: string | null
  issuer: string | null
  validUntil: string | null
  idCardNo: string | null
}

/** 车辆实时状态（/monitor/vehicles） */
export interface VehicleStatus {
  vehicleId: Id
  plateNo: string
  plateColor: number
  vehicleType: string | null
  icon: string | null
  orgId: Id
  terminalId: string | null
  status: VehicleRunStatus
  online: boolean
  alarming: boolean
  lng: number | null
  lat: number | null
  speed: number | null
  direction: number | null
  altitude: number | null
  gpsTime: Instant | null
  locatedAt: Instant | null
  accOn: boolean | null
  alarmFlags: number | null
  statusFlags: number | null
  mileage: number | null
  lastSafetyAlarm: SafetyAlarm | null
  driverName: string | null
  onlineChangedAt: Instant | null
  activeAt: Instant | null
}

export interface TerminalState {
  terminalId: string
  online: boolean
  protocol: string | null
  remoteAddress: string | null
  activeAt: Instant | null
  energy: Record<string, unknown> | null
  sensors: Record<string, unknown> | null
  extras: Record<string, unknown> | null
}

export interface VehicleDetail {
  status: VehicleStatus
  vin: string | null
  driver: DriverIdentity | null
  terminals: TerminalState[]
}

export interface MonitorSummary {
  total: number
  online: number
  offline: number
  driving: number
  parked: number
  alarming: number
  neverOnline: number
}

export interface MonitorQuery {
  orgId?: Id
  keyword?: string
  online?: boolean
  status?: VehicleRunStatus
  alarm?: boolean
}

export interface SessionView {
  terminalId: string
  plateNo: string | null
  vehicleId: Id | null
  protocol: string
  protocolVersion: string | null
  nodeId: string | null
  remoteAddress: string | null
  connectedAt: Instant
  lastActiveAt: Instant
}

export interface RawMessage {
  time: Instant
  direction: 'UP' | 'DOWN'
  protocol: string
  messageId: number
  hex: string
  problem: string | null
}

export interface DashboardSummary {
  vehicles: MonitorSummary
  terminals: number
  safetyAlarmsToday: number
  mediaToday: number
  generatedAt: Instant
}

/** 实时监控详情面板上的快捷操作 */
export type QuickAction = 'text' | 'photo' | 'location' | 'video' | 'track' | 'raw' | 'ai' | 'command'
