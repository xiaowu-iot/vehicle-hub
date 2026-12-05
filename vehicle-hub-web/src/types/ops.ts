import type { Id, Instant } from './common'

// ---------------- 远程升级 ----------------

export interface OtaPackage {
  id: Id
  name: string
  /** 0 终端 12 IC 卡读卡器 52 北斗模块 */
  upgradeType: number
  makerId: string
  version: string
  fileName: string
  size: number
  sha256: string | null
  ownerOrgId: Id
  remark: string | null
  createdBy: string | null
  createdAt: Instant
}

export type OtaTaskStatus = 'RUNNING' | 'COMPLETED' | 'CANCELLED'
/** SUCCESS：终端已收到升级包（0x8108 通用应答）；UPGRADED：终端报告升级成功（0x0108） */
export type OtaItemStatus =
  'WAITING' | 'SENDING' | 'SUCCESS' | 'UPGRADED' | 'FAILED' | 'OFFLINE' | 'CANCELLED'

export interface OtaTask {
  id: Id
  name: string
  packageId: Id
  packageName: string
  version: string
  status: OtaTaskStatus
  concurrency: number
  total: number
  /** 各状态的车辆数 */
  progress: Partial<Record<OtaItemStatus, number>>
  createdBy: string | null
  startedAt: Instant | null
  finishedAt: Instant | null
}

export interface OtaTaskItem {
  id: Id
  /** 按终端号建的任务里，没绑车的终端为空 */
  vehicleId: Id | null
  plateNo: string | null
  terminalId: string | null
  status: OtaItemStatus
  attempts: number
  error: string | null
  sentAt: Instant | null
  finishedAt: Instant | null
}

/** 一台终端在各升级任务里的明细（终端运维面板） */
export interface OtaTerminalItem {
  id: Id
  taskId: Id
  taskName: string | null
  packageName: string | null
  version: string | null
  taskStatus: OtaTaskStatus | null
  status: OtaItemStatus
  attempts: number
  error: string | null
  sentAt: Instant | null
  finishedAt: Instant | null
}

/** 升级对象按车辆（发给主终端）或按终端号，至少一项 */
export interface OtaTaskForm {
  name: string
  packageId: Id
  vehicleIds?: Id[]
  terminalIds?: string[]
  concurrency: number
}

export interface OtaPackageForm {
  name: string
  upgradeType: number
  makerId: string
  version: string
  sha256: string
  remark: string
}

// ---------------- 开放令牌 ----------------

/** READ_ONLY：车辆、状态、位置、轨迹、报警；COMMAND：只读 + 下发指令 */
export type OpenScope = 'READ_ONLY' | 'COMMAND'

export interface OpenToken {
  id: Id
  name: string
  tokenPrefix: string
  /** 限定组织（含下级），空表示令牌创建者能看到的全部 */
  orgId: Id | null
  scope: OpenScope
  expiresAt: Instant | null
  ipWhitelist: string | null
  rateLimit: number
  enabled: boolean
  lastUsedAt: Instant | null
  lastUsedIp: string | null
  createdBy: string | null
  remark: string | null
  createdAt: Instant
}

export interface OpenTokenForm {
  name: string
  orgId: Id | null
  scope: OpenScope
  expiresAt: Instant | null
  ipWhitelist: string
  rateLimit: number
  enabled: boolean
  remark: string
}

export interface OpenTokenCreated {
  /** 明文，只返回这一次 */
  token: string
  info: OpenToken
}
