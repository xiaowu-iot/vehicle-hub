/**
 * 车标库：俯视角的车辆图形，车身颜色表示状态（行驶 / 停车 / 报警 / 离线），整车随方向角旋转（车头朝行驶方向）。
 *
 * 图形画在 40×40 的格子里，中心 (20,20)，车头朝上（正北）。用 SVG 字符串生成，同一份图形用于
 * 地图 Canvas 图层（光栅化后缓存）、轨迹回放的 Marker 和车辆表单里的图标选择。
 * 新增车型：在 SHAPES 里加一个绘制函数，再在 VEHICLE_ICONS 里登记名称和分组。
 */

import { t } from '@/locales'

export type VehicleIconCode =
  | 'CAR'
  | 'SUV'
  | 'TAXI'
  | 'POLICE'
  | 'PICKUP'
  | 'VAN'
  | 'BUS'
  | 'SCHOOL_BUS'
  | 'COACH'
  | 'TRUCK'
  | 'BOX_TRUCK'
  | 'TRACTOR'
  | 'COLD_CHAIN'
  | 'TANKER'
  | 'DUMP'
  | 'MIXER'
  | 'AMBULANCE'
  | 'FIRE'
  | 'SANITATION'
  | 'SWEEPER'
  | 'TRICYCLE'
  | 'MOTORCYCLE'
  | 'TRAIN'

export interface VehicleIconInfo {
  code: VehicleIconCode
  label: string
  group: string
}

/** 没选图标的车用这个 */
export const DEFAULT_VEHICLE_ICON: VehicleIconCode = 'CAR'

/** 名称和分组用 getter 现取，切换语言后不用重建 */
function icon(code: VehicleIconCode, group: string): VehicleIconInfo {
  return {
    code,
    get label() {
      return t(`map.icon.${code}`)
    },
    get group() {
      return t(`map.iconGroup.${group}`)
    },
  }
}

export const VEHICLE_ICONS: VehicleIconInfo[] = [
  icon('CAR', 'small'),
  icon('SUV', 'small'),
  icon('TAXI', 'small'),
  icon('POLICE', 'small'),
  icon('PICKUP', 'small'),
  icon('VAN', 'small'),
  icon('BUS', 'bus'),
  icon('SCHOOL_BUS', 'bus'),
  icon('COACH', 'bus'),
  icon('TRUCK', 'truck'),
  icon('BOX_TRUCK', 'truck'),
  icon('TRACTOR', 'truck'),
  icon('COLD_CHAIN', 'truck'),
  icon('TANKER', 'truck'),
  icon('DUMP', 'work'),
  icon('MIXER', 'work'),
  icon('AMBULANCE', 'special'),
  icon('FIRE', 'special'),
  icon('SANITATION', 'special'),
  icon('SWEEPER', 'special'),
  icon('TRICYCLE', 'other'),
  icon('MOTORCYCLE', 'other'),
  icon('TRAIN', 'other'),
]

const GLASS = '#1f3550'
const TYRE = '#1f2937'

/** 颜色变亮（k>0）或变暗（k<0），输入 #rrggbb */
function shade(hex: string, k: number): string {
  const n = parseInt(hex.replace('#', '').slice(0, 6), 16)
  const f = (x: number) => Math.max(0, Math.min(255, Math.round(k > 0 ? x + (255 - x) * k : x * (1 + k))))
  return `rgb(${f(n >> 16)},${f((n >> 8) & 255)},${f(n & 255)})`
}

type Shape = (c: string, light: string, dark: string) => string

const mirrors = (y: number, dark: string) =>
  `<rect x="11.8" y="${y}" width="1.8" height="1.8" rx=".5" fill="${dark}"/>` +
  `<rect x="26.4" y="${y}" width="1.8" height="1.8" rx=".5" fill="${dark}"/>`

/** 轿车车身：前后挡风、车顶 */
const sedan: Shape = (c, l, d) =>
  `<path d="M20 5c4.4 0 6.6 1.5 6.8 5.2l.3 18.6c0 3.8-2.3 5.2-7.1 5.2s-7.1-1.4-7.1-5.2l.3-18.6C13.4 6.5 15.6 5 20 5z" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
  mirrors(12.4, d) +
  `<path d="M15.3 12.6c2.8-1.5 6.6-1.5 9.4 0l-.9 3.8h-7.6z" fill="${GLASS}"/>` +
  `<rect x="16.1" y="17.4" width="7.8" height="9" rx="1.6" fill="${l}"/>` +
  `<path d="M16 31c2.4 1 5.6 1 8 0l-.6-2.6h-6.8z" fill="${GLASS}"/>`

/** 厢式车身（面包车、救护车） */
const van: Shape = (c, l, d) =>
  `<rect x="12.5" y="4.5" width="15" height="31" rx="3.5" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
  mirrors(8.6, d) +
  `<path d="M14.3 8.2h11.4l-1.2 3.6h-9z" fill="${GLASS}"/>` +
  `<rect x="14.5" y="13.4" width="11" height="19.6" rx="1.2" fill="${l}"/>`

/** 卡车驾驶室，box 是后面的车厢 */
const cab = (c: string, d: string, box: string) =>
  `<rect x="13.5" y="3.5" width="13" height="9.5" rx="3.2" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
  `<path d="M15 6.2h10l-1 2.8h-8z" fill="${GLASS}"/>` +
  `<rect x="11.9" y="6.8" width="1.6" height="2" rx=".5" fill="${d}"/>` +
  `<rect x="26.5" y="6.8" width="1.6" height="2" rx=".5" fill="${d}"/>` +
  box

/** 长车身（公交、校车、大巴），roof 是车顶细节 */
const longBody = (c: string, d: string, rx: number, windshield: string, roof: string) =>
  `<rect x="13" y="3" width="14" height="34" rx="${rx}" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
  `<rect x="11.4" y="5.6" width="1.8" height="2.2" rx=".5" fill="${d}"/>` +
  `<rect x="26.8" y="5.6" width="1.8" height="2.2" rx=".5" fill="${d}"/>` +
  `<path d="${windshield}" fill="${GLASS}"/>` +
  roof +
  `<path d="M15 34.6h10l-.5-1.6h-9z" fill="${GLASS}"/>`

const lightBar = (x: number, y: number, w: number) =>
  `<rect x="${x}" y="${y}" width="${w / 2}" height="2.2" rx=".5" fill="#ef4444"/>` +
  `<rect x="${x + w / 2}" y="${y}" width="${w / 2}" height="2.2" rx=".5" fill="#3b82f6"/>`

const SHAPES: Record<VehicleIconCode, Shape> = {
  CAR: sedan,
  SUV: (c, l, d) =>
    `<rect x="13" y="5" width="14" height="30" rx="4" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
    mirrors(11, d) +
    `<path d="M14.8 11.2h10.4l-1 3.8h-8.4z" fill="${GLASS}"/>` +
    `<rect x="15.6" y="16" width="8.8" height="13" rx="1.2" fill="${l}"/>` +
    `<path d="M15.4 16.4v12.2M24.6 16.4v12.2" stroke="${d}" stroke-width=".9"/>` +
    `<path d="M15.5 32h9l-.6-2.2h-7.8z" fill="${GLASS}"/>`,
  TAXI: (c, l, d) =>
    sedan(c, l, d) +
    `<rect x="16.4" y="19.6" width="7.2" height="3.6" rx="1" fill="#facc15" stroke="${d}" stroke-width=".6"/>`,
  POLICE: (c, l, d) => sedan(c, l, d) + lightBar(15.2, 19.2, 9.6),
  PICKUP: (c, l, d) =>
    `<path d="M20 5c4 0 6.4 1.4 6.6 4.8l.2 11.4H13.2l.2-11.4C13.6 6.4 16 5 20 5z" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
    mirrors(11.4, d) +
    `<path d="M15.2 11.6c2.8-1.4 6.8-1.4 9.6 0l-.9 3.4h-7.8z" fill="${GLASS}"/>` +
    `<rect x="16.2" y="16" width="7.6" height="4.2" rx="1" fill="${l}"/>` +
    `<rect x="13.2" y="21.6" width="13.6" height="13.4" rx="1.5" fill="${l}" stroke="${d}" stroke-width=".8"/>` +
    `<rect x="14.9" y="23.2" width="10.2" height="10.2" rx=".8" fill="${shade(c, -0.12)}"/>`,
  VAN: van,
  BUS: (c, l, d) =>
    longBody(
      c,
      d,
      3.5,
      'M14.5 5.5h11l-.8 3h-9.4z',
      `<rect x="15.5" y="12" width="9" height="5" rx="1" fill="${l}"/>` +
        `<rect x="15.5" y="22" width="9" height="5" rx="1" fill="${l}"/>`,
    ),
  SCHOOL_BUS: (c, _l, d) =>
    longBody(
      c,
      d,
      3.5,
      'M14.5 5.5h11l-.8 3h-9.4z',
      `<rect x="15" y="10" width="10" height="22" rx="1.5" fill="#facc15" stroke="${d}" stroke-width=".5"/>` +
        `<rect x="17.5" y="13.5" width="5" height="3" rx=".6" fill="${shade(c, -0.25)}"/>` +
        `<rect x="17.5" y="24.5" width="5" height="3" rx=".6" fill="${shade(c, -0.25)}"/>` +
        `<path d="M15.6 20.5h8.8" stroke="${d}" stroke-width=".8"/>`,
    ),
  COACH: (c, l, d) =>
    longBody(
      c,
      d,
      5,
      'M14.6 5.8c3.6-1.4 7.2-1.4 10.8 0l-.9 3.6h-9z',
      `<rect x="15.6" y="12" width="8.8" height="20" rx="1.4" fill="${l}"/>` +
        `<rect x="17.5" y="14" width="5" height="3" rx=".8" fill="${shade(c, -0.2)}"/>` +
        `<rect x="17.5" y="25" width="5" height="3" rx=".8" fill="${shade(c, -0.2)}"/>`,
    ),
  TRUCK: (c, l, d) =>
    cab(
      c,
      d,
      `<rect x="12.5" y="14" width="15" height="23" rx="1" fill="${l}" stroke="${d}" stroke-width=".8"/>` +
        `<path d="M12.5 18.6h15M12.5 23.2h15M12.5 27.8h15M12.5 32.4h15" stroke="${d}" stroke-width=".7" opacity=".55"/>`,
    ),
  BOX_TRUCK: (c, l, d) =>
    cab(
      c,
      d,
      `<rect x="13" y="14" width="14" height="22" rx="1.5" fill="${l}" stroke="${d}" stroke-width=".8"/>` +
        `<path d="M16 16v18M20 16v18M24 16v18" stroke="${c}" stroke-width=".7" opacity=".6"/>`,
    ),
  TRACTOR: (c, l, d) =>
    cab(
      c,
      d,
      `<rect x="18" y="12.6" width="4" height="3.4" rx=".6" fill="${d}"/>` +
        `<rect x="12.5" y="15.6" width="15" height="22.6" rx=".8" fill="${l}" stroke="${d}" stroke-width=".8"/>` +
        `<path d="M12.5 21h15M12.5 27h15M12.5 33h15" stroke="${d}" stroke-width=".6" opacity=".45"/>`,
    ),
  COLD_CHAIN: (c, _l, d) =>
    cab(
      c,
      d,
      `<rect x="13" y="14" width="14" height="22" rx="1.5" fill="#f4f8fc" stroke="${d}" stroke-width=".8"/>` +
        `<rect x="15" y="15" width="10" height="3" rx=".8" fill="${c}"/>` +
        `<path d="M20 21v10M15.8 23.5l8.4 5M15.8 28.5l8.4-5" stroke="${c}" stroke-width="1.3" stroke-linecap="round"/>`,
    ),
  TANKER: (c, l, d) =>
    cab(
      c,
      d,
      `<rect x="13" y="14" width="14" height="22" rx="7" fill="${l}" stroke="${d}" stroke-width=".8"/>` +
        `<path d="M20 20l4.5 5-4.5 5-4.5-5z" fill="#f97316" stroke="#fff" stroke-width=".8"/>`,
    ),
  DUMP: (c, l, d) =>
    cab(
      c,
      d,
      `<path d="M12.5 14h15l-1 22h-13z" fill="${l}" stroke="${d}" stroke-width=".8"/>` +
        `<path d="M14.5 18h11M14.5 22h11M14.5 26h11M14.7 30h10.6" stroke="${d}" stroke-width=".8" opacity=".55"/>`,
    ),
  MIXER: (c, l, d) =>
    cab(
      c,
      d,
      `<rect x="13" y="14" width="14" height="21" rx="7" fill="${l}" stroke="${d}" stroke-width=".8"/>` +
        `<path d="M14 18.5l12 3.5M13.6 24.5l12.8 3.6M14.4 30.4l11.2 3" stroke="${d}" stroke-width="1" opacity=".7"/>` +
        `<rect x="17" y="34.4" width="6" height="2.8" rx=".8" fill="${d}"/>`,
    ),
  AMBULANCE: (c, l, d) =>
    van(c, l, d) +
    lightBar(15.5, 13.8, 9) +
    `<rect x="15.5" y="18.4" width="9" height="9" rx="1.2" fill="#fff"/>` +
    `<path d="M18.9 19.6h2.2v2.6h2.6v2.2h-2.6V27h-2.2v-2.6h-2.6v-2.2h2.6z" fill="#ef4444"/>`,
  FIRE: (c, _l, d) =>
    cab(
      c,
      d,
      lightBar(15.5, 10.2, 9) +
        `<rect x="12.5" y="14" width="15" height="23" rx="1.5" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
        `<path d="M16 15v21M24 15v21" stroke="#e5e7eb" stroke-width="1.4"/>` +
        `<path d="M16 18h8M16 21.5h8M16 25h8M16 28.5h8M16 32h8" stroke="#e5e7eb" stroke-width="1"/>`,
    ),
  SANITATION: (c, l, d) =>
    cab(
      c,
      d,
      `<rect x="13" y="14" width="14" height="17" rx="2" fill="${l}" stroke="${d}" stroke-width=".8"/>` +
        `<rect x="12.5" y="30.5" width="15" height="6" rx="1.5" fill="${d}"/>` +
        `<path d="M14.5 33.5l2-2M18 35l3.5-3.5M23 35l2.5-2.5" stroke="#facc15" stroke-width="1.1" stroke-linecap="round"/>` +
        `<path d="M16 17.5h8M16 21h8M16 24.5h8" stroke="${c}" stroke-width=".9" opacity=".7"/>`,
    ),
  SWEEPER: (c, l, d) =>
    `<circle cx="14" cy="8" r="3.8" fill="#94a3b8" stroke="${d}" stroke-width=".7"/>` +
    `<circle cx="26" cy="8" r="3.8" fill="#94a3b8" stroke="${d}" stroke-width=".7"/>` +
    `<path d="M14 5.2v5.6M11.2 8h5.6M26 5.2v5.6M23.2 8h5.6" stroke="${d}" stroke-width=".6" opacity=".6"/>` +
    `<rect x="13.5" y="9" width="13" height="25" rx="4" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
    `<path d="M15 12h10l-.8 3h-8.4z" fill="${GLASS}"/>` +
    `<rect x="15.2" y="16.4" width="9.6" height="8.4" rx="1.4" fill="${l}"/>` +
    `<rect x="14.8" y="26.4" width="10.4" height="6" rx="1.5" fill="${d}" opacity=".7"/>`,
  TRICYCLE: (c, l, d) =>
    `<rect x="18.8" y="3" width="2.4" height="5.4" rx="1" fill="${TYRE}"/>` +
    `<path d="M15.4 9.6h9.2" stroke="${d}" stroke-width="1.6" stroke-linecap="round"/>` +
    `<rect x="17.2" y="8.6" width="5.6" height="8.6" rx="2.4" fill="${c}" stroke="${d}" stroke-width=".7"/>` +
    `<rect x="11" y="27" width="2.2" height="6.4" rx="1" fill="${TYRE}"/>` +
    `<rect x="26.8" y="27" width="2.2" height="6.4" rx="1" fill="${TYRE}"/>` +
    `<rect x="13" y="17.6" width="14" height="17" rx="1.2" fill="${l}" stroke="${d}" stroke-width=".8"/>` +
    `<path d="M15.5 20v12M20 20v12M24.5 20v12" stroke="${c}" stroke-width=".7" opacity=".6"/>`,
  MOTORCYCLE: (c, l, d) =>
    `<rect x="18.9" y="3.2" width="2.2" height="7.4" rx="1" fill="${TYRE}"/>` +
    `<rect x="18.9" y="29" width="2.2" height="7.8" rx="1" fill="${TYRE}"/>` +
    `<path d="M13.6 11.2h12.8" stroke="${d}" stroke-width="1.8" stroke-linecap="round"/>` +
    `<rect x="16.8" y="9.6" width="6.4" height="21" rx="3.2" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
    `<circle cx="20" cy="18.6" r="3.6" fill="${l}" stroke="${d}" stroke-width=".8"/>`,
  TRAIN: (c, l, d) =>
    `<path d="M20 2c3.8 0 6 2.6 6 6.4v28.1c0 .9-.7 1.5-1.5 1.5h-9c-.8 0-1.5-.6-1.5-1.5V8.4C14 4.6 16.2 2 20 2z" fill="${c}" stroke="${d}" stroke-width=".8"/>` +
    `<path d="M16.2 6.6c2.4-1.3 5.2-1.3 7.6 0l-.6 2.8h-6.4z" fill="${GLASS}"/>` +
    `<path d="M17 13.5l6 4M23 13.5l-6 4" stroke="${d}" stroke-width="1"/>` +
    `<rect x="16.6" y="21" width="6.8" height="3.4" rx=".8" fill="${l}"/>` +
    `<rect x="16.6" y="27.4" width="6.8" height="3.4" rx=".8" fill="${l}"/>` +
    `<path d="M16 34.6h8" stroke="${d}" stroke-width=".8"/>`,
}

/** 不认识的编码（比如以后删掉的车型）按默认图标画 */
export function iconCode(code: string | null | undefined): VehicleIconCode {
  return code && code in SHAPES ? (code as VehicleIconCode) : DEFAULT_VEHICLE_ICON
}

export function iconLabel(code: string | null | undefined): string {
  const c = iconCode(code)
  return VEHICLE_ICONS.find((i) => i.code === c)?.label ?? c
}

/**
 * 车标 SVG。
 *
 * @param color 车身颜色（状态色），#rrggbb
 * @param size  输出像素
 * @param direction 方向角，正北 0 顺时针；不传不旋转
 */
export function vehicleSvg(
  code: string | null | undefined,
  color: string,
  size = 34,
  direction?: number,
): string {
  const body = SHAPES[iconCode(code)](color, shade(color, 0.3), shade(color, -0.35))
  const rotate = direction ? ` transform="rotate(${Math.round(direction)} 20 20)"` : ''
  return (
    `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 40 40">` +
    `<g${rotate}>${body}</g></svg>`
  )
}

/**
 * 给 Canvas 用的车标图片缓存，按「车型 + 颜色 + 像素」缓存。图片异步解码，第一次取时返回 null，
 * 解码完成后调用 onReady（图层借此重画一次）。
 */
export class VehicleIconCache {
  private readonly images = new Map<string, HTMLImageElement>()

  constructor(private readonly onReady: () => void) {}

  get(code: string | null | undefined, color: string, px: number): HTMLImageElement | null {
    const key = `${iconCode(code)}|${color}|${px}`
    let img = this.images.get(key)
    if (!img) {
      img = new Image(px, px)
      img.onload = () => this.onReady()
      img.src = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(vehicleSvg(code, color, px))}`
      this.images.set(key, img)
    }
    return img.complete && img.naturalWidth > 0 ? img : null
  }
}
