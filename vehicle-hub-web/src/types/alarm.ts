import type { GeoPoint, Id, Instant } from './common'
import type { AlarmInfo } from './realtime'

/** 报警来源，和 core AlarmInfo.Source 一致 */
export type AlarmSource = AlarmInfo['source']

/** 处置状态（后端 HandleStatus） */
export type HandleStatus = 'UNHANDLED' | 'CONFIRMED' | 'FALSE_ALARM' | 'IGNORED' | 'RESOLVED'

/** 级别：1 提示 2 一般 3 严重 4 紧急 */
export type AlarmLevel = 1 | 2 | 3 | 4

export interface AlarmTypeInfo {
  code: string
  name: string
  source: AlarmSource
  level: AlarmLevel
}

export interface AlarmRecord {
  id: Id
  terminalId: string
  vehicleId: Id | null
  orgId: Id | null
  plateNo: string | null
  source: AlarmSource
  type: string
  typeName: string
  level: AlarmLevel
  levelName: string
  active: boolean
  startedAt: Instant
  endedAt: Instant | null
  durationSeconds: number
  startLng: number | null
  startLat: number | null
  startSpeed: number | null
  lastLng: number | null
  lastLat: number | null
  lastAt: Instant | null
  maxSpeed: number | null
  hits: number
  detail: string | null
  ruleId: Id | null
  fenceId: Id | null
  /** 主动安全报警的标识号：取附件、AI 复核用 */
  alarmKey: string | null
  handleStatus: HandleStatus
  handledAt: Instant | null
  handledBy: string | null
  handleRemark: string | null
}

export interface AlarmHandleRecord {
  id: Id
  result: HandleStatus
  remark: string | null
  operatorName: string
  confirmCommandId: Id | null
  confirmNote: string | null
  handledAt: Instant
}

export interface AlarmAttachment {
  id: Id
  fileName: string
  size: number
  occurredAt: Instant
  /** 下载地址（需要登录，带令牌取） */
  url: string
}

export interface AlarmDetail {
  alarm: AlarmRecord
  handles: AlarmHandleRecord[]
  attachments: AlarmAttachment[]
  coord: string
  /** 报警前后的轨迹片段 */
  track: { t: Instant; lng: number; lat: number; speed: number; direction: number }[]
}

export interface AlarmQuery {
  keyword?: string
  vehicleId?: Id
  terminalId?: string
  orgId?: Id
  source?: AlarmSource
  /** 逗号分隔的类型编码 */
  types?: string
  level?: AlarmLevel
  minLevel?: AlarmLevel
  /** true 只看未结束的 */
  active?: boolean
  handleStatus?: HandleStatus
  from?: string
  to?: string
}

export interface AlarmHandleForm {
  result: Exclude<HandleStatus, 'UNHANDLED'>
  remark: string
  /** 终端报警位产生的报警，同时下发 0x8203 人工确认 */
  confirmToTerminal: boolean
}

export interface AlarmHandleResult {
  alarmId: Id
  success: boolean
  error: string | null
  confirmCommandId: Id | null
  confirmNote: string | null
}

export type AlarmGroupBy = 'TYPE' | 'LEVEL' | 'VEHICLE' | 'DAY' | 'SOURCE' | 'HANDLE_STATUS'

export interface AlarmStats {
  total: number
  active: number
  unhandled: number
  groupBy: AlarmGroupBy | null
  items: { key: string; label: string; count: number }[]
}

// ---------------- 报警规则 ----------------

export type RuleType =
  | 'OVERSPEED'
  | 'FATIGUE'
  | 'OFFLINE_TIMEOUT'
  | 'PARKING_TIMEOUT'
  | 'FENCE_IN_OUT'
  | 'FENCE_OVERSPEED'
  | 'FENCE_STAY'
  | 'ROUTE_DEVIATION'

/** 规则参数，和后端 RuleParams 的封闭层次一一对应 */
export type RuleParams =
  | { type: 'OVERSPEED'; speedLimit: number; useVehicleLimit: boolean; durationSeconds: number }
  | { type: 'FATIGUE'; maxDrivingMinutes: number; minRestMinutes: number; movingSpeed: number }
  | { type: 'OFFLINE_TIMEOUT'; timeoutMinutes: number }
  | { type: 'PARKING_TIMEOUT'; maxMinutes: number; accOnOnly: boolean }
  | { type: 'FENCE_IN_OUT'; fenceIds: Id[]; alarmOnEnter: boolean; alarmOnExit: boolean }
  | { type: 'FENCE_OVERSPEED'; fenceIds: Id[]; speedLimit: number | null; durationSeconds: number }
  | { type: 'FENCE_STAY'; fenceIds: Id[]; maxMinutes: number }
  | { type: 'ROUTE_DEVIATION'; fenceIds: Id[]; durationSeconds: number }

/** 生效时段（common/Schedule）：空表示一直生效 */
export interface ScheduleSlot {
  /** 1 周一 … 7 周日，空表示每天 */
  days: number[]
  from: string | null
  to: string | null
}

export interface Schedule {
  slots: ScheduleSlot[]
}

export interface RuleTypeInfo {
  type: RuleType
  name: string
  params: string
  alarmTypes: string[]
}

export interface AlarmRuleView {
  id: Id
  name: string
  ruleType: RuleType
  params: RuleParams
  orgIds: Id[]
  vehicleIds: Id[]
  schedule: Schedule | null
  /** 0 表示用报警类型的默认级别 */
  level: number
  enabled: boolean
  ownerOrgId: Id
  remark: string | null
  createdBy: string | null
  createdAt: Instant
  updatedAt: Instant
}

export interface AlarmRuleForm {
  name: string
  params: RuleParams
  orgIds: Id[]
  vehicleIds: Id[]
  schedule: Schedule | null
  level: number
  enabled: boolean
  remark: string
}

export interface SpeedLimitView {
  vehicleId: Id
  plateNo: string
  speedLimit: number
}

// ---------------- 电子围栏 ----------------

export type FenceShape = 'CIRCLE' | 'RECTANGLE' | 'POLYGON' | 'ROUTE'

export interface FenceView {
  id: Id
  name: string
  shape: FenceShape
  points: GeoPoint[]
  coord: string
  radius: number
  width: number
  maxSpeed: number
  orgIds: Id[]
  vehicleIds: Id[]
  schedule: Schedule | null
  enabled: boolean
  terminalAreaId: number
  ownerOrgId: Id
  remark: string | null
  createdBy: string | null
  createdAt: Instant
  updatedAt: Instant
}

export interface FenceForm {
  name: string
  shape: FenceShape
  /** WGS84 */
  points: GeoPoint[]
  coord: 'WGS84'
  radius: number
  width: number
  maxSpeed: number
  orgIds: Id[]
  vehicleIds: Id[]
  schedule: Schedule | null
  enabled: boolean
  remark: string
}

export interface FenceQuery {
  keyword?: string
  shape?: FenceShape
  enabled?: boolean
}

export interface FenceDownloadResult {
  vehicleId: Id
  commandId: Id | null
  error: string | null
}

// ---------------- 通知 ----------------

export type NotifyChannelType = 'DINGTALK' | 'WECOM' | 'FEISHU' | 'EMAIL' | 'WEBHOOK'

/** 渠道配置（后端 ChannelConfig 封闭层次，type 区分；秘密字段返回打码值，原样传回表示不改） */
export type ChannelConfig =
  | { type: 'DINGTALK'; webhook: string; secret: string | null; atMobiles: string[]; atAll: boolean }
  | { type: 'WECOM'; webhook: string; mentionedMobiles: string[] }
  | { type: 'FEISHU'; webhook: string; secret: string | null }
  | { type: 'EMAIL'; recipients: string[] }
  | { type: 'WEBHOOK'; url: string; secret: string | null; headers: Record<string, string> }

export interface NotifyChannelView {
  id: Id
  name: string
  channelType: NotifyChannelType
  config: ChannelConfig
  enabled: boolean
  ownerOrgId: Id
  remark: string | null
  createdAt: Instant
}

export interface NotifyChannelForm {
  name: string
  config: ChannelConfig
  enabled: boolean
  remark: string
}

export interface NotifyPolicyView {
  id: Id
  name: string
  /** 报警类型编码，空表示全部 */
  alarmTypes: string[]
  minLevel: number
  orgIds: Id[]
  channelIds: Id[]
  /** 免打扰时段 HH:mm */
  quietStart: string | null
  quietEnd: string | null
  /** 达到这个级别的报警免打扰时段也发 */
  quietBypassLevel: number
  /** 同一车同一类型的节流时间（分钟），避免刷屏 */
  throttleMinutes: number
  titleTemplate: string | null
  contentTemplate: string | null
  notifyClosed: boolean
  enabled: boolean
  ownerOrgId: Id
  remark: string | null
  createdAt: Instant
}

export interface NotifyPolicyForm {
  name: string
  alarmTypes: string[]
  minLevel: number
  orgIds: Id[]
  channelIds: Id[]
  quietStart: string | null
  quietEnd: string | null
  quietBypassLevel: number
  throttleMinutes: number
  titleTemplate: string
  contentTemplate: string
  notifyClosed: boolean
  enabled: boolean
  remark: string
}

export interface NotifyRecord {
  id: Id
  policyId: Id | null
  channelId: Id | null
  channelType: NotifyChannelType
  channelName: string
  alarmId: Id | null
  plateNo: string | null
  alarmType: string | null
  title: string
  content: string
  status: 'SUCCESS' | 'FAILED'
  attempts: number
  error: string | null
  sentAt: Instant
}
