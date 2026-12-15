import type { CoordinateSystem, Id, Instant } from './common'

export interface TrackPoint {
  t: Instant
  lng: number
  lat: number
  speed: number
  direction: number
  altitude: number
  mileage: number | null
  alarmFlags: number
  statusFlags: number
  replay: boolean
}

export interface TrackStop {
  start: Instant
  end: Instant
  seconds: number
  lng: number
  lat: number
  accOn: boolean
}

export interface TrackStats {
  rawCount: number
  pointCount: number
  driftCount: number
  distanceKm: number
  meterKm: number | null
  maxSpeed: number
  avgSpeed: number
  durationSeconds: number
}

export interface TrackResult {
  vehicleId: Id
  coord: CoordinateSystem
  points: TrackPoint[]
  stops: TrackStop[]
  stats: TrackStats
  truncated: boolean
}

export interface TrackQuery {
  vehicleId: Id
  from: Instant
  to: Instant
  simplify?: number
  filterDrift?: boolean
}

/** 历史数据的一行：一个定位点的全部字段（轨迹字段 + 附加信息），不过滤漂移、不抽稀 */
export interface HistoryRow {
  t: Instant
  receivedAt: Instant
  lng: number
  lat: number
  speed: number
  direction: number
  altitude: number
  mileage: number | null
  fuel: number | null
  recorderSpeed: number | null
  signal: number | null
  satellites: number | null
  accOn: boolean
  located: boolean
  alarmFlags: number
  statusFlags: number
  replay: boolean
  /** 其余附加信息：键为附加信息 ID（如 0x25）或解析后的名字 */
  extras: Record<string, unknown>
}

export interface HistoryResult {
  vehicleId: Id
  /** 这段时间出现过的附加信息的键，按第一次出现的顺序 */
  extraKeys: string[]
  rows: HistoryRow[]
  /** 点数到了单次查询上限，后面的没有返回 */
  truncated: boolean
}
