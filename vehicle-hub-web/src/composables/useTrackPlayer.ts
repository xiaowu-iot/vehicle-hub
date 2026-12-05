import { computed, onBeforeUnmount, ref, shallowRef } from 'vue'
import type { TrackPoint } from '@/types/track'

/** 播放时两点间隔超过这个秒数直接跳过（夜里停车几个小时没必要真的「播」过去） */
const GAP_SKIP_SECONDS = 120

export interface PlayerFrame {
  /** 当前所在的点下标（左端点） */
  index: number
  /** 插值后的位置 */
  lng: number
  lat: number
  speed: number
  direction: number
  time: number
}

/**
 * 轨迹播放的时间轴：按轨迹时间推进（倍速 = 轨迹秒 / 现实秒），两点之间线性插值，
 * 用 requestAnimationFrame 驱动，暂停、拖动、卸载时停止。
 */
export function useTrackPlayer() {
  const points = shallowRef<TrackPoint[]>([])
  const times = shallowRef<number[]>([])
  const playing = ref(false)
  const speed = ref(60)
  /** 当前轨迹时间（毫秒时间戳） */
  const current = ref(0)
  let raf = 0
  let last = 0

  const start = computed(() => times.value[0] ?? 0)
  const end = computed(() => times.value[times.value.length - 1] ?? 0)
  const progress = computed({
    get: () => (current.value - start.value) / 1000,
    set: (seconds: number) => seek(start.value + seconds * 1000),
  })
  const total = computed(() => (end.value - start.value) / 1000)

  function load(list: TrackPoint[]): void {
    pause()
    points.value = list
    times.value = list.map((p) => Date.parse(p.t))
    current.value = start.value
  }

  /** 二分找时间所在的区间左端 */
  function indexAt(t: number): number {
    const ts = times.value
    let lo = 0
    let hi = ts.length - 1
    while (lo < hi) {
      const mid = (lo + hi + 1) >> 1
      if (ts[mid]! <= t) lo = mid
      else hi = mid - 1
    }
    return lo
  }

  const frame = computed<PlayerFrame | null>(() => {
    const list = points.value
    if (!list.length) return null
    const i = indexAt(current.value)
    const a = list[i]!
    const b = list[i + 1]
    if (!b)
      return {
        index: i,
        lng: a.lng,
        lat: a.lat,
        speed: a.speed,
        direction: a.direction,
        time: times.value[i]!,
      }
    const ta = times.value[i]!
    const tb = times.value[i + 1]!
    const k = tb > ta ? Math.min(1, Math.max(0, (current.value - ta) / (tb - ta))) : 0
    return {
      index: i,
      lng: a.lng + (b.lng - a.lng) * k,
      lat: a.lat + (b.lat - a.lat) * k,
      speed: a.speed + (b.speed - a.speed) * k,
      direction: a.direction,
      time: current.value,
    }
  })

  function tick(now: number): void {
    const dt = now - last
    last = now
    let next = current.value + dt * speed.value
    // 跳过长时间没有点的空档
    const i = indexAt(current.value)
    const nextTime = times.value[i + 1]
    if (nextTime != null && nextTime - times.value[i]! > GAP_SKIP_SECONDS * 1000 && next < nextTime)
      next = nextTime
    if (next >= end.value) {
      current.value = end.value
      pause()
      return
    }
    current.value = next
    raf = requestAnimationFrame(tick)
  }

  function play(): void {
    if (!points.value.length) return
    if (current.value >= end.value) current.value = start.value
    playing.value = true
    last = performance.now()
    raf = requestAnimationFrame(tick)
  }

  function pause(): void {
    playing.value = false
    cancelAnimationFrame(raf)
  }

  function seek(t: number): void {
    current.value = Math.min(end.value, Math.max(start.value, t))
  }

  onBeforeUnmount(pause)
  return {
    points,
    times,
    playing,
    speed,
    current,
    start,
    end,
    progress,
    total,
    frame,
    load,
    play,
    pause,
    seek,
    indexAt,
  }
}
