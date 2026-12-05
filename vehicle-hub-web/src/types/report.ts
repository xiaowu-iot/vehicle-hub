import type { Id, Instant, Page } from './common'

/** 报表查询：日期 yyyy-MM-dd（含两端） */
export interface ReportQuery {
  from?: string
  to?: string
  orgId?: Id
  vehicleId?: Id
}

/** 按车汇总（里程、在线率共用） */
export interface VehicleSummary {
  vehicleId: Id
  plateNo: string
  orgId: Id | null
  mileageKm: number
  driveSeconds: number
  onlineSeconds: number
  /** 0~1 */
  onlineRate: number
  maxSpeed: number
  alarmCount: number
  stopCount: number
  activeDays: number
}

export interface DayOnline {
  date: string
  onlineVehicles: number
  totalVehicles: number
  rate: number
  mileageKm: number
}

export interface OnlineReport {
  daily: DayOnline[]
  vehicles: Page<VehicleSummary>
}

export interface DailyRow {
  date: string
  vehicleId: Id
  plateNo: string
  orgId: Id | null
  mileageKm: number
  driveSeconds: number
  onlineSeconds: number
  maxSpeed: number
  avgSpeed: number
  pointCount: number
  stopCount: number
  stopSeconds: number
  alarmCount: number
  alarmCounts: Record<string, number>
  firstAt: Instant | null
  lastAt: Instant | null
}

export interface TrendPoint {
  date: string
  mileageKm: number
  driveSeconds: number
  onlineVehicles: number
  alarms: number
}
