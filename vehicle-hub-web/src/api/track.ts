import type { Id } from '@/types/common'
import type { TrackQuery, TrackResult, TrackStop } from '@/types/track'
import { http } from './http'

/** 坐标统一要 WGS84，由地图按底图坐标系换算 */
export const trackApi = {
  query: (q: TrackQuery) => http.get<TrackResult>('/tracks', { ...q, coord: 'WGS84' }, { timeout: 120_000 }),
  stops: (vehicleId: Id, from: string, to: string, minMinutes?: number) =>
    http.get<TrackStop[]>('/tracks/stops', { vehicleId, from, to, minMinutes, coord: 'WGS84' }),
}
