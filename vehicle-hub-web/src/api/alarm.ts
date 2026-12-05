/** 报警、规则、围栏、通知接口（平台 alarm / fence / notify 包） */
import type { Id, Page, PageParams } from '@/types/common'
import type {
  AlarmDetail,
  AlarmGroupBy,
  AlarmHandleForm,
  AlarmHandleResult,
  AlarmQuery,
  AlarmRecord,
  AlarmRuleForm,
  AlarmRuleView,
  AlarmStats,
  AlarmTypeInfo,
  FenceDownloadResult,
  FenceForm,
  FenceQuery,
  FenceView,
  NotifyChannelForm,
  NotifyChannelView,
  NotifyPolicyForm,
  NotifyPolicyView,
  NotifyRecord,
  RuleType,
  RuleTypeInfo,
  SpeedLimitView,
} from '@/types/alarm'
import { downloadFile, http, type RequestOptions } from './http'

export const alarmApi = {
  types: () => http.get<AlarmTypeInfo[]>('/alarms/types'),
  page: (q: AlarmQuery & PageParams, options?: RequestOptions) =>
    http.get<Page<AlarmRecord>>('/alarms', q, options),
  stats: (q: AlarmQuery, groupBy?: AlarmGroupBy) => http.get<AlarmStats>('/alarms/stats', { ...q, groupBy }),
  /** 轨迹片段统一要 WGS84 */
  get: (id: Id) => http.get<AlarmDetail>(`/alarms/${id}`, { coord: 'WGS84' }),
  handle: (id: Id, form: AlarmHandleForm) => http.post<AlarmHandleResult>(`/alarms/${id}/handle`, form),
  handleBatch: (ids: Id[], form: AlarmHandleForm) =>
    http.post<AlarmHandleResult[]>('/alarms/handle', { ids, ...form }),
  export: (q: AlarmQuery) => downloadFile('/alarms/export', q, 'alarms.xlsx'),
}

export const ruleApi = {
  types: () => http.get<RuleTypeInfo[]>('/alarm-rules/types'),
  page: (q: { keyword?: string; ruleType?: RuleType; enabled?: boolean } & PageParams) =>
    http.get<Page<AlarmRuleView>>('/alarm-rules', q),
  create: (form: AlarmRuleForm) => http.post<Id>('/alarm-rules', form),
  update: (id: Id, form: AlarmRuleForm) => http.put(`/alarm-rules/${id}`, form),
  setEnabled: (id: Id, enabled: boolean) => http.put(`/alarm-rules/${id}/enabled`, { enabled }),
  remove: (id: Id) => http.delete(`/alarm-rules/${id}`),
  speedLimits: () => http.get<SpeedLimitView[]>('/alarm-rules/speed-limits'),
  /** speedLimit 为 0 表示取消车辆限速 */
  setSpeedLimit: (vehicleId: Id, speedLimit: number) =>
    http.put(`/alarm-rules/speed-limits/${vehicleId}`, { speedLimit }),
}

/** 坐标统一 WGS84 */
export const fenceApi = {
  page: (q: FenceQuery & PageParams) => http.get<Page<FenceView>>('/fences', { ...q, coord: 'WGS84' }),
  get: (id: Id) => http.get<FenceView>(`/fences/${id}`, { coord: 'WGS84' }),
  create: (form: FenceForm) => http.post<Id>('/fences', form),
  update: (id: Id, form: FenceForm) => http.put(`/fences/${id}`, form),
  setEnabled: (id: Id, enabled: boolean) => http.put(`/fences/${id}/enabled`, { enabled }),
  remove: (id: Id) => http.delete(`/fences/${id}`),
  download: (id: Id, vehicleIds: Id[]) =>
    http.post<FenceDownloadResult[]>(`/fences/${id}/download`, { vehicleIds }),
  removeFromTerminals: (id: Id, vehicleIds: Id[]) =>
    http.post<FenceDownloadResult[]>(`/fences/${id}/remove-from-terminals`, { vehicleIds }),
}

export const notifyApi = {
  channels: () => http.get<NotifyChannelView[]>('/notify/channels'),
  createChannel: (form: NotifyChannelForm) => http.post<Id>('/notify/channels', form),
  updateChannel: (id: Id, form: NotifyChannelForm) => http.put(`/notify/channels/${id}`, form),
  removeChannel: (id: Id) => http.delete(`/notify/channels/${id}`),
  testChannel: (id: Id) =>
    http.post<{ success: boolean; attempts: number; error: string | null }>(
      `/notify/channels/${id}/test`,
      undefined,
      {
        timeout: 60_000,
      },
    ),
  policies: () => http.get<NotifyPolicyView[]>('/notify/policies'),
  createPolicy: (form: NotifyPolicyForm) => http.post<Id>('/notify/policies', form),
  updatePolicy: (id: Id, form: NotifyPolicyForm) => http.put(`/notify/policies/${id}`, form),
  removePolicy: (id: Id) => http.delete(`/notify/policies/${id}`),
  records: (
    q: {
      channelId?: Id
      policyId?: Id
      alarmId?: Id
      status?: string
      from?: string
      to?: string
    } & PageParams,
  ) => http.get<Page<NotifyRecord>>('/notify/records', q),
}
