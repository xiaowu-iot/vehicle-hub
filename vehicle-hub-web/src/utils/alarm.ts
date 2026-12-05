import { t } from '@/locales'
import type { AlarmLevel, AlarmSource, HandleStatus } from '@/types/alarm'
import { lazyRecord } from './lazy'

type LevelType = 'info' | 'primary' | 'warning' | 'danger'
type HandleType = LevelType | 'success'

const LEVEL_TYPES: Record<AlarmLevel, LevelType> = { 1: 'info', 2: 'primary', 3: 'warning', 4: 'danger' }

export const ALARM_LEVELS = lazyRecord(
  () =>
    Object.fromEntries(
      ([1, 2, 3, 4] as const).map((l) => [l, { label: t(`dict.alarmLevel.${l}`), type: LEVEL_TYPES[l] }]),
    ) as Record<AlarmLevel, { label: string; type: LevelType }>,
)

export const ALARM_SOURCES = lazyRecord(
  () =>
    Object.fromEntries(
      (['TERMINAL', 'PLATFORM', 'ACTIVE_SAFETY', 'ENERGY', 'UPPER_PLATFORM'] as const).map((k) => [
        k,
        t(`dict.alarmSource.${k}`),
      ]),
    ) as Record<AlarmSource, string>,
)

const HANDLE_TYPES: Record<HandleStatus, HandleType> = {
  UNHANDLED: 'danger',
  CONFIRMED: 'warning',
  RESOLVED: 'success',
  FALSE_ALARM: 'info',
  IGNORED: 'info',
}

export const HANDLE_STATUS = lazyRecord(
  () =>
    Object.fromEntries(
      (Object.keys(HANDLE_TYPES) as HandleStatus[]).map((k) => [
        k,
        { label: t(`dict.handleStatus.${k}`), type: HANDLE_TYPES[k] },
      ]),
    ) as Record<HandleStatus, { label: string; type: HandleType }>,
)

export function levelOf(level: number) {
  const l = Math.min(4, Math.max(1, level)) as AlarmLevel
  return { label: t(`dict.alarmLevel.${l}`), type: LEVEL_TYPES[l] }
}
