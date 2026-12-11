import { t } from '@/locales'
import type { Option } from '@/types/common'
import type { DeviceStatus, Protocol, RegistrationStatus, SimStatus } from '@/types/ledger'
import { lazyArray } from './lazy'

type TagType = Option['type']

/**
 * 枚举 → 文案和标签颜色，表格、下拉框共用。
 * 文案存在 `dict.<组>.<枚举值>` 这个键下，读 `label()` / `options` 时才翻译，所以随语言切换。
 * `options` 是 getter，模板里每次渲染都按当前语言重新生成。
 */
function dict<K extends string>(group: string, entries: Record<K, TagType | undefined>) {
  const keys = Object.keys(entries) as K[]
  return {
    get options(): Option<K>[] {
      return keys.map((value) => ({ value, label: t(`dict.${group}.${value}`), type: entries[value] }))
    },
    label: (k: K | null | undefined) => (k ? (keys.includes(k) ? t(`dict.${group}.${k}`) : k) : '—'),
    type: (k: K | null | undefined) => (k ? entries[k] : undefined) ?? 'info',
  }
}

export const deviceStatus = dict<DeviceStatus>('deviceStatus', {
  ACTIVE: 'success',
  DISABLED: 'warning',
  RETIRED: 'info',
})

export const simStatus = dict<SimStatus>('simStatus', {
  INACTIVE: 'info',
  ACTIVE: 'success',
  SUSPENDED: 'warning',
  CANCELLED: 'danger',
})

export const registrationStatus = dict<RegistrationStatus>('registrationStatus', {
  PENDING: 'warning',
  APPROVED: 'success',
  REJECTED: 'danger',
})

/** 协议名是标准编号，中英文一样，不走翻译 */
const PROTOCOL_NAMES: Record<Protocol, [string, TagType]> = {
  JT808: ['JT/T 808', 'primary'],
  JT1078: ['JT/T 1078', 'primary'],
  JT809: ['JT/T 809', 'primary'],
  GB32960: ['GB/T 32960', 'success'],
  HJ1239: ['HJ 1239', 'success'],
  HJ1322: ['HJ 1322', 'success'],
  GB28181: ['GB/T 28181', 'warning'],
}

export const protocols = {
  options: (Object.entries(PROTOCOL_NAMES) as [Protocol, [string, TagType]][]).map(
    ([value, [label, type]]) => ({ value, label, type }),
  ),
  label: (k: Protocol | null | undefined) => (k ? (PROTOCOL_NAMES[k]?.[0] ?? k) : '—'),
  type: (k: Protocol | null | undefined) => (k ? PROTOCOL_NAMES[k]?.[1] : undefined) ?? 'info',
}

/** 终端接入用的协议。JT/T 1078 走在 808 连接上（视频），JT/T 809 是平台之间的协议，都不是终端的接入协议 */
export const ACCESS_PROTOCOLS: Protocol[] = ['JT808', 'GB32960', 'HJ1239', 'HJ1322']

/** 808 协议版本（新的在前） */
export const PROTOCOL_VERSIONS = ['2019', '2013', '2011']

/** 各接入协议可选的版本：808 有三个年份版本；32960、HJ 1239、HJ 1322 目前各一版，留着可以手填新版本 */
export const VERSIONS_BY_PROTOCOL: Partial<Record<Protocol, string[]>> = {
  JT808: PROTOCOL_VERSIONS,
  GB32960: ['2016'],
  HJ1239: ['2021'],
  HJ1322: ['2023'],
}

const SAFETY_DIALECT_CODES = ['SU', 'GD', 'ZHE', 'CHUAN', 'JI', 'SHAAN', 'XIANG', 'HEI', 'HU', 'JING']

/**
 * 主动安全（ADAS / DSM 等）的地方标准。报文结构分两族：苏标族（报警标识里终端 ID 7 字节，多数地方标准沿用）
 * 和粤标（30 字节）。解析时平台按报警标识长度自动识别结构；这里记录终端遵循的是哪个地方标准，便于台账管理和对接。
 */
export const SAFETY_DIALECTS = lazyArray(() =>
  SAFETY_DIALECT_CODES.map((value) => ({ value, label: t(`dict.safetyDialect.${value}`) })),
)
