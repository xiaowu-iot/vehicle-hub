/** 报表接口（平台 report 包） */
import type { AlarmGroupBy, AlarmQuery, AlarmStats } from '@/types/alarm'
import type { Id, Page, PageParams } from '@/types/common'
import type { DailyRow, OnlineReport, ReportQuery, TrendPoint, VehicleSummary } from '@/types/report'
import type { TrackStop } from '@/types/track'
import { downloadFile, http } from './http'

export const reportApi = {
  mileage: (q: ReportQuery & PageParams) => http.get<Page<VehicleSummary>>('/reports/mileage', q),
  online: (q: ReportQuery & PageParams) => http.get<OnlineReport>('/reports/online', q),
  alarms: (q: AlarmQuery, groupBy: AlarmGroupBy) =>
    http.get<AlarmStats>('/reports/alarms', { ...q, groupBy }),
  stops: (vehicleId: Id, from: string, to: string, minMinutes?: number) =>
    http.get<TrackStop[]>('/reports/stops', { vehicleId, from, to, minMinutes, coord: 'WGS84' }),
  daily: (q: ReportQuery & PageParams) => http.get<Page<DailyRow>>('/reports/daily', q),
  trends: (days = 7) => http.get<TrendPoint[]>('/dashboard/trends', { days }, { silent: true }),
  recompute: (date: string, vehicleId?: Id) => http.post('/reports/daily/recompute', { date, vehicleId }),

  exportMileage: (q: ReportQuery) => downloadFile('/reports/mileage/export', q, 'mileage.xlsx'),
  exportOnline: (q: ReportQuery) => downloadFile('/reports/online/export', q, 'online.xlsx'),
  exportAlarms: (q: ReportQuery) => downloadFile('/reports/alarms/export', q, 'alarm-stats.xlsx'),
  exportStops: (vehicleId: Id, from: string, to: string, minMinutes?: number) =>
    downloadFile('/reports/stops/export', { vehicleId, from, to, minMinutes }, `stops-${vehicleId}.xlsx`),
  exportDaily: (q: ReportQuery) => downloadFile('/reports/daily/export', q, 'daily.xlsx'),
}
