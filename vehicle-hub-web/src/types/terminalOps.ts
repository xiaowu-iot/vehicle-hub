/**
 * 终端运维：终端参数（0x8103 / 0x0104）的值，和后端 core 的 ParameterValue 对应。
 * 查询应答里的值改完可以原样放进 SET_PARAMETERS 提交。
 */

/** 原始字节（大写十六进制） */
export interface RawBytes {
  hex: string
}

/** 一路码流的编码设置（0x0075、0x0077 里实时流、存储流各一组） */
export interface StreamSettings {
  /** 0 CBR 1 VBR 2 ABR */
  encodingMode: number
  /** 0 QCIF 1 CIF 2 WCIF 3 D1 4 WD1 5 720P 6 1080P */
  resolution: number
  /** 关键帧间隔（帧） */
  keyFrameInterval: number
  /** 目标帧率（帧/秒） */
  frameRate: number
  /** 目标码率（kbps） */
  bitrate: number
}

/** 0x0075 音视频参数 */
export interface AvParameters {
  live: StreamSettings
  storage: StreamSettings
  /** OSD 字幕叠加位 */
  osd: number
  audioOutput: boolean
}

/** 0 音视频 1 音频 2 视频 */
export type ChannelType = 0 | 1 | 2

export interface VideoChannel {
  physical: number
  logical: number
  type: ChannelType
  ptz: boolean
}

/** 0x0076 音视频通道列表 */
export interface ChannelList {
  channels: VideoChannel[]
}

export interface ChannelVideo {
  channel: number
  live: StreamSettings
  storage: StreamSettings
  osd: number
}

/** 0x0077 单独视频通道参数 */
export interface ChannelVideoParameters {
  channels: ChannelVideo[]
}

/** 0x0079 特殊报警录像参数 */
export interface AlarmRecording {
  /** 占主存储器的阈值（%） */
  storageThreshold: number
  /** 持续时间（分钟） */
  duration: number
  /** 报警前多少分钟开始标记（分钟） */
  startOffset: number
}

/** 0x007B 图像分析报警参数 */
export interface ImageAnalysis {
  passengerLimit: number
  fatigueThreshold: number
}

export interface WakePeriod {
  enabled: boolean
  /** HH:mm */
  start: string
  end: string
}

/** 0x007C 终端休眠唤醒模式 */
export interface SleepWakeup {
  modes: number
  conditions: number
  days: number
  periods: WakePeriod[]
}

export type StructuredValue =
  AvParameters | ChannelList | ChannelVideoParameters | AlarmRecording | ImageAnalysis | SleepWakeup

export type ParamValue = number | string | boolean | RawBytes | StructuredValue

/** 参数 ID → 值 */
export type ParamValues = Record<number, ParamValue>

/** 0x1003 终端音视频属性 */
export interface AvAttributes {
  audioCodec: number
  audioChannels: number
  /** 0 8kHz 1 22.05kHz 2 44.1kHz 3 48kHz */
  sampleRate: number
  /** 0 8 位 1 16 位 2 32 位 */
  sampleBits: number
  audioFrameLength: number
  audioOutput: boolean
  videoCodec: number
  maxAudioChannels: number
  maxVideoChannels: number
}

/** 808 参数的编码在 2019 版和 2011 / 2013 版之间有差别（服务器地址和端口），按这两档处理 */
export type ParamVersion = '2019' | '2013'
