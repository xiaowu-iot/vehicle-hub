import { defineStore } from 'pinia'
import { computed, ref, shallowRef, triggerRef } from 'vue'
import { t } from '@/locales'
import { monitorApi } from '@/api/monitor'
import { tokenHolder } from '@/api/token'
import type { Id } from '@/types/common'
import type { VehicleStatus } from '@/types/monitor'
import type { LocationItem, RealtimeEventType, RealtimeMessage, RealtimeMessageOf } from '@/types/realtime'
import { ReconnectingSocket, type SocketStatus } from '@/utils/socket'
import { wsUrl } from '@/utils/url'

type Handler<T extends RealtimeEventType> = (msg: RealtimeMessageOf<T>) => void

/** 认为车辆在行驶的最低速度，和后端 MonitorService 一致 */
const DRIVING_SPEED = 1

/**
 * 实时数据中心：一条 WebSocket 连接，维护全部可见车辆的最新状态。
 *
 * 车辆状态放在普通 Map 里，用 `version` 计数触发更新：几千辆车每秒一批位置，
 * 如果整个 Map 做成深层响应式，每个字段赋值都会触发依赖收集，代价远高于一次性通知。
 */
export const useRealtimeStore = defineStore('realtime', () => {
  const status = ref<SocketStatus>('closed')
  const vehicles = shallowRef(new Map<Id, VehicleStatus>())
  /** 终端号 → 车辆 ID，位置推送里没绑车的终端要靠它找 */
  const byTerminal = new Map<string, Id>()
  const loaded = ref(false)
  const loading = ref(false)
  /** 最近一次位置批次里变化的车辆，地图只重绘这些 */
  const lastChanged = shallowRef<Id[]>([])
  /** 每次状态变化加一：需要「同一个对象内容变了」也能触发的地方 watch 它 */
  const version = ref(0)

  const handlers = new Map<RealtimeEventType, Set<(msg: RealtimeMessage) => void>>()
  let refCount = 0

  const statusText = computed(() =>
    t(
      {
        open: 'layout.realtime.open',
        connecting: 'layout.realtime.connecting',
        closed: 'layout.realtime.closed',
      }[status.value],
    ),
  )

  const socket = new ReconnectingSocket({
    url: async () => {
      const tokens = tokenHolder.current()
      if (!tokens) return null
      // 访问令牌快过期就先刷新，避免握手被拒
      if (Date.parse(tokens.accessTokenExpiresAt) - Date.now() < 30_000 && !(await tokenHolder.refresh())) {
        return null
      }
      return wsUrl(`/ws/realtime?token=${encodeURIComponent(tokenHolder.accessToken() ?? '')}`)
    },
    heartbeat: JSON.stringify({ type: 'ping' }),
    onStatus: (s) => (status.value = s),
    onOpen: () => {
      // 断线期间丢的状态变化靠重新拉一次快照补上
      if (loaded.value) void reload()
    },
    onMessage: (data) => {
      if (typeof data !== 'string') return
      let msg: RealtimeMessage
      try {
        msg = JSON.parse(data) as RealtimeMessage
      } catch {
        return
      }
      dispatch(msg)
    },
  })

  function dispatch(msg: RealtimeMessage): void {
    switch (msg.type) {
      case 'location':
        applyLocations(msg.items)
        break
      case 'device.online':
      case 'device.offline':
        applyOnline(msg.data.device.vehicleId, msg.data.device.terminalId, msg.type === 'device.online')
        break
      case 'safety.alarm': {
        const v = find(msg.data.device.vehicleId, msg.data.device.terminalId)
        if (v) {
          v.lastSafetyAlarm = msg.data.alarm
          touch([v.vehicleId])
        }
        break
      }
      case 'alarm.raised':
      case 'alarm.closed': {
        const device = msg.data.alarm.device
        const v = find(device.vehicleId, device.terminalId)
        if (v) {
          v.alarming = msg.type === 'alarm.raised' || v.alarming
          touch([v.vehicleId])
        }
        break
      }
      default:
        break
    }
    handlers.get(msg.type)?.forEach((h) => h(msg))
  }

  function find(vehicleId: Id | null, terminalId: string | null): VehicleStatus | undefined {
    const id = vehicleId ?? (terminalId ? byTerminal.get(terminalId) : undefined)
    return id ? vehicles.value.get(String(id)) : undefined
  }

  function applyLocations(items: LocationItem[]): void {
    const changed: Id[] = []
    for (const item of items) {
      const v = find(item.vehicleId, item.terminalId)
      if (!v) continue
      v.lng = item.lng
      v.lat = item.lat
      v.speed = item.speed
      v.direction = item.direction
      v.altitude = item.altitude
      v.gpsTime = item.gpsTime
      v.locatedAt = item.receivedAt
      v.accOn = item.accOn
      v.alarmFlags = item.alarmFlags
      v.statusFlags = item.statusFlags
      if (item.mileage != null) v.mileage = item.mileage
      v.online = true
      v.status = item.speed >= DRIVING_SPEED ? 'DRIVING' : 'PARKED'
      v.activeAt = item.receivedAt
      changed.push(v.vehicleId)
    }
    if (changed.length) touch(changed)
  }

  function applyOnline(vehicleId: Id | null, terminalId: string, online: boolean): void {
    const v = find(vehicleId, terminalId)
    if (!v) return
    v.online = online
    v.onlineChangedAt = new Date().toISOString()
    if (!online) v.status = 'OFFLINE'
    else if (v.status === 'OFFLINE' || v.status === 'NEVER') v.status = 'PARKED'
    touch([v.vehicleId])
  }

  function touch(ids: Id[]): void {
    lastChanged.value = ids
    version.value++
    triggerRef(vehicles)
  }

  async function reload(): Promise<void> {
    loading.value = true
    try {
      const list = await monitorApi.allVehicles()
      const map = new Map<Id, VehicleStatus>()
      byTerminal.clear()
      for (const v of list) {
        map.set(v.vehicleId, v)
        if (v.terminalId) byTerminal.set(v.terminalId, v.vehicleId)
      }
      vehicles.value = map
      lastChanged.value = []
      version.value++
      loaded.value = true
    } finally {
      loading.value = false
    }
  }

  /** 页面用到实时数据时调用（引用计数），全部页面都不用了才断开 */
  async function acquire(): Promise<void> {
    refCount++
    void socket.open()
    if (!loaded.value && !loading.value) await reload()
  }

  function release(): void {
    refCount = Math.max(0, refCount - 1)
  }

  function connect(): void {
    void socket.open()
  }

  function disconnect(): void {
    socket.close()
    vehicles.value = new Map()
    byTerminal.clear()
    loaded.value = false
    refCount = 0
  }

  /** 订阅某类推送，返回取消订阅函数（组件卸载时调用） */
  function on<T extends RealtimeEventType>(type: T, handler: Handler<T>): () => void {
    let set = handlers.get(type)
    if (!set) {
      set = new Set()
      handlers.set(type, set)
    }
    const h = handler as (msg: RealtimeMessage) => void
    set.add(h)
    return () => set.delete(h)
  }

  return {
    status,
    statusText,
    vehicles,
    version,
    lastChanged,
    loaded,
    loading,
    acquire,
    release,
    reload,
    connect,
    disconnect,
    on,
  }
})
