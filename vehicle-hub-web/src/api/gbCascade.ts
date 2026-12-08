import type { Id } from '@/types/common'
import type {
  GbCascadeCatalogPreview,
  GbCascadeForm,
  GbCascadePlay,
  GbCascadeSipLine,
  GbCascadeStatus,
  GbCascadeView,
} from '@/types/gbCascade'
import { http } from './http'

const BASE = '/gb-cascade'

/** 国标级联：上级国标平台的配置、注册状态、目录预览、当前点播、SIP 报文 */
export const gbCascadeApi = {
  status: () => http.get<GbCascadeStatus>(`${BASE}/status`, undefined, { silent: true }),
  list: () => http.get<GbCascadeView[]>(`${BASE}/upstreams`),
  create: (form: GbCascadeForm) => http.post<GbCascadeView>(`${BASE}/upstreams`, form),
  update: (id: Id, form: GbCascadeForm) => http.put<GbCascadeView>(`${BASE}/upstreams/${id}`, form),
  remove: (id: Id) => http.delete(`${BASE}/upstreams/${id}`),
  setEnabled: (id: Id, enabled: boolean) =>
    http.post<GbCascadeView>(`${BASE}/upstreams/${id}/${enabled ? 'enable' : 'disable'}`),
  catalog: (id: Id, limit = 200) =>
    http.get<GbCascadeCatalogPreview>(`${BASE}/upstreams/${id}/catalog`, { limit }, { timeout: 30_000 }),
  plays: (id: Id) => http.get<GbCascadePlay[]>(`${BASE}/upstreams/${id}/plays`),
  hangUp: (id: Id, callId: string) =>
    http.delete(`${BASE}/upstreams/${id}/plays/${encodeURIComponent(callId)}`),
  sip: (id: Id) => http.get<GbCascadeSipLine[]>(`${BASE}/upstreams/${id}/sip`),
}
