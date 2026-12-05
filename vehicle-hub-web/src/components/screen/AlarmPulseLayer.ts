import L from 'leaflet'

export interface PulsePoint {
  id: string
  lat: number
  lng: number
  /** 报警级别 1~4，决定颜色 */
  level: number
}

/** 最多画这么多个，报警车辆再多也不至于拖慢地图 */
const MAX_PULSES = 300

/**
 * 报警车辆的脉冲光圈：每辆报警中的车一个 DOM 标记（CSS 动画，不占 JS），叠在车辆 Canvas 图层下面。
 * 只增删变化的标记，位置变了就移动，不整体重建。样式见大屏页的 .screen-pulse。
 */
export class AlarmPulseLayer {
  private readonly group = L.layerGroup()
  private readonly markers = new Map<string, { marker: L.Marker; level: number }>()

  addTo(map: L.Map): this {
    this.group.addTo(map)
    return this
  }

  setPoints(points: PulsePoint[]): void {
    const keep = new Set<string>()
    for (const p of points.slice(0, MAX_PULSES)) {
      keep.add(p.id)
      const level = Math.min(4, Math.max(1, p.level))
      const hit = this.markers.get(p.id)
      if (hit && hit.level === level) {
        hit.marker.setLatLng([p.lat, p.lng])
        continue
      }
      hit?.marker.remove()
      const marker = L.marker([p.lat, p.lng], {
        icon: L.divIcon({
          className: `screen-pulse screen-pulse--l${level}`,
          html: '<i></i><i></i>',
          iconSize: [56, 56],
        }),
        interactive: false,
        keyboard: false,
        zIndexOffset: -1000,
      })
      marker.addTo(this.group)
      this.markers.set(p.id, { marker, level })
    }
    for (const [id, m] of this.markers) {
      if (!keep.has(id)) {
        m.marker.remove()
        this.markers.delete(id)
      }
    }
  }
}
