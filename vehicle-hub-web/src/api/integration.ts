import type { Id, Page, PageParams } from '@/types/common'
import type {
  DeadLetter,
  EventTypeInfo,
  FilterCondition,
  ForwardLinkStatus,
  ForwardTargetForm,
  ForwardTargetView,
  Jt809Event,
  Jt809EventQuery,
  Jt809LinkForm,
  Jt809LinkView,
  Jt809Session,
  Jt809SubordinateForm,
  Jt809SubordinateView,
  MockUpperStatus,
  PreviewResult,
  PushMinuteStat,
  PushTargetConfig,
  PushTargetForm,
  PushTargetView,
  PushTemplate,
  PushTestResult,
  RecentError,
  SubscriptionForm,
  SubscriptionView,
} from '@/types/integration'
import { http } from './http'

/** 启用 / 停用：互联模块统一是 POST /{id}/enable|disable，返回最新视图 */
const toggle =
  <T>(base: string) =>
  (id: Id, enabled: boolean) =>
    http.post<T>(`${base}/${id}/${enabled ? 'enable' : 'disable'}`)

export const pushApi = {
  targets: () => http.get<PushTargetView[]>('/push/targets'),
  target: (id: Id) => http.get<PushTargetView>(`/push/targets/${id}`),
  createTarget: (form: PushTargetForm) => http.post<PushTargetView>('/push/targets', form),
  updateTarget: (id: Id, form: PushTargetForm) => http.put<PushTargetView>(`/push/targets/${id}`, form),
  removeTarget: (id: Id) => http.delete(`/push/targets/${id}`),
  setTargetEnabled: toggle<PushTargetView>('/push/targets'),
  /** 测试未保存的配置；baseId 为已有目标时，打码的秘密字段用库里的值 */
  testConfig: (config: PushTargetConfig, baseId?: Id) =>
    http.post<PushTestResult>('/push/targets/test', config, { params: { baseId }, timeout: 60_000 }),
  testTarget: (id: Id) =>
    http.post<PushTestResult>(`/push/targets/${id}/test`, undefined, { timeout: 60_000 }),
  stats: (id: Id, from?: string, to?: string) =>
    http.get<PushMinuteStat[]>(`/push/targets/${id}/stats`, { from, to }),
  failures: (id: Id) => http.get<RecentError[]>(`/push/targets/${id}/failures`),

  eventTypes: () => http.get<EventTypeInfo[]>('/push/event-types'),
  subscriptions: (targetId?: Id) => http.get<SubscriptionView[]>('/push/subscriptions', { targetId }),
  createSubscription: (form: SubscriptionForm) => http.post<SubscriptionView>('/push/subscriptions', form),
  updateSubscription: (id: Id, form: SubscriptionForm) =>
    http.put<SubscriptionView>(`/push/subscriptions/${id}`, form),
  removeSubscription: (id: Id) => http.delete(`/push/subscriptions/${id}`),
  setSubscriptionEnabled: toggle<SubscriptionView>('/push/subscriptions'),
  preview: (eventType: string, filters: FilterCondition[], template: PushTemplate | null) =>
    http.post<PreviewResult>(
      '/push/subscriptions/preview',
      { eventType, filters, template },
      { silent: true },
    ),

  deadLetters: (q: { targetId?: Id; from?: string; to?: string } & PageParams) =>
    http.get<Page<DeadLetter>>('/push/dead-letters', q),
  redeliver: (id: Id) => http.post(`/push/dead-letters/${id}/redeliver`),
  redeliverRange: (targetId: Id | undefined, from: string, to: string) =>
    http.post<{ count: number }>('/push/dead-letters/redeliver', { targetId, from, to }),
}

export const forwardApi = {
  targets: () => http.get<ForwardTargetView[]>('/forward/targets'),
  create: (form: ForwardTargetForm) => http.post<ForwardTargetView>('/forward/targets', form),
  update: (id: Id, form: ForwardTargetForm) => http.put<ForwardTargetView>(`/forward/targets/${id}`, form),
  remove: (id: Id) => http.delete(`/forward/targets/${id}`),
  setEnabled: toggle<ForwardTargetView>('/forward/targets'),
  links: (id: Id) => http.get<ForwardLinkStatus[]>(`/forward/targets/${id}/links`),
  reconnect: (id: Id, terminalId: string) =>
    http.post(`/forward/targets/${id}/links/${encodeURIComponent(terminalId)}/reconnect`),
}

export const jt809Api = {
  links: () => http.get<Jt809LinkView[]>('/jt809/links'),
  createLink: (form: Jt809LinkForm) => http.post<Jt809LinkView>('/jt809/links', form),
  updateLink: (id: Id, form: Jt809LinkForm) => http.put<Jt809LinkView>(`/jt809/links/${id}`, form),
  removeLink: (id: Id) => http.delete(`/jt809/links/${id}`),
  setLinkEnabled: toggle<Jt809LinkView>('/jt809/links'),
  exchange: (
    id: Id,
    req: { subType: number; plateNo: string; plateColor: number; from?: string; to?: string },
  ) => http.post(`/jt809/links/${id}/exchange-requests`, req),

  events: (q: Jt809EventQuery & PageParams) => http.get<Page<Jt809Event>>('/jt809/events', q),
  event: (id: Id) => http.get<Jt809Event>(`/jt809/events/${id}`),
  answer: (id: Id, answer: string) => http.post<Jt809Event>(`/jt809/events/${id}/answer`, { answer }),
  supervision: (id: Id, result: number, remark: string) =>
    http.post<Jt809Event>(`/jt809/events/${id}/supervision`, { result, remark }),

  subordinates: () => http.get<Jt809SubordinateView[]>('/jt809/subordinates'),
  createSubordinate: (form: Jt809SubordinateForm) =>
    http.post<Jt809SubordinateView>('/jt809/subordinates', form),
  updateSubordinate: (id: Id, form: Jt809SubordinateForm) =>
    http.put<Jt809SubordinateView>(`/jt809/subordinates/${id}`, form),
  removeSubordinate: (id: Id) => http.delete(`/jt809/subordinates/${id}`),
  setSubordinateEnabled: toggle<Jt809SubordinateView>('/jt809/subordinates'),
  sessions: () => http.get<Jt809Session[]>('/jt809/subordinates/sessions', undefined, { silent: true }),
  postQuery: (id: Id, question: string, objectType?: number, objectId?: string) =>
    http.post<Jt809Event>(`/jt809/subordinates/${id}/post-query`, { question, objectType, objectId }),
  sendInfo: (id: Id, content: string) => http.post<Jt809Event>(`/jt809/subordinates/${id}/info`, { content }),
  urgeTodo: (
    id: Id,
    req: {
      plateNo: string
      plateColor: number
      warnType: number
      warnTime?: string
      deadlineMinutes: number
      level: number
      supervisor?: string
      tel?: string
      email?: string
    },
  ) => http.post<Jt809Event>(`/jt809/subordinates/${id}/urge-todo`, req),
  takePhoto: (id: Id, req: { plateNo: string; plateColor: number; lensId: number; size: number }) =>
    http.post(`/jt809/subordinates/${id}/take-photo`, req),

  mockStatus: () => http.get<MockUpperStatus>('/jt809/mock-upper', undefined, { silent: true }),
  mockPostQuery: (question: string) => http.post<{ id: Id }>('/jt809/mock-upper/post-query', { question }),
  mockUrge: (req: { plateNo: string; plateColor: number; warnType: number; deadlineMinutes: number }) =>
    http.post<{ id: Id }>('/jt809/mock-upper/urge-todo', req),
}
