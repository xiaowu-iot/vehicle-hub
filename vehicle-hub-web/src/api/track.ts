import type { Id } from '@/types/common'
import type { HistoryResult, TrackQuery, TrackResult, TrackStop } from '@/types/track'
import { downloadFile, http } from './http'

/** 坐标统一要 WGS84，由地图按底图坐标系换算 */
export const trackApi = {
  query: (q: TrackQuery) => http.get<TrackResult>('/tracks', { ...q, coord: 'WGS84' }, { timeout: 120_000 }),
  stops: (vehicleId: Id, from: string, to: string, minMinutes?: number) =>
    http.get<TrackStop[]>('/tracks/stops', { vehicleId, from, to, minMinutes, coord: 'WGS84' }),
  /** 历史数据：每个定位点的全部字段（含附加信息） */
  history: (vehicleId: Id, from: string, to: string) =>
    http.get<HistoryResult>('/tracks/history', { vehicleId, from, to, coord: 'WGS84' }, { timeout: 120_000 }),
  exportHistory: (vehicleId: Id, from: string, to: string) =>
    downloadFile('/tracks/history/export', { vehicleId, from, to }, 'history.xlsx'),
}
