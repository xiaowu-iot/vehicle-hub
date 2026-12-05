/** 远程升级（平台 ota 包）、开放令牌（平台 openapi 包） */
import type { Id, Page, PageParams } from '@/types/common'
import type {
  OpenToken,
  OpenTokenCreated,
  OpenTokenForm,
  OtaItemStatus,
  OtaPackage,
  OtaPackageForm,
  OtaTask,
  OtaTaskForm,
  OtaTaskItem,
  OtaTerminalItem,
} from '@/types/ops'
import { http } from './http'

export const otaApi = {
  packages: (q: { keyword?: string } & PageParams) => http.get<Page<OtaPackage>>('/ota/packages', q),
  /** multipart：file + 表单字段（后端 @ModelAttribute 绑定） */
  upload: (file: File, form: OtaPackageForm) => {
    const data = new FormData()
    data.append('file', file)
    Object.entries(form).forEach(([k, v]) => {
      if (v !== '' && v != null) data.append(k, String(v))
    })
    return http.post<Id>('/ota/packages', data, { timeout: 600_000 })
  },
  removePackage: (id: Id) => http.delete(`/ota/packages/${id}`),
  tasks: (q: PageParams) => http.get<Page<OtaTask>>('/ota/tasks', q),
  task: (id: Id) => http.get<OtaTask>(`/ota/tasks/${id}`),
  items: (id: Id, q: { status?: OtaItemStatus } & PageParams) =>
    http.get<Page<OtaTaskItem>>(`/ota/tasks/${id}/items`, q),
  createTask: (form: OtaTaskForm) => http.post<Id>('/ota/tasks', form),
  /** 一台终端的升级记录，新的在前 */
  terminalItems: (terminalId: string, q: PageParams) =>
    http.get<Page<OtaTerminalItem>>(`/ota/terminals/${encodeURIComponent(terminalId)}/items`, q),
  cancel: (id: Id) => http.post(`/ota/tasks/${id}/cancel`),
  retry: (id: Id) => http.post<number>(`/ota/tasks/${id}/retry`),
}

export const openTokenApi = {
  page: (q: { keyword?: string } & PageParams) => http.get<Page<OpenToken>>('/open-tokens', q),
  create: (form: OpenTokenForm) => http.post<OpenTokenCreated>('/open-tokens', form),
  update: (id: Id, form: OpenTokenForm) => http.put(`/open-tokens/${id}`, form),
  remove: (id: Id) => http.delete(`/open-tokens/${id}`),
  /** 重新生成，旧令牌立即失效 */
  regenerate: (id: Id) => http.post<OpenTokenCreated>(`/open-tokens/${id}/regenerate`),
}
