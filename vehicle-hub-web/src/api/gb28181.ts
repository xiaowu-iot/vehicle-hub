import type { Id, Page } from '@/types/common'
import type {
  GbChannelView,
  GbDeviceForm,
  GbDeviceQuery,
  GbDeviceView,
  GbMediaSettings,
  GbPlaySession,
  GbPlayView,
  GbServerStatus,
  PtzAction,
} from '@/types/gb28181'
import { http } from './http'

const BASE = '/gb28181'

export const gbDeviceApi = {
  page: (query: GbDeviceQuery) => http.get<Page<GbDeviceView>>(`${BASE}/devices`, query),
  get: (id: Id) => http.get<GbDeviceView>(`${BASE}/devices/${id}`),
  create: (form: GbDeviceForm) => http.post<Id>(`${BASE}/devices`, form),
  update: (id: Id, form: GbDeviceForm) => http.put(`${BASE}/devices/${id}`, form),
  remove: (id: Id) => http.delete(`${BASE}/devices/${id}`),
  /** 让设备重新上报目录、设备信息（结果异步入库） */
  refresh: (id: Id) => http.post(`${BASE}/devices/${id}/refresh`, undefined, { timeout: 20_000 }),
  channels: (id: Id) => http.get<GbChannelView[]>(`${BASE}/devices/${id}/channels`),
  server: () => http.get<GbServerStatus | null>(`${BASE}/server`),
}

export const gbChannelApi = {
  ofVehicle: (vehicleId: Id) => http.get<GbChannelView[]>(`${BASE}/channels`, { vehicleId }),
  bind: (id: Id, vehicleId: Id) => http.post(`${BASE}/channels/${id}/bind`, { vehicleId }),
  unbind: (id: Id) => http.post(`${BASE}/channels/${id}/unbind`),
  /** 云台：按下发动作，松开发 STOP；控制失败不弹全局错误，由面板自己提示 */
  ptz: (id: Id, action: PtzAction, speed?: number) =>
    http.post(`${BASE}/channels/${id}/ptz`, { action, speed }, { silent: true, timeout: 15_000 }),
}

export const gbVideoApi = {
  /** 拿 ZLMediaKit 上的播放地址；打开地址时平台才向设备发 INVITE，关掉播放器后宽限期自动 BYE */
  play: (deviceId: string, channelId: string) =>
    http.post<GbPlayView>('/video/gb28181/play', { deviceId, channelId }),
  settings: () => http.get<GbMediaSettings>('/video/gb28181/settings'),
  sessions: () => http.get<GbPlaySession[]>('/video/gb28181/sessions'),
}
