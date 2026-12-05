import type { VehicleStatus } from '@/types/monitor'

/** 车辆状态色，和 styles 里的 --vh-status-* 保持一致（Canvas 里取不到 CSS 变量，这里写死） */
export const STATUS_COLORS = {
  alarm: '#dc2626',
  driving: '#16a34a',
  parked: '#2563eb',
  offline: '#9ca3af',
  never: '#cbd5e1',
} as const

export type StatusKey = keyof typeof STATUS_COLORS

export function statusKey(v: Pick<VehicleStatus, 'alarming' | 'online' | 'status'>): StatusKey {
  if (v.alarming && v.online) return 'alarm'
  switch (v.status) {
    case 'DRIVING':
      return 'driving'
    case 'PARKED':
      return 'parked'
    case 'NEVER':
      return 'never'
    default:
      return 'offline'
  }
}
