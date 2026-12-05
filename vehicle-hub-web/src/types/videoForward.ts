import type { Id, Instant } from './common'

/** 对外提供的格式（后端 ForwardFormat） */
export type ForwardFormat = 'FLV' | 'WS_FLV' | 'HLS' | 'FMP4' | 'TS' | 'RTSP' | 'RTMP' | 'WEBRTC'

export const FORWARD_FORMATS: ForwardFormat[] = [
  'FLV',
  'WS_FLV',
  'HLS',
  'FMP4',
  'TS',
  'RTSP',
  'RTMP',
  'WEBRTC',
]

/** 当前生效的转发设置；两个密钥只告诉有没有配置 */
export interface ForwardSettingsView {
  enabled: boolean
  apiUrl: string
  apiSecretSet: boolean
  hookSecretSet: boolean
  hookAllowedIps: string
  hookBaseUrl: string
  app: string
  pushUrl: string
  formats: ForwardFormat[]
  httpBaseUrl: string
  rtspBaseUrl: string
  rtmpBaseUrl: string
  streamType: 'MAIN' | 'SUB'
  audio: boolean
  graceSeconds: number
  tokenTtlMinutes: number
  /** 回调地址（密钥用 *** 代替），键如 hook.on_play */
  hookUrls: Record<string, string>
  /** 本节点能不能在页面上改设置 */
  runtimeSettings: boolean
}

export interface ForwardCheck {
  key: string
  value: string
  ok: boolean
  required: boolean
  hint: string
}

export interface ForwardTestResult {
  ok: boolean
  message: string
  mediaServerId: string | null
  checks: ForwardCheck[]
}

export interface ForwardApplyResult {
  changed: number
  checks: ForwardCheck[]
}

export interface ForwardUrlRequest {
  vehicleId?: Id
  terminalId?: string
  channel: number
}

/** 播放地址：键是 flv、ws-flv、hls、fmp4、ts、rtsp、rtmp、webrtc 中启用的那些 */
export interface ForwardPlay {
  terminalId: string
  channel: number
  stream: string
  urls: Record<string, string>
  expiresAt: Instant
}

export interface ForwardRelayStatus {
  state: string
  lastError: string
  bytesOut: number
}

export interface ForwardSession {
  streamId: string
  terminalId: string
  channel: number
  stream: string
  since: Instant
  holdUntil: Instant
  publishing: boolean
  viewers: number
  relay: ForwardRelayStatus | null
}
