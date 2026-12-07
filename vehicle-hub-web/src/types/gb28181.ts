import type { Id, Instant, PageParams } from './common'
import type { DeviceStatus } from './ledger'

/** 国标设备（NVR、IPC、车载云台）。在线状态看会话登记表 */
export interface GbDeviceView {
  id: Id
  deviceId: string
  name: string | null
  status: DeviceStatus
  orgId: Id
  online: boolean
  transport: string | null
  gbVersion: string | null
  remoteAddress: string | null
  userAgent: string | null
  manufacturer: string | null
  model: string | null
  firmware: string | null
  channelCount: number
  passwordSet: boolean
  registeredAt: Instant | null
  lastOnlineAt: Instant | null
  lastOfflineAt: Instant | null
  remark: string | null
  createdAt: Instant
}

export interface GbDeviceForm {
  deviceId: string
  name: string
  /** 不填：新建时用默认密码，修改时保持原密码 */
  password: string
  clearPassword: boolean
  status: DeviceStatus
  orgId: Id | ''
  remark: string
}

export interface GbDeviceQuery extends PageParams {
  keyword?: string
  orgId?: Id
  status?: DeviceStatus
  online?: boolean
}

export interface GbChannelView {
  id: Id
  deviceId: string
  channelId: string
  name: string | null
  manufacturer: string | null
  model: string | null
  address: string | null
  /** 设备在线且目录里状态是 ON */
  online: boolean
  /** 1 球机 2 半球 3 固定枪机 4 遥控枪机 */
  ptzType: number | null
  /** 能控云台 */
  ptz: boolean
  longitude: number | null
  latitude: number | null
  typeCode: string | null
  vehicleId: Id | null
  plateNo: string | null
  fields: Record<string, string>
}

export type PtzAction =
  | 'UP'
  | 'DOWN'
  | 'LEFT'
  | 'RIGHT'
  | 'UP_LEFT'
  | 'UP_RIGHT'
  | 'DOWN_LEFT'
  | 'DOWN_RIGHT'
  | 'ZOOM_IN'
  | 'ZOOM_OUT'
  | 'FOCUS_NEAR'
  | 'FOCUS_FAR'
  | 'IRIS_OPEN'
  | 'IRIS_CLOSE'
  | 'STOP'

/** 国标通道在 ZLMediaKit 上的播放地址 */
export interface GbPlayView {
  streamId: string
  deviceId: string
  channelId: string
  /** HTTP-FLV */
  url: string
  urls: Record<string, string>
  expiresAt: Instant
}

/** SIP 服务的运行状态和生效的设置（本节点没有接入角色时为 null） */
export interface GbServerStatus {
  running: boolean
  serverId: string
  domain: string
  host: string
  port: number
  udp: boolean
  tcp: boolean
  defaultPasswordSet: boolean
  autoRegister: boolean
  authAlgorithm: string
  positionInterval: number
  keepaliveTimeoutSeconds: number
  onlineDevices: number
  restartRequired: boolean
}

export interface GbMediaSettings {
  mediaIp: string
  streamTransport: 'UDP' | 'TCP_PASSIVE'
  app: string
  /** ZLMediaKit 的接口地址和回调密钥都配好了 */
  zlmReady: boolean
  httpBaseUrl: string
}

export interface GbPlaySession {
  stream: string
  deviceId: string
  channelId: string
  ssrc: string
  port: number
  state: 'STARTING' | 'PLAYING'
  since: Instant
  until: Instant
}
