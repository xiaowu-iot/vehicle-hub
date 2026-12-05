/**
 * JT/T 808 终端参数的分组定义和值转换（终端运维 → 参数设置）。
 *
 * 文案都在 locales 的 terminalOps 模块里：参数名 `terminalOps.param.<key>`，说明 `terminalOps.paramHelp.<key>`（可选），
 * 选项 `terminalOps.option.<选项组>.<值>`。这里只存键名和取文案的函数，用的时候再翻译。
 */
import { t } from '@/locales'
import type { ParamValue, ParamValues, ParamVersion, RawBytes, StreamSettings } from '@/types/terminalOps'
import { ALARM_BITS, plateColorOptions } from './jt808'

export type ParamUnit =
  's' | 'min' | 'm' | 'km' | 'kmh' | 'deg' | 'times' | 'ms' | 'g' | 'percent' | 'kbps' | 'fps'

export interface SelectOption {
  value: number
  label: string
}

/** 位定义：label 是取文案的函数（可能复用已有字典），不在模块加载时翻译 */
export interface BitOption {
  bit: number
  label: () => string
}

interface NumberPart {
  /** 显示值 = 原始值 × scale */
  scale?: number
  precision?: number
  unit?: ParamUnit
  min?: number
  max?: number
}

export type ParamKind =
  | ({ kind: 'number' } & NumberPart)
  | { kind: 'text'; secret?: boolean; maxLength?: number }
  | { kind: 'select'; options: () => SelectOption[] }
  | { kind: 'bits'; bits: () => BitOption[] }
  /** 2019 版服务器地址：host:port，多个用分号分隔 */
  | { kind: 'servers' }
  /** 0x0032 违规行驶时段：DWORD 的四个字节依次是开始时、开始分、结束时、结束分 */
  | { kind: 'timeRange' }
  /** WORD 拆成高低两个字节分别填写（0x005D 碰撞参数） */
  | { kind: 'bytePair'; low: NumberPart & { key: string }; high: NumberPart & { key: string } }

export type ParamDef = ParamKind & {
  id: number
  key: string
  /** 只在这个版本里有（没写表示两个版本都有） */
  version?: ParamVersion
  /** 有说明文案 */
  help?: boolean
}

export interface ParamGroup {
  key: string
  params: ParamDef[]
}

const BYTE_MAX = 0xff
const WORD_MAX = 0xffff
const DWORD_MAX = 0xffffffff

const dword = (id: number, key: string, part: NumberPart = {}, extra: Partial<ParamDef> = {}): ParamDef =>
  ({ id, key, kind: 'number', min: 0, max: DWORD_MAX, ...part, ...extra }) as ParamDef
const word = (id: number, key: string, part: NumberPart = {}, extra: Partial<ParamDef> = {}): ParamDef =>
  ({ id, key, kind: 'number', min: 0, max: WORD_MAX, ...part, ...extra }) as ParamDef
const text = (id: number, key: string, extra: Partial<ParamDef> = {}): ParamDef =>
  ({ id, key, kind: 'text', maxLength: 255, ...extra }) as ParamDef
const select = (id: number, key: string, options: () => SelectOption[], extra: Partial<ParamDef> = {}) =>
  ({ id, key, kind: 'select', options, ...extra }) as ParamDef
/** 选项文案在 terminalOps.option.<group>.<值> */
const options = (group: string, values: number[]) => (): SelectOption[] =>
  values.map((value) => ({ value, label: t(`terminalOps.option.${group}.${value}`) }))
const alarmBits = (): BitOption[] =>
  Object.keys(ALARM_BITS).map((bit) => ({ bit: Number(bit), label: () => ALARM_BITS[Number(bit)] ?? bit }))
const bits = (id: number, key: string, options: () => BitOption[], extra: Partial<ParamDef> = {}) =>
  ({ id, key, kind: 'bits', bits: options, ...extra }) as ParamDef

const seconds: NumberPart = { unit: 's' }
const meters: NumberPart = { unit: 'm' }

/**
 * 参数分组。2019 版把服务器端口并进了地址（host:port），0x0018 / 0x0019 不再使用，所以服务器组分版本。
 * 报警位、车牌颜色复用已有字典。
 */
export const PARAM_GROUPS: ParamGroup[] = [
  {
    key: 'communication',
    params: [
      dword(0x0001, 'heartbeat', seconds),
      dword(0x0002, 'tcpTimeout', seconds),
      dword(0x0003, 'tcpRetries', { unit: 'times' }),
      dword(0x0004, 'udpTimeout', seconds),
      dword(0x0005, 'udpRetries', { unit: 'times' }),
      dword(0x0006, 'smsTimeout', seconds),
      dword(0x0007, 'smsRetries', { unit: 'times' }),
    ],
  },
  {
    key: 'server',
    params: [
      text(0x0013, 'mainHost', { version: '2013', help: true }),
      { id: 0x0013, key: 'mainServers', kind: 'servers', version: '2019', help: true },
      dword(0x0018, 'tcpPort', { max: WORD_MAX }, { version: '2013', help: true }),
      dword(0x0019, 'udpPort', { max: WORD_MAX }, { version: '2013' }),
      text(0x0010, 'mainApn'),
      text(0x0011, 'mainUser'),
      text(0x0012, 'mainPassword', { secret: true }),
      text(0x0017, 'backupHost', { version: '2013', help: true }),
      { id: 0x0017, key: 'backupServers', kind: 'servers', version: '2019' },
      text(0x0014, 'backupApn'),
      text(0x0015, 'backupUser'),
      text(0x0016, 'backupPassword', { secret: true }),
      { id: 0x0026, key: 'slaveBackupServers', kind: 'servers', version: '2019', help: true },
      text(0x0023, 'slaveApn', { version: '2019' }),
      text(0x0024, 'slaveUser', { version: '2019' }),
      text(0x0025, 'slavePassword', { version: '2019', secret: true }),
      text(0x001a, 'icMainHost'),
      dword(0x001b, 'icTcpPort', { max: WORD_MAX }),
      dword(0x001c, 'icUdpPort', { max: WORD_MAX }),
      text(0x001d, 'icBackupHost'),
    ],
  },
  {
    key: 'location',
    params: [
      select(0x0020, 'reportStrategy', options('reportStrategy', [0, 1, 2])),
      select(0x0021, 'reportScheme', options('reportScheme', [0, 1])),
      dword(0x0029, 'defaultInterval', seconds),
      dword(0x002c, 'defaultDistance', meters),
      dword(0x0027, 'sleepInterval', seconds),
      dword(0x002e, 'sleepDistance', meters),
      dword(0x0028, 'emergencyInterval', seconds),
      dword(0x002f, 'emergencyDistance', meters),
      dword(0x0022, 'driverAbsentInterval', seconds),
      dword(0x002d, 'driverAbsentDistance', meters),
      dword(0x0030, 'cornerAngle', { unit: 'deg', max: 179 }, { help: true }),
      word(0x0031, 'fenceRadius', meters, { help: true }),
      { id: 0x0032, key: 'violationPeriod', kind: 'timeRange', version: '2019', help: true },
    ],
  },
  {
    key: 'alarm',
    params: [
      dword(0x0055, 'maxSpeed', { unit: 'kmh' }),
      dword(0x0056, 'overspeedDuration', seconds),
      word(0x005b, 'overspeedWarningDelta', { unit: 'kmh', scale: 0.1, precision: 1 }, { help: true }),
      dword(0x0057, 'continuousDriving', seconds),
      dword(0x0058, 'dailyDriving', seconds),
      dword(0x0059, 'minRest', seconds),
      dword(0x005a, 'maxParking', seconds),
      word(0x005c, 'fatigueWarningDelta', seconds, { help: true }),
      {
        id: 0x005d,
        key: 'collision',
        kind: 'bytePair',
        low: { key: 'collisionTime', unit: 'ms', scale: 4, min: 0, max: BYTE_MAX },
        high: { key: 'collisionAcceleration', unit: 'g', scale: 0.1, precision: 1, min: 0, max: BYTE_MAX },
      },
      word(0x005e, 'rolloverAngle', { unit: 'deg' }),
      bits(0x0050, 'alarmMask', alarmBits, { help: true }),
      bits(0x0054, 'keyAlarm', alarmBits, { help: true }),
      bits(0x0051, 'alarmSms', alarmBits),
      bits(0x0052, 'alarmPhoto', alarmBits),
      bits(0x0053, 'alarmPhotoStore', alarmBits, { help: true }),
    ],
  },
  {
    key: 'vehicle',
    params: [
      text(0x0083, 'plateNo', { maxLength: 16 }),
      select(0x0084, 'plateColor', () => plateColorOptions),
      dword(0x0080, 'odometer', { unit: 'km', scale: 0.1, precision: 1 }),
      word(0x0081, 'province', {}, { help: true }),
      word(0x0082, 'city', {}, { help: true }),
    ],
  },
  {
    key: 'camera',
    params: [
      dword(0x0070, 'imageQuality', { min: 1, max: 10 }, { help: true }),
      dword(0x0071, 'brightness', { max: 255 }),
      dword(0x0072, 'contrast', { max: 127 }),
      dword(0x0073, 'saturation', { max: 127 }),
      dword(0x0074, 'chroma', { max: 255 }),
    ],
  },
  {
    key: 'phone',
    params: [
      text(0x0040, 'monitorPhone'),
      text(0x0048, 'listenPhone'),
      text(0x0043, 'smsPhone'),
      text(0x0044, 'alarmSmsPhone'),
      text(0x0049, 'privilegedSms'),
      text(0x0041, 'resetPhone'),
      text(0x0042, 'factoryResetPhone'),
      select(0x0045, 'answerStrategy', options('answerStrategy', [0, 1])),
      dword(0x0046, 'maxCallDuration', seconds),
      dword(0x0047, 'monthlyCallDuration', seconds),
    ],
  },
  {
    key: 'gnss',
    params: [
      bits(0x0090, 'gnssMode', () => GNSS_MODES),
      select(0x0091, 'gnssBaud', () => GNSS_BAUD.map((label, value) => ({ value, label }))),
      select(0x0092, 'gnssOutputFrequency', () => GNSS_OUTPUT.map((label, value) => ({ value, label }))),
      dword(0x0093, 'gnssCollectFrequency', seconds),
      select(0x0094, 'gnssUploadMode', options('gnssUploadMode', [0, 1, 2, 11, 12, 13])),
      dword(0x0095, 'gnssUploadSetting', {}, { help: true }),
    ],
  },
]

/** GNSS 波特率、详细定位数据输出频率（数值不翻译） */
const GNSS_BAUD = ['4800', '9600', '19200', '38400', '57600', '115200']
const GNSS_OUTPUT = ['500 ms', '1000 ms', '2000 ms', '3000 ms', '4000 ms']

/** GNSS 定位模式（卫星系统名不翻译） */
const GNSS_MODES: BitOption[] = [
  { bit: 0, label: () => 'GPS' },
  { bit: 1, label: () => 'BeiDou' },
  { bit: 2, label: () => 'GLONASS' },
  { bit: 3, label: () => 'Galileo' },
]

/** 1078 的音视频参数：在「视频配置」里编辑，文案键 terminalOps.videoParam.<key> */
export const VIDEO_PARAMS: Record<number, string> = {
  0x0075: 'avParameters',
  0x0076: 'channelList',
  0x0077: 'channelVideo',
  0x0079: 'alarmRecording',
  0x007a: 'videoAlarmMask',
  0x007b: 'imageAnalysis',
  0x007c: 'sleepWakeup',
}
export const VIDEO_PARAM_IDS = Object.keys(VIDEO_PARAMS).map(Number)

/** 参数 ID → 参数定义（同一个 ID 在两个版本里定义不同时取当前版本的） */
export function paramDefOf(id: number, version: ParamVersion): ParamDef | undefined {
  for (const g of PARAM_GROUPS) {
    const def = g.params.find((p) => p.id === id && (!p.version || p.version === version))
    if (def) return def
  }
  return undefined
}

/** 参数显示名：分组里定义过的、视频参数，其余显示十六进制 ID */
export function paramLabel(id: number, version: ParamVersion): string {
  const def = paramDefOf(id, version)
  if (def) return t(`terminalOps.param.${def.key}`)
  const video = VIDEO_PARAMS[id]
  return video ? t(`terminalOps.videoParam.${video}`) : hexId(id)
}

/** 参数值的文字表示（确认弹窗、高级页的列表用） */
export function displayValue(id: number, value: ParamValue | undefined, version: ParamVersion): string {
  if (value == null) return '—'
  const def = paramDefOf(id, version)
  if (def && typeof value === 'number') {
    switch (def.kind) {
      case 'select':
        return def.options().find((o) => o.value === value)?.label ?? String(value)
      case 'bits': {
        const names = def
          .bits()
          .filter((b) => ((value >>> b.bit) & 1) === 1)
          .map((b) => b.label())
        return names.length
          ? names.join(t('terminalOps.params.separator'))
          : t('terminalOps.params.noneSelected')
      }
      case 'number': {
        const shown = Number((value * (def.scale ?? 1)).toFixed(def.precision ?? 0))
        return def.unit ? `${shown} ${t(`terminalOps.unit.${def.unit}`)}` : String(shown)
      }
      case 'timeRange':
        return dwordToTimeRange(value)!.join(' - ')
      default:
        return String(value)
    }
  }
  if (def && 'secret' in def && def.secret && typeof value === 'string') return value ? '******' : ''
  if (typeof value === 'number' || typeof value === 'string' || typeof value === 'boolean')
    return String(value)
  if (isRawBytes(value)) return value.hex || t('terminalOps.params.emptyBytes')
  return t('terminalOps.params.structured')
}

// ---------------- 值转换 ----------------

/** 0x0104 应答（CommandView.replyBody 的 JSON）→ 参数值。键是十进制参数 ID */
export function parseParamReply(replyBody: string | null): ParamValues {
  if (!replyBody) return {}
  const raw = JSON.parse(replyBody) as Record<string, ParamValue>
  const values: ParamValues = {}
  for (const [k, v] of Object.entries(raw)) values[Number(k)] = v
  return values
}

export const isRawBytes = (v: unknown): v is RawBytes =>
  typeof v === 'object' && v !== null && 'hex' in v && Object.keys(v).length === 1

export function hexId(id: number): string {
  return `0x${id.toString(16).toUpperCase().padStart(4, '0')}`
}

/** 0x0001 / 1 → 数字；不合法返回 NaN */
export function parseId(text: string): number {
  const t = text.trim()
  if (/^0x[0-9a-f]+$/i.test(t)) return parseInt(t.slice(2), 16)
  return /^\d+$/.test(t) ? Number(t) : NaN
}

export interface ServerAddress {
  host: string
  port: number | undefined
}

/** 2019 版服务器地址「host:port;host:port」↔ 列表。IPv6 不在 808 的使用范围内，按最后一个冒号拆 */
export function parseServers(value: string | undefined): ServerAddress[] {
  if (!value) return []
  return value
    .split(';')
    .map((s) => s.trim())
    .filter(Boolean)
    .map((s) => {
      const i = s.lastIndexOf(':')
      if (i < 0) return { host: s, port: undefined }
      const port = Number(s.slice(i + 1))
      return { host: s.slice(0, i), port: Number.isInteger(port) ? port : undefined }
    })
}

export function formatServers(list: ServerAddress[]): string {
  return list
    .filter((s) => s.host.trim())
    .map((s) => (s.port ? `${s.host.trim()}:${s.port}` : s.host.trim()))
    .join(';')
}

/** 0x0032：DWORD ↔ ['HH:mm', 'HH:mm'] */
export function dwordToTimeRange(v: number | undefined): [string, string] | undefined {
  if (v == null) return undefined
  const b = [(v >>> 24) & 0xff, (v >>> 16) & 0xff, (v >>> 8) & 0xff, v & 0xff]
  const pad = (n: number) => String(Math.min(n, 99)).padStart(2, '0')
  return [`${pad(b[0]!)}:${pad(b[1]!)}`, `${pad(b[2]!)}:${pad(b[3]!)}`]
}

export function timeRangeToDword(range: [string, string]): number {
  const [sh, sm] = range[0].split(':').map(Number)
  const [eh, em] = range[1].split(':').map(Number)
  return ((sh! << 24) | (sm! << 16) | (eh! << 8) | em!) >>> 0
}

/** 数字 → 定长大写十六进制（BYTE 2 位、WORD 4 位、DWORD 8 位） */
export function numberToHex(value: number, bytes: 1 | 2 | 4): string {
  return (value >>> 0)
    .toString(16)
    .toUpperCase()
    .padStart(bytes * 2, '0')
    .slice(-bytes * 2)
}

/** 位掩码 ↔ 位列表 */
export function maskToBits(mask: number | undefined): number[] {
  if (!mask) return []
  return Array.from({ length: 32 }, (_, i) => i).filter((i) => ((mask >>> i) & 1) === 1)
}

export function bitsToMask(list: number[]): number {
  return list.reduce((m, b) => (m | (1 << b)) >>> 0, 0)
}

/** 两个参数值是否相同（结构化参数按 JSON 比较） */
export function sameValue(a: ParamValue | undefined, b: ParamValue | undefined): boolean {
  if (a === b) return true
  if (a == null || b == null) return false
  if (typeof a === 'object' || typeof b === 'object') return JSON.stringify(a) === JSON.stringify(b)
  return false
}

// ---------------- 1078 视频参数的默认值和取值范围 ----------------

export const ENCODING_MODES = [0, 1, 2]
export const RESOLUTIONS = [0, 1, 2, 3, 4, 5, 6]
/** 分辨率名称是通用写法，不翻译 */
export const RESOLUTION_NAMES: Record<number, string> = {
  0: 'QCIF',
  1: 'CIF',
  2: 'WCIF',
  3: 'D1',
  4: 'WD1',
  5: '720P',
  6: '1080P',
}
/** OSD 字幕叠加位：bit0~6 */
export const OSD_BITS = [0, 1, 2, 3, 4, 5, 6]
/** 0x007A 视频相关报警屏蔽字：bit0~6 */
export const VIDEO_ALARM_BITS = [0, 1, 2, 3, 4, 5, 6]

export const defaultStream = (): StreamSettings => ({
  encodingMode: 0,
  resolution: 1,
  keyFrameInterval: 25,
  frameRate: 15,
  bitrate: 512,
})

/** JT/T 1078 表 12 的音视频编码类型（编码名不翻译） */
export const AV_CODECS: Record<number, string> = {
  1: 'G.721',
  2: 'G.722',
  3: 'G.723',
  4: 'G.728',
  5: 'G.729',
  6: 'G.711A',
  7: 'G.711U',
  8: 'G.726',
  9: 'G.729A',
  10: 'DVI4_3',
  11: 'DVI4_4',
  12: 'DVI4_8K',
  13: 'DVI4_16K',
  14: 'LPC',
  15: 'S16BE_STEREO',
  16: 'S16BE_MONO',
  17: 'MPEGAUDIO',
  18: 'LPCM',
  19: 'AAC',
  20: 'WMA9STD',
  21: 'HEAAC',
  22: 'PCM_VOICE',
  23: 'PCM_AUDIO',
  24: 'AACLC',
  25: 'MP3',
  26: 'ADPCMA',
  27: 'MP4AUDIO',
  28: 'AMR',
  91: 'Transparent',
  98: 'H.264',
  99: 'H.265',
  100: 'AVS',
  101: 'SVAC',
}
export const SAMPLE_RATES = ['8 kHz', '22.05 kHz', '44.1 kHz', '48 kHz']
export const SAMPLE_BITS = ['8 bit', '16 bit', '32 bit']
