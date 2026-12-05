import L from 'leaflet'
import type { FenceForm, FenceShape, FenceView } from '@/types/alarm'
import type { GeoPoint } from '@/types/common'
import { t } from '@/locales'
import type { MapContext } from './context'

const STYLE: L.PathOptions = { color: '#1f6feb', weight: 2, fillOpacity: 0.12 }
const DISABLED: L.PathOptions = { color: '#9ca3af', weight: 2, fillOpacity: 0.06, dashArray: '4 4' }

/** 把围栏（WGS84）画成 Leaflet 图层 */
export function fenceToLayer(
  ctx: MapContext,
  fence: Pick<FenceView, 'shape' | 'points' | 'radius' | 'width' | 'enabled'>,
): L.Layer {
  const style = fence.enabled ? STYLE : DISABLED
  const lls = fence.points.map((p) => ctx.toLatLng(p))
  switch (fence.shape) {
    case 'CIRCLE':
      return L.circle(lls[0]!, { ...style, radius: fence.radius })
    case 'RECTANGLE':
      return L.rectangle(L.latLngBounds(lls[0]!, lls[1]!), style)
    case 'POLYGON':
      return L.polygon(lls, style)
    case 'ROUTE':
      return L.polyline(lls, { ...style, weight: 5, fill: false })
  }
}

/** Geoman 画图模式名 */
export const DRAW_MODE: Record<FenceShape, 'Circle' | 'Rectangle' | 'Polygon' | 'Line'> = {
  CIRCLE: 'Circle',
  RECTANGLE: 'Rectangle',
  POLYGON: 'Polygon',
  ROUTE: 'Line',
}

/**
 * 从画好（或编辑过）的图层取几何，坐标还原成 WGS84 交给后端。
 * 矩形按后端约定存左上、右下两个角点。
 */
export function layerToGeometry(
  ctx: MapContext,
  shape: FenceShape,
  layer: L.Layer,
): Pick<FenceForm, 'points' | 'radius'> {
  const toGeo = (ll: L.LatLng): GeoPoint => ctx.fromLatLng(ll)
  if (shape === 'CIRCLE' && layer instanceof L.Circle) {
    return { points: [toGeo(layer.getLatLng())], radius: Math.round(layer.getRadius()) }
  }
  if (shape === 'RECTANGLE' && layer instanceof L.Rectangle) {
    const b = layer.getBounds()
    return { points: [toGeo(b.getNorthWest()), toGeo(b.getSouthEast())], radius: 0 }
  }
  if (layer instanceof L.Polygon) {
    const ring = (layer.getLatLngs() as L.LatLng[][])[0] ?? []
    return { points: ring.map(toGeo), radius: 0 }
  }
  if (layer instanceof L.Polyline) {
    return { points: (layer.getLatLngs() as L.LatLng[]).map(toGeo), radius: 0 }
  }
  return { points: [], radius: 0 }
}

/** 形状名称：用 getter 现取，切换语言后跟着变 */
export const SHAPE_NAMES: Record<FenceShape, string> = {
  get CIRCLE() {
    return t('map.shape.CIRCLE')
  },
  get RECTANGLE() {
    return t('map.shape.RECTANGLE')
  },
  get POLYGON() {
    return t('map.shape.POLYGON')
  },
  get ROUTE() {
    return t('map.shape.ROUTE')
  },
}
