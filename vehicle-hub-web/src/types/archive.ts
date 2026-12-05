import type { Id, Instant } from './common'
import type { SafetyCategory } from './monitor'

export interface RecordQuery {
  vehicleId?: Id
  terminalId?: string
  from?: string
  to?: string
}

export interface MediaFileView {
  id: Id
  terminalId: string
  vehicleId: Id | null
  mediaId: number
  mediaType: number
  format: number
  eventCode: number
  channel: number
  lng: number | null
  lat: number | null
  occurredAt: Instant
}

export interface SafetyAlarmRecord {
  id: Id
  terminalId: string
  vehicleId: Id | null
  category: SafetyCategory
  typeCode: number
  typeName: string
  level: number
  status: number
  alarmId: string
  alarmKey: string | null
  attachmentCount: number
  dialect: string | null
  lng: number | null
  lat: number | null
  speed: number | null
  details: string | null
  occurredAt: Instant
}

export interface AttachmentView {
  id: Id
  terminalId: string
  vehicleId: Id | null
  alarmKey: string
  alarmNo: string | null
  fileName: string
  size: number
  occurredAt: Instant
}

export interface EnergyRecord {
  id: Id
  terminalId: string
  vehicleId: Id | null
  protocol: string | null
  vin: string | null
  command: number
  data: string | null
  collectedAt: Instant | null
  occurredAt: Instant
}

export interface DriverEventView {
  id: Id
  terminalId: string
  vehicleId: Id | null
  driverId: Id | null
  cardState: number
  readResult: number
  driverName: string | null
  certificateNo: string | null
  eventTime: Instant | null
  occurredAt: Instant
}
