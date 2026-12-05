import type { Id, Page, PageParams } from '@/types/common'
import type {
  DashboardSummary,
  MonitorQuery,
  MonitorSummary,
  RawMessage,
  SessionView,
  VehicleDetail,
  VehicleStatus,
} from '@/types/monitor'
import { http } from './http'

/** 后端分页上限 */
const MAX_PAGE_SIZE = 500

export const monitorApi = {
  vehicles: (query: MonitorQuery & PageParams) => http.get<Page<VehicleStatus>>('/monitor/vehicles', query),

  /** 拉全部可见车辆的实时状态：按上限分页并发拉取，几千辆车也只要几个请求 */
  async allVehicles(query: MonitorQuery = {}): Promise<VehicleStatus[]> {
    const first = await monitorApi.vehicles({ ...query, page: 1, size: MAX_PAGE_SIZE })
    const pages = Math.ceil(first.total / MAX_PAGE_SIZE)
    if (pages <= 1) return first.items
    const rest = await Promise.all(
      Array.from({ length: pages - 1 }, (_, i) =>
        monitorApi.vehicles({ ...query, page: i + 2, size: MAX_PAGE_SIZE }),
      ),
    )
    return first.items.concat(...rest.map((p) => p.items))
  },

  vehicle: (id: Id) => http.get<VehicleDetail>(`/monitor/vehicles/${id}`),
  summary: (orgId?: Id) => http.get<MonitorSummary>('/monitor/summary', { orgId }),
  sessions: (params: { keyword?: string } & PageParams) =>
    http.get<Page<SessionView>>('/monitor/sessions', params),
  raw: (terminalId: string, limit = 100) =>
    http.get<RawMessage[]>(`/monitor/raw/${encodeURIComponent(terminalId)}`, { limit }),
  dashboard: () => http.get<DashboardSummary>('/dashboard/summary'),
}
