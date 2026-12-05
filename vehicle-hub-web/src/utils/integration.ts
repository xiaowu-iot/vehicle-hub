import type {
  BreakerState,
  ForwardLinkState,
  Jt809EventKind,
  Jt809EventStatus,
  VehicleScope,
} from '@/types/integration'
import { t } from '@/locales'

type Tag = 'success' | 'warning' | 'danger' | 'info' | 'primary'
type Labeled = { label: string; type: Tag }

/** 带标签类型的状态表：label 在读取时才翻译，切换语言后自动更新 */
function tagMap<K extends string>(ns: string, types: Record<K, Tag>): Record<K, Labeled> {
  const out = {} as Record<K, Labeled>
  for (const key of Object.keys(types) as K[]) {
    out[key] = {
      get label() {
        return t(`integration.enums.${ns}.${key}`)
      },
      type: types[key],
    }
  }
  return out
}

function labelMap<K extends string>(ns: string, keys: K[]): Record<K, string> {
  const out = {} as Record<K, string>
  for (const key of keys) {
    Object.defineProperty(out, key, { enumerable: true, get: () => t(`integration.enums.${ns}.${key}`) })
  }
  return out
}

export const BREAKER = tagMap<BreakerState>('breaker', {
  CLOSED: 'success',
  HALF_OPEN: 'warning',
  OPEN: 'danger',
})

export const FORWARD_LINK = tagMap<ForwardLinkState>('forwardLink', {
  IDLE: 'info',
  CONNECTING: 'primary',
  REGISTERING: 'primary',
  AUTHENTICATING: 'primary',
  ONLINE: 'success',
  BACKOFF: 'warning',
  CLOSED: 'info',
})

export const JT809_KINDS = labelMap<Jt809EventKind>('jt809Kind', [
  'POST_QUERY',
  'PLATFORM_INFO',
  'URGE_TODO',
  'WARN_NOTICE',
  'WARN_REPORT',
  'TAKE_PHOTO',
  'MONITOR',
  'TEXT',
  'TRAVEL_RECORD',
  'EMERGENCY_ACCESS',
  'STATIC_INFO',
  'EXCHANGE_CONTROL',
  'EXCHANGE_REPLY',
  'DRIVER_INFO',
  'WAYBILL',
  'VEHICLE_REGISTER',
  'LINK_NOTICE',
  'OTHER',
])

export const JT809_STATUS = tagMap<Jt809EventStatus>('jt809Status', {
  PENDING: 'danger',
  ANSWERED: 'success',
  EXPIRED: 'warning',
  DONE: 'success',
  FAILED: 'danger',
  INFO: 'info',
})

export function scopeText(scope: VehicleScope | null | undefined, orgName: (id: string) => string): string {
  if (!scope) return '—'
  switch (scope.type) {
    case 'ALL':
      return scope.includeUnregistered
        ? t('integration.scope.allWithUnregistered')
        : t('integration.scope.allVehicles')
    case 'ORG':
      return scope.ids.map(orgName).join(t('integration.scope.separator'))
    case 'VEHICLE':
      return t('integration.scope.vehicleCount', { n: scope.ids.length })
  }
}

export const allScope = (): VehicleScope => ({ type: 'ALL', ids: [], includeUnregistered: false })
