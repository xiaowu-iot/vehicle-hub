/**
 * 轨迹按车速着色：
 * - 停车（≤ 1 km/h）灰色；
 * - 限速以内绿色，越快越深（浅绿 → 深绿）；
 * - 超过限速红色，超得越多越深，超 30% 及以上最深。
 *
 * 按限速的 5% 一档取色：相邻同色的线段能合并成一条折线，几万个点的轨迹画起来也不卡。
 */
export const SPEED_COLORS = {
  stop: '#94a3b8',
  normalLight: '#86efac',
  normalDeep: '#15803d',
  overLight: '#f87171',
  overDeep: '#7f1d1d',
  gap: '#94a3b8',
} as const

/** 图例用的渐变：限速以内由浅到深的绿，超速由浅到深的红 */
export const NORMAL_GRADIENT = `linear-gradient(90deg, ${SPEED_COLORS.normalLight}, ${SPEED_COLORS.normalDeep})`
export const OVER_GRADIENT = `linear-gradient(90deg, ${SPEED_COLORS.overLight}, ${SPEED_COLORS.overDeep})`

const OVER_FULL = 0.3
const STEP = 0.05

function rgb(hex: string): [number, number, number] {
  return [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16)) as [number, number, number]
}

function mix(a: string, b: string, t: number): string {
  const x = rgb(a)
  const y = rgb(b)
  return `#${x
    .map((v, i) =>
      Math.round(v + (y[i]! - v) * t)
        .toString(16)
        .padStart(2, '0'),
    )
    .join('')}`
}

const quantize = (r: number) => Math.floor(r / STEP + 1e-9) * STEP

/** @param limit 超速阈值（km/h），≤ 0 时按 100 */
export function speedColor(speed: number, limit: number): string {
  if (speed <= 1) return SPEED_COLORS.stop
  const l = limit > 0 ? limit : 100
  const r = speed / l
  if (r <= 1) return mix(SPEED_COLORS.normalLight, SPEED_COLORS.normalDeep, quantize(r))
  return mix(SPEED_COLORS.overLight, SPEED_COLORS.overDeep, Math.min(1, quantize(r - 1) / OVER_FULL))
}

export interface GapPoint {
  t: string
  lng: number
  lat: number
  speed: number
}

/**
 * 两个点之间是不是数据缺失（信号丢失、终端关机后补点）：按两点直线距离算出来的速度明显超过车速，
 * 说明中间缺了点、车是「跳」过去的；或者快得不可能（> 160 km/h）。这种段画成灰色虚线，不按速度着色。
 * <p>
 * 不单看时间间隔：轨迹抽稀后直路上相邻两点可能隔好几分钟，但算出来的速度和车速一致，不算缺失。
 */
export function isGap(a: GapPoint, b: GapPoint): boolean {
  const dt = Math.abs(Date.parse(b.t) - Date.parse(a.t)) / 1000
  const dy = (b.lat - a.lat) * 111_320
  const dx = (b.lng - a.lng) * 111_320 * Math.cos((a.lat * Math.PI) / 180)
  const meters = Math.hypot(dx, dy)
  const kmh = dt > 0 ? (meters / dt) * 3.6 : 0
  const reported = Math.max(a.speed, b.speed)
  return kmh > 160 || (meters > 500 && kmh > reported * 1.5 + 20)
}
