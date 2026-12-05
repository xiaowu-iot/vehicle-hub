import type { Id, Instant } from './common'

// ======================= 公共 =======================

export type VehicleScopeType = 'ALL' | 'ORG' | 'VEHICLE'

/** 车辆范围：推送订阅、808 转发、809 链路共用 */
export interface VehicleScope {
  type: VehicleScopeType
  ids: Id[]
  includeUnregistered: boolean
}

// ======================= 数据推送 =======================

export interface WebhookConfig {
  type: 'webhook'
  url: string
  headers: Record<string, string>
  secret: string | null
  timeoutMs: number | null
  batch: boolean
  batchSize: number | null
}

export interface MqttConfig {
  type: 'mqtt'
  brokerUrl: string
  clientId: string | null
  username: string | null
  password: string | null
  topicTemplate: string | null
  qos: number
  retained: boolean
  timeoutMs: number | null
}

export interface KafkaConfig {
  type: 'kafka'
  bootstrapServers: string
  topic: string
  properties: Record<string, string>
  timeoutMs: number | null
}

export type PushTargetConfig = WebhookConfig | MqttConfig | KafkaConfig
export type PushTargetType = PushTargetConfig['type']

export type BreakerState = 'CLOSED' | 'OPEN' | 'HALF_OPEN'

export interface PushRuntime {
  targetId: Id
  running: boolean
  queued: number
  outboxPending: number
  deadLetters: number
  breaker: BreakerState
  consecutiveFailures: number
  breakerOpenUntil: Instant | null
  success: number
  failure: number
  dead: number
  spilled: number
  avgLatencyMs: number
  lastError: string | null
  lastErrorAt: Instant | null
}

export interface PushTargetView {
  id: Id
  name: string
  type: PushTargetType
  config: PushTargetConfig
  enabled: boolean
  rateLimit: number
  maxAttempts: number
  remark: string | null
  subscriptions: number
  createdAt: Instant
  updatedAt: Instant
  runtime: PushRuntime | null
}

export interface PushTargetForm {
  name: string
  config: PushTargetConfig
  enabled: boolean
  rateLimit: number
  maxAttempts: number
  remark: string
}

export interface PushTestResult {
  success: boolean
  latencyMs: number
  detail: string | null
  messageId: string | null
}

export type FilterOperator =
  'EQ' | 'NE' | 'GT' | 'GE' | 'LT' | 'LE' | 'IN' | 'NOT_IN' | 'CONTAINS' | 'EXISTS' | 'NOT_EXISTS'

export interface FilterCondition {
  field: string
  op: FilterOperator
  value?: unknown
}

/** 字段映射：source 和 value 二选一，value 是固定值 */
export interface FieldMapping {
  source: string | null
  target: string | null
  value?: string | number | boolean | null
  scale?: number | null
}

export type CoordinateSystem = 'WGS84' | 'GCJ02' | 'BD09'
export type CoordinateUnit = 'DEGREE' | 'MICRO_DEGREE'
export type TimeFormat = 'ISO_UTC' | 'ISO_OFFSET' | 'DATETIME' | 'EPOCH_MILLIS' | 'EPOCH_SECONDS'
export type Naming = 'CAMEL' | 'SNAKE' | 'PASCAL'

/** 报文格式，每项为空都和标准报文一致 */
export interface PushFormat {
  coordinate: CoordinateSystem | null
  coordinateUnit: CoordinateUnit | null
  coordinateScale: number | null
  numberScale: number | null
  timeFormat: TimeFormat | null
  timeZone: string | null
  naming: Naming | null
}

export interface PushTemplate {
  fields: FieldMapping[]
  format?: PushFormat | null
}

export interface SubscriptionView {
  id: Id
  name: string
  targetId: Id
  targetName: string
  eventTypes: string[]
  scope: VehicleScope
  filters: FilterCondition[]
  template: PushTemplate | null
  enabled: boolean
  remark: string | null
  createdAt: Instant
  updatedAt: Instant
}

export interface SubscriptionForm {
  name: string
  targetId: Id | ''
  eventTypes: string[]
  scope: VehicleScope
  filters: FilterCondition[]
  template: PushTemplate | null
  enabled: boolean
  remark: string
}

export interface EventTypeInfo {
  code: string
  label: string
  sampleData: Record<string, unknown>
}

export interface PreviewResult {
  matched: boolean
  standard: Record<string, unknown>
  rendered: Record<string, unknown>
}

export interface PushMinuteStat {
  minute: Instant
  success: number
  failure: number
  dead: number
  spilled: number
  avgLatencyMs: number
  maxBacklog: number
}

export interface RecentError {
  time: Instant
  subject: string
  message: string
}

export interface DeadLetter {
  id: Id
  targetId: Id
  subscriptionId: Id | null
  eventType: string
  terminalId: string | null
  occurredAt: Instant
  attempts: number
  lastError: string | null
  payload: string
  createdAt: Instant
  updatedAt: Instant
}

// ======================= 808 转发 =======================

export type ForwardVersion = 'FOLLOW' | 'V2011' | 'V2013' | 'V2019'

export interface ForwardTargetView {
  id: Id
  name: string
  host: string
  port: number
  protocolVersion: ForwardVersion
  scope: VehicleScope
  heartbeatSeconds: number
  cacheLimit: number
  enabled: boolean
  remark: string | null
  createdAt: Instant
  updatedAt: Instant
  runtime: { running: boolean; links: number; online: number } | null
}

export interface ForwardTargetForm {
  name: string
  host: string
  port: number
  protocolVersion: ForwardVersion
  scope: VehicleScope
  heartbeatSeconds: number
  cacheLimit: number
  enabled: boolean
  remark: string
}

export type ForwardLinkState =
  'IDLE' | 'CONNECTING' | 'REGISTERING' | 'AUTHENTICATING' | 'ONLINE' | 'BACKOFF' | 'CLOSED'

export interface ForwardLinkStatus {
  targetId: Id
  terminalId: string
  plateNo: string | null
  state: ForwardLinkState
  authenticated: boolean
  connectedAt: Instant | null
  onlineSince: Instant | null
  forwarded: number
  replayed: number
  dropped: number
  commands: number
  acked: number
  cached: number
  connects: number
  lastError: string | null
  lastErrorAt: Instant | null
}

// ======================= 809 =======================

export interface Jt809LinkStatus {
  loggedIn: boolean
  downLinkConnected: boolean
  loggedInAt: Instant | null
  sentLocations: number
  resent: number
  dropped: number
  buffered: number
  reconnects: number
  lastReconcile: string | null
  lastError: string | null
  lastErrorAt: Instant | null
}

export interface Jt809LinkRuntime {
  linkId: Id
  running: boolean
  link: Jt809LinkStatus | null
  registered: number
  locations: number
  warns: number
  skipped: number
  exchanged: number
  startError: string | null
}

export interface Jt809LinkView {
  id: Id
  name: string
  upperHost: string
  upperPort: number
  userId: Id
  password: string | null
  accessCode: number
  standard: string
  protocolVersion: string
  encrypt: boolean
  cryptoKeysConfigured: boolean
  downLinkIp: string | null
  downLinkPort: number
  downLinkBind: string | null
  linkTestSeconds: number
  platformId: string | null
  scope: VehicleScope
  enabled: boolean
  remark: string | null
  createdAt: Instant
  updatedAt: Instant
  runtime: Jt809LinkRuntime | null
}

export interface Jt809LinkForm {
  name: string
  upperHost: string
  upperPort: number
  userId: number
  password: string
  accessCode: number
  standard: string
  protocolVersion: string
  encrypt: boolean
  m1: number | null
  ia1: number | null
  ic1: number | null
  downLinkIp: string
  downLinkPort: number | null
  downLinkBind: string
  linkTestSeconds: number
  platformId: string
  scope: VehicleScope
  enabled: boolean
  remark: string
}

export type Jt809EventRole = 'LOWER' | 'UPPER'
export type Jt809EventStatus = 'PENDING' | 'ANSWERED' | 'EXPIRED' | 'DONE' | 'FAILED' | 'INFO'
export type Jt809EventKind =
  | 'POST_QUERY'
  | 'PLATFORM_INFO'
  | 'URGE_TODO'
  | 'WARN_NOTICE'
  | 'WARN_REPORT'
  | 'TAKE_PHOTO'
  | 'MONITOR'
  | 'TEXT'
  | 'TRAVEL_RECORD'
  | 'EMERGENCY_ACCESS'
  | 'STATIC_INFO'
  | 'EXCHANGE_CONTROL'
  | 'EXCHANGE_REPLY'
  | 'DRIVER_INFO'
  | 'WAYBILL'
  | 'VEHICLE_REGISTER'
  | 'LINK_NOTICE'
  | 'OTHER'

export interface Jt809Event {
  id: Id
  role: Jt809EventRole
  linkId: Id
  kind: Jt809EventKind
  msgType: string | null
  plateNo: string | null
  plateColor: number | null
  refId: Id | null
  content: string | null
  detail: Record<string, unknown> | null
  status: Jt809EventStatus
  deadlineAt: Instant | null
  remainingSeconds: number | null
  handledAt: Instant | null
  handledBy: string | null
  answer: string | null
  fileKey: string | null
  createdAt: Instant
}

export interface Jt809EventQuery {
  role?: Jt809EventRole
  linkId?: Id
  kind?: Jt809EventKind
  status?: Jt809EventStatus
}

export interface Jt809SubordinateView {
  id: Id
  name: string
  accessCode: number
  userId: Id
  password: string | null
  standard: string
  protocolVersion: string
  encrypt: boolean
  cryptoKeysConfigured: boolean
  ipWhitelist: string | null
  downLinkHost: string | null
  enabled: boolean
  remark: string | null
  createdAt: Instant
  updatedAt: Instant
}

export interface Jt809SubordinateForm {
  name: string
  accessCode: number
  userId: number
  password: string
  standard: string
  protocolVersion: string
  encrypt: boolean
  m1: number | null
  ia1: number | null
  ic1: number | null
  ipWhitelist: string
  downLinkHost: string
  enabled: boolean
  remark: string
}

export interface Jt809Session {
  subordinateId: Id
  name: string
  accessCode: number
  remoteAddress: string
  downLinkConnected: boolean
  loggedInAt: Instant
  lastActiveAt: Instant
  locations: number
  messages: number
}

export interface MockUpperStatus {
  port: number
  userId: number
  accessCode: number
  downLinkConnected: boolean
  realtimePoints: number
  historyPoints: number
  recentLocations: string[]
  answers: string[]
  received: string[]
}
