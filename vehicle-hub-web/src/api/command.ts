import type { Id, Page, PageParams } from '@/types/common'
import type { CommandQuery, CommandView, SendCommandRequest } from '@/types/command'
import { http } from './http'

export const commandApi = {
  /** 同步下发会等终端应答（默认 10 秒），请求超时放宽到应答超时之后 */
  send: (req: SendCommandRequest) =>
    http.post<CommandView>('/commands', req, { timeout: ((req.timeoutSeconds ?? 10) + 15) * 1000 }),
  types: () => http.get<{ type: string; recordType: string }[]>('/commands/types'),
  page: (query: CommandQuery & PageParams) => http.get<Page<CommandView>>('/commands', query),
  get: (id: Id) => http.get<CommandView>(`/commands/${id}`),
}
