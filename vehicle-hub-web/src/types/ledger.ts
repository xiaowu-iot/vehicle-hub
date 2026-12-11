import type { Id, Instant } from './common'

export type Protocol = 'JT808' | 'JT1078' | 'JT809' | 'GB32960' | 'HJ1239' | 'HJ1322' | 'GB28181'
export type DeviceStatus = 'ACTIVE' | 'DISABLED' | 'RETIRED'
export type SimStatus = 'INACTIVE' | 'ACTIVE' | 'SUSPENDED' | 'CANCELLED'
export type RegistrationStatus = 'PENDING' | 'APPROVED' | 'REJECTED'

// ---------------- 车辆 ----------------

export interface VehicleView {
  id: Id
  plateNo: string
  plateColor: number
  vin: string | null
  vehicleType: string | null
  /** 车标编码，空表示默认图标 */
  icon: string | null
  orgId: Id
  remark: string | null
  createdAt: Instant
  terminalIds: string[]
}

export interface VehicleForm {
  plateNo: string
  plateColor: number
  vin: string
  vehicleType: string
  icon: string | null
  orgId: Id | ''
  remark: string
}

export interface VehicleQuery {
  keyword?: string
  orgId?: Id
  vehicleType?: string
}

// ---------------- 终端 ----------------

export interface TerminalView {
  id: Id
  terminalId: string
  protocol: Protocol
  protocolVersion: string | null
  /** 主动安全地方标准，空表示按终端型号或自动识别 */
  safetyDialect: string | null
  deviceNo: string | null
  makerId: string | null
  imei: string | null
  firmwareVersion: string | null
  modelId: Id | null
  simCardId: Id | null
  simNo: string | null
  status: DeviceStatus
  orgId: Id
  vehicleId: Id | null
  plateNo: string | null
  primaryTerminal: boolean
  authorized: boolean
  registeredAt: Instant | null
  remark: string | null
  createdAt: Instant
  /** 终端自己配的视频通道数，空表示按终端型号 */
  videoChannels: number | null
  /** 终端自己配的视频通道（只配了数量的老数据按 1~N 给出），空表示按终端型号 */
  videoChannelList: VideoChannel[] | null
  /** 实际生效的通道数（终端优先，其次型号），都没配为空 */
  resolvedVideoChannels: number | null
  /** 实际生效的通道（终端优先，其次型号），都没配为空（页面按 1~4 路） */
  resolvedChannels: VideoChannel[] | null
}

/** 一路视频通道：逻辑通道号可以跳号（如 1、2、3、5），ptz 表示接了云台 */
export interface VideoChannel {
  no: number
  ptz: boolean
}

export interface TerminalForm {
  terminalId: string
  protocol: Protocol
  protocolVersion: string
  safetyDialect: string
  deviceNo: string
  makerId: string
  imei: string
  firmwareVersion: string
  modelId: Id | null
  simCardId: Id | null
  status: DeviceStatus
  orgId: Id | ''
  remark: string
  /** 只配数量时用（老接口）；页面上用 videoChannelList */
  videoChannels: number | null
  /** 空表示按终端型号；空数组表示没有视频 */
  videoChannelList: VideoChannel[] | null
}

export interface TerminalQuery {
  keyword?: string
  orgId?: Id
  status?: DeviceStatus
  modelId?: Id
  protocol?: Protocol
  bound?: boolean
  vehicleId?: Id
}

// ---------------- 终端型号 ----------------

export interface TerminalModelView {
  id: Id
  maker: string
  model: string
  protocolVersion: string | null
  safetyDialect: string | null
  /** 通道数，0 表示没配 */
  videoChannels: number
  /** 通道列表，没配为空数组 */
  videoChannelList: VideoChannel[]
  sensorTemplateId: Id | null
  remark: string | null
}

export interface TerminalModelForm {
  maker: string
  model: string
  protocolVersion: string
  safetyDialect: string
  /** 空数组表示没配 */
  videoChannelList: VideoChannel[]
  sensorTemplateId: Id | null
  remark: string
}

// ---------------- SIM 卡 ----------------

export interface SimView {
  id: Id
  iccid: string
  msisdn: string | null
  carrier: string | null
  planName: string | null
  status: SimStatus
  activatedAt: Instant | null
  expiresAt: Instant | null
  orgId: Id
  remark: string | null
  createdAt: Instant
}

export interface SimForm {
  iccid: string
  msisdn: string
  carrier: string
  planName: string
  status: SimStatus
  activatedAt: Instant | null
  expiresAt: Instant | null
  orgId: Id | ''
  remark: string
}

export interface SimQuery {
  keyword?: string
  orgId?: Id
  status?: SimStatus
}

// ---------------- 驾驶员 ----------------

export interface DriverView {
  id: Id
  name: string
  phone: string | null
  idCardNo: string | null
  licenseNo: string | null
  licenseClass: string | null
  licenseExpiry: string | null
  certificateNo: string | null
  orgId: Id
  remark: string | null
  createdAt: Instant
}

export interface DriverForm {
  name: string
  phone: string
  idCardNo: string
  licenseNo: string
  licenseClass: string
  licenseExpiry: string
  certificateNo: string
  orgId: Id | ''
  remark: string
}

export interface DriverQuery {
  keyword?: string
  orgId?: Id
}

// ---------------- 注册审核 ----------------

export interface PendingRegistration {
  id: Id
  terminalId: string
  protocolVersion: string | null
  makerId: string | null
  model: string | null
  deviceNo: string | null
  plateColor: number
  plateNo: string | null
  remoteAddress: string | null
  attempts: number
  lastAttemptAt: Instant
  status: RegistrationStatus
  handledBy: string | null
  handledAt: Instant | null
}

// ---------------- 传感器模板 ----------------

export type SensorSource = 'PASS_THROUGH' | 'EXTRA'
export type SensorType =
  'U8' | 'I8' | 'U16' | 'I16' | 'U32' | 'I32' | 'FLOAT' | 'BIT' | 'BCD' | 'ASCII' | 'HEX'

export interface SensorField {
  key: string
  name: string
  source: SensorSource
  /** 透传类型或附加信息 ID */
  selector: number
  offset: number
  length: number
  type: SensorType
  scale: number | null
  addend: number | null
  unit: string | null
  bit: number | null
}

export interface SensorTemplateView {
  id: Id
  name: string
  fields: SensorField[]
  remark: string | null
}

export interface SensorTemplateForm {
  name: string
  fields: SensorField[]
  remark: string
}
