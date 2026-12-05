import { t } from '@/locales'
import type { CommandStatus, CommandType } from '@/types/command'
import { lazyArray, lazyRecord } from './lazy'

export interface CommandMeta {
  type: CommandType
  label: string
  messageId: string
  description: string
  /** 写操作（影响终端状态）下发前二次确认 */
  dangerous?: boolean
}

/** 页面可下发的指令（和后端 CommandJson.Type 一致；SET_AREAS 走电子围栏页）：类型、消息 ID、是否危险 */
const COMMAND_DEFS: { type: CommandType; messageId: string; dangerous?: boolean }[] = [
  { type: 'QUERY_LOCATION', messageId: '0x8201' },
  { type: 'TRACK_LOCATION', messageId: '0x8202' },
  { type: 'SEND_TEXT', messageId: '0x8300' },
  { type: 'TAKE_PHOTO', messageId: '0x8801' },
  { type: 'QUERY_PARAMETERS', messageId: '0x8104 / 0x8106' },
  { type: 'SET_PARAMETERS', messageId: '0x8103', dangerous: true },
  { type: 'QUERY_ATTRIBUTES', messageId: '0x8107' },
  { type: 'CONTROL_TERMINAL', messageId: '0x8105', dangerous: true },
  { type: 'CONTROL_VEHICLE', messageId: '0x8500', dangerous: true },
  { type: 'CALL_BACK', messageId: '0x8400' },
  { type: 'CONFIRM_ALARM', messageId: '0x8203' },
  { type: 'COLLECT_RECORDER', messageId: '0x8700' },
  { type: 'UPGRADE', messageId: '0x8108', dangerous: true },
  { type: 'DELETE_AREAS', messageId: '0x8601 ~ 0x8607', dangerous: true },
]

/** 名称和说明读取时才翻译（`command.meta.<类型>.label / description`） */
export const COMMANDS = lazyArray<CommandMeta>(() =>
  COMMAND_DEFS.map((d) => ({
    ...d,
    label: t(`command.meta.${d.type}.label`),
    description: t(`command.meta.${d.type}.description`),
  })),
)

export const commandMeta = (type: string) => COMMANDS.find((c) => c.type === type)

const STATUS_TYPES: Record<CommandStatus, 'success' | 'warning' | 'danger' | 'info' | 'primary'> = {
  PENDING: 'primary',
  SUCCESS: 'success',
  FAILURE: 'danger',
  UNSUPPORTED: 'warning',
  OFFLINE: 'info',
  TIMEOUT: 'warning',
  ERROR: 'danger',
}

export const COMMAND_STATUS = lazyRecord(
  () =>
    Object.fromEntries(
      (Object.keys(STATUS_TYPES) as CommandStatus[]).map((k) => [
        k,
        { label: t(`command.status.${k}`), type: STATUS_TYPES[k] },
      ]),
    ) as Record<CommandStatus, { label: string; type: (typeof STATUS_TYPES)[CommandStatus] }>,
)

export const TERMINAL_CONTROLS = lazyArray(() =>
  [1, 2, 3, 4, 5, 6, 7].map((value) => ({ value, label: t(`command.terminalControl.${value}`) })),
)

/** 分辨率就是数字，不用翻译 */
export const PHOTO_RESOLUTIONS = [
  { value: 1, label: '320×240' },
  { value: 2, label: '640×480' },
  { value: 3, label: '800×600' },
  { value: 4, label: '1024×768' },
  { value: 5, label: '176×144' },
  { value: 6, label: '352×288' },
  { value: 7, label: '704×288' },
  { value: 8, label: '704×576' },
]

const RECORDER_CODES = [
  0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15,
]

/** GB/T 19056 采集命令字 */
export const RECORDER_COMMANDS = lazyArray(() =>
  RECORDER_CODES.map((value) => ({
    value,
    label: `0x${value.toString(16).padStart(2, '0')} ${t(`command.recorder.${value}`)}`,
  })),
)

/** 文本标志位 */
export const TEXT_FLAGS = lazyArray(() =>
  [0, 2, 3, 4].map((bit) => ({ bit, label: t(`command.textFlag.${bit}`) })),
)

/** 十六进制字符串 → base64（后端 byte[] 字段按 base64 接收） */
export function hexToBase64(hex: string): string {
  const clean = hex.replace(/\s+/g, '')
  if (clean.length % 2 || /[^0-9a-f]/i.test(clean)) throw new Error(t('command.error.invalidHex'))
  let bin = ''
  for (let i = 0; i < clean.length; i += 2) bin += String.fromCharCode(parseInt(clean.slice(i, i + 2), 16))
  return btoa(bin)
}

export async function fileToBase64(file: File): Promise<string> {
  const bytes = new Uint8Array(await file.arrayBuffer())
  let bin = ''
  const chunk = 0x8000
  for (let i = 0; i < bytes.length; i += chunk) bin += String.fromCharCode(...bytes.subarray(i, i + chunk))
  return btoa(bin)
}

/** 参数 ID：支持 0x0001 和十进制 */
export function parseParamId(text: string): number {
  const s = text.trim()
  const n = /^0x/i.test(s) ? parseInt(s, 16) : Number(s)
  if (!Number.isInteger(n) || n < 0) throw new Error(t('command.error.invalidParamId', { id: text }))
  return n
}
