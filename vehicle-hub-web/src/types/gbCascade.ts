import type { Id } from './common'
import type { VehicleScope } from './integration'

/** 国标级联：本平台作为下级平台注册到上级国标平台 */

export type CascadeTransport = 'UDP' | 'TCP'
export type CatalogMode = 'TREE' | 'FLAT'
export type UpstreamState = 'DISABLED' | 'CONNECTING' | 'REGISTERING' | 'REGISTERED' | 'FAILED' | 'STOPPED'

export interface GbCascadeForm {
  name: string
  serverId: string
  serverDomain: string
  serverHost: string
  serverPort: number
  transport: CascadeTransport
  localId: string
  /** 留空表示不改 */
  password: string
  expires: number
  keepaliveInterval: number
  keepaliveMaxMisses: number
  scope: VehicleScope
  catalogMode: CatalogMode
  codePrefix: string
  groupType: string
  orgType: string
  channelType: string
  catalogPerPacket: number
  rootName: string
  subStream: boolean
  enabled: boolean
  remark: string
}

export interface GbCascadeRuntime {
  state: UpstreamState
  reason: string | null
  registeredAt: string | null
  expiresAt: string | null
  lastKeepaliveAt: string | null
  keepaliveMisses: number
  plays: number
  subscriptions: number
  nextRetryAt: string | null
}

export interface GbCascadeView extends Omit<
  GbCascadeForm,
  'serverDomain' | 'codePrefix' | 'rootName' | 'remark'
> {
  id: Id
  serverDomain: string | null
  codePrefix: string | null
  rootName: string | null
  remark: string | null
  passwordSet: boolean
  rootCode: string
  createdAt: string
  updatedAt: string
  runtime: GbCascadeRuntime
}

export interface GbCascadeStatus {
  running: boolean
  host: string | null
  port: number
  startError: string | null
}

export interface GbCascadeCatalogPreview {
  total: number
  channels: number
  items: { deviceId: string; name: string; parentId: string; status: string }[]
}

export interface GbCascadePlay {
  callId: string
  upstreamId: Id
  channelCode: string
  vehicleId: Id
  plateNo: string
  channel: number
  transport: string
  sendId: string
  since: string
}

export interface GbCascadeSipLine {
  at: string
  inbound: boolean
  remote: string
  firstLine: string
  text: string
}
