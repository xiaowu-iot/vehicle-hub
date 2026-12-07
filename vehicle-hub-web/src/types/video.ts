import type { Id, Instant } from './common'

export type StreamType = 'MAIN' | 'SUB'

export interface LiveRequest {
  terminalId?: string
  vehicleId?: Id
  channel: number
  streamType?: StreamType
  audio?: boolean
}

export interface TalkRequest {
  terminalId?: string
  vehicleId?: Id
  channel?: number
}

export interface PlaybackRequest {
  terminalId?: string
  vehicleId?: Id
  channel: number
  start: Instant
  end: Instant
  mediaType?: number
  streamType?: number
  storageType?: number
  playMode?: number
  speed?: number
}

export type PlaybackAction = 'START' | 'PAUSE' | 'STOP' | 'FAST_FORWARD' | 'REWIND' | 'SEEK' | 'KEYFRAME'

export interface PlaybackControlRequest {
  action: PlaybackAction
  speed?: number
  seekTime?: Instant
}

export interface MediaInfo {
  videoCodec: string | null
  audioCodec: string | null
  streamType: string | null
  audio: boolean
}

export interface RelayUrls {
  flv: string | null
  hls: string | null
  webrtc: string | null
}

/** 播放信息：url 为带令牌的 FLV 地址（对讲时是 WebSocket 地址），相对路径表示同源 */
export interface PlayView {
  streamId: string
  terminalId: string
  channel: number
  purpose: string
  url: string
  /** 同一路视频的 WS-FLV 地址：多画面时优先用它，不占浏览器对同一主机的 HTTP 连接名额；为空时用 url */
  wsUrl: string | null
  audioUrl: string | null
  token: string
  expiresAt: Instant
  streaming: boolean
  media: MediaInfo | null
  relay: RelayUrls | null
}

export interface StreamStatus {
  streamId: string
  terminalId: string
  channel: number
  kind: string
  purpose: string
  phase: string
  publishing: boolean
  viewers: number
  listeners: number
  videoCodec: string | null
  audioCodec: string | null
  bitrateKbps: number
  frameRate: number
  frames: number
  startedAt: Instant
  publisher: string | null
  relay: { state: string; lastError: string | null; bytesOut: number } | null
}

export interface Recording {
  channel: number
  start: Instant
  end: Instant
  alarmFlags: number
  mediaType: number
  streamType: number
  storageType: number
  size: number
}

export interface RecordingQuery {
  terminalId?: string
  vehicleId?: Id
  channel?: number
  start: Instant
  end: Instant
  alarmFlags?: number
  mediaType?: number
  streamType?: number
  storageType?: number
}

/** 视频格子里要播的内容 */
export interface CellSource {
  key: string
  title: string
  vehicleId?: Id
  terminalId?: string
  channel: number
  /** live：实时；playback：回放（父组件先调回放接口拿到 PlayView） */
  mode: 'live' | 'playback'
  playView?: PlayView
  /** 国标通道：经 ZLMediaKit 播放（没有主子码流、随路声音） */
  gb?: GbCellSource
}

export interface GbCellSource {
  deviceId: string
  channelId: string
  /** 通道记录 ID（云台控制用） */
  channelRowId: Id
  /** 能控云台 */
  ptz: boolean
}
