/**
 * JT/T 808 位定义和常用字典（按 2019 版，兼容 2011 / 2013）。
 * 文案在 `dict.*` 下，这里的导出都是读取时才翻译（见 lazy.ts），切换语言后自动更新。
 */
import { t } from '@/locales'
import { lazyArray, lazyRecord } from './lazy'

const ALARM_BIT_IDS = Array.from({ length: 32 }, (_, i) => i)
/** 状态位中值得展示的位（为 1 时显示） */
const STATUS_BIT_IDS = [0, 1, 2, 3, 4, 5, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22]

function named(prefix: string, ids: number[]): Record<number, string> {
  return Object.fromEntries(ids.map((id) => [id, t(`dict.${prefix}.${id}`)]))
}

/** 报警标志位（0x0200 报警标志，32 位） */
export const ALARM_BITS: Record<number, string> = lazyRecord(() => named('alarmBit', ALARM_BIT_IDS))

/** 状态位中值得展示的位（为 1 时显示） */
export const STATUS_BITS: Record<number, string> = lazyRecord(() => named('statusBit', STATUS_BIT_IDS))

function bits(flags: number | null | undefined, prefix: string, ids: number[]): string[] {
  if (flags == null) return []
  // 无符号右移，第 31 位也能正确判断
  return ids.filter((bit) => ((flags >>> bit) & 1) === 1).map((bit) => t(`dict.${prefix}.${bit}`))
}

export const alarmBitNames = (flags: number | null | undefined) => bits(flags, 'alarmBit', ALARM_BIT_IDS)

export function statusBitNames(flags: number | null | undefined): string[] {
  const names = bits(flags, 'statusBit', STATUS_BIT_IDS)
  if (flags != null) {
    // 载货状态：0 空车 1 半载 2 保留 3 满载，空车不显示
    const load = (flags >>> 8) & 0b11
    if (load) names.push(t(`dict.loadState.${load}`))
  }
  return names
}

const PLATE_STYLES: Record<number, { color: string; text: string }> = {
  0: { color: '#9ca3af', text: '#fff' },
  1: { color: '#1d4ed8', text: '#fff' },
  2: { color: '#facc15', text: '#111' },
  3: { color: '#111827', text: '#fff' },
  4: { color: '#f9fafb', text: '#111' },
  5: { color: '#16a34a', text: '#fff' },
  9: { color: '#6b7280', text: '#fff' },
  91: { color: '#eab308', text: '#111' },
  92: { color: '#15803d', text: '#fff' },
  93: { color: '#84cc16', text: '#111' },
  94: { color: '#22c55e', text: '#fff' },
}

/** 车牌颜色（JT/T 415） */
export const PLATE_COLORS: Record<number, { label: string; color: string; text: string }> = lazyRecord(() =>
  Object.fromEntries(
    Object.entries(PLATE_STYLES).map(([code, style]) => [
      code,
      { label: t(`dict.plateColor.${code}`), ...style },
    ]),
  ),
)

export const plateColorOptions = lazyArray(() =>
  Object.keys(PLATE_STYLES).map((code) => ({ label: t(`dict.plateColor.${code}`), value: Number(code) })),
)

/** 多媒体类型、格式、事件 */
export const MEDIA_TYPES = lazyArray(() => [0, 1, 2].map((i) => t(`dict.mediaType.${i}`)))
export const MEDIA_FORMATS = ['JPEG', 'TIF', 'MP3', 'WAV', 'WMV']
export const MEDIA_EVENTS = lazyArray(() => Array.from({ length: 8 }, (_, i) => t(`dict.mediaEvent.${i}`)))

/** 主动安全类别 */
export const SAFETY_CATEGORIES: Record<string, string> = lazyRecord(() =>
  Object.fromEntries(['ADAS', 'DSM', 'TPMS', 'BSD'].map((k) => [k, t(`dict.safetyCategory.${k}`)])),
)

/** GB/T 32960 命令单元 */
export const ENERGY_COMMANDS: Record<number, string> = lazyRecord(() =>
  Object.fromEntries(Array.from({ length: 8 }, (_, i) => [i + 1, t(`dict.energyCommand.${i + 1}`)])),
)

/** HJ 1239 命令单元（0x05 终端校时、0x06 拆除报警） */
export const HJ1239_COMMANDS: Record<number, string> = lazyRecord(() =>
  Object.fromEntries(Array.from({ length: 8 }, (_, i) => [i + 1, t(`dict.hj1239Command.${i + 1}`)])),
)

/** HJ 1322 命令单元（0x05 拆除报警、0x06 终端校时，和 HJ 1239 相反） */
export const HJ1322_COMMANDS: Record<number, string> = lazyRecord(() =>
  Object.fromEntries(Array.from({ length: 8 }, (_, i) => [i + 1, t(`dict.hj1322Command.${i + 1}`)])),
)

/** 按协议取命令单元名称，没有的显示十六进制 */
export function energyCommandName(protocol: string | null | undefined, command: number): string {
  const names =
    protocol === 'HJ1322' ? HJ1322_COMMANDS : protocol === 'HJ1239' ? HJ1239_COMMANDS : ENERGY_COMMANDS
  return names[command] ?? `0x${command.toString(16)}`
}
