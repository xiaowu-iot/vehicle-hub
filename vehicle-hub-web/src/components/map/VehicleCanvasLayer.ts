import L from 'leaflet'
import Supercluster, {
  type AnyProps,
  type ClusterProperties,
  type PointFeature as ScPointFeature,
} from 'supercluster'
import { VehicleIconCache } from './vehicleIcons'

/** 一辆车在地图上的样子。坐标已换算成底图坐标系 */
export interface VehiclePoint {
  id: string
  lat: number
  lng: number
  /** 方向角，正北 0，顺时针 */
  direction: number
  /** 车身颜色（状态色），#rrggbb */
  color: string
  label: string
  /** 车标编码，见 vehicleIcons.ts；空用默认图标 */
  icon?: string | null
  /** 车标还没解码好时的占位：true 画方向箭头，false 画圆点（离线车） */
  arrow: boolean
}

export interface VehicleCanvasLayerOptions extends L.LayerOptions {
  /** 这个级别（含）以上不再聚合，逐车绘制 */
  clusterUntilZoom?: number
  /** 车牌标签在这个级别以上、且可见车辆不多时才画 */
  labelFromZoom?: number
  onSelect?: (id: string) => void
}

type PointFeature = ScPointFeature<{ i: number }>

const ARROW = new Path2D('M0,-11 L7,8 L0,4 L-7,8 Z')
const MAX_LABELS = 400
/** 车标边长（CSS 像素） */
const ICON_SIZE = 30

/**
 * 车辆图层：Canvas 绘制 + Supercluster 聚合。
 *
 * 几千辆车每秒都在动，用 Marker（每车一个 DOM 节点）重排重绘代价太大；这里一块 Canvas 只画视口内的点，
 * 位置更新时整体重建一次聚合索引（5000 点约 10ms），平移过程中画布随地图面板移动，结束后再重画。
 */
export class VehicleCanvasLayer extends L.Layer {
  declare options: VehicleCanvasLayerOptions
  private canvas!: HTMLCanvasElement
  private points: VehiclePoint[] = []
  private index = new Supercluster<{ i: number }, AnyProps>({ radius: 60, maxZoom: 16 })
  private selected: string | null = null
  /** 最近一次绘制的屏幕位置，点击命中用 */
  private hits: {
    x: number
    y: number
    r: number
    id?: string
    clusterId?: number
    lat: number
    lng: number
  }[] = []
  private frame = 0
  private readonly icons = new VehicleIconCache(() => this.schedule())

  constructor(options: VehicleCanvasLayerOptions = {}) {
    super(options)
    L.setOptions(this, { clusterUntilZoom: 13, labelFromZoom: 14, ...options })
  }

  override onAdd(map: L.Map): this {
    this.canvas = L.DomUtil.create('canvas', 'vh-vehicle-layer leaflet-zoom-hide') as HTMLCanvasElement
    this.canvas.style.position = 'absolute'
    this.canvas.style.pointerEvents = 'none'
    map.getPanes().overlayPane.appendChild(this.canvas)
    map.on('moveend zoomend resize viewreset', this.schedule, this)
    map.on('click', this.onClick, this)
    map.on('mousemove', this.onMouseMove, this)
    this.schedule()
    return this
  }

  override onRemove(map: L.Map): this {
    map.off('moveend zoomend resize viewreset', this.schedule, this)
    map.off('click', this.onClick, this)
    map.off('mousemove', this.onMouseMove, this)
    cancelAnimationFrame(this.frame)
    this.canvas.remove()
    return this
  }

  setPoints(points: VehiclePoint[]): void {
    this.points = points
    const features: PointFeature[] = points.map((p, i) => ({
      type: 'Feature',
      properties: { i },
      geometry: { type: 'Point', coordinates: [p.lng, p.lat] },
    }))
    this.index.load(features)
    this.schedule()
  }

  setSelected(id: string | null): void {
    this.selected = id
    this.schedule()
  }

  private schedule(): void {
    if (!this._map) return
    cancelAnimationFrame(this.frame)
    this.frame = requestAnimationFrame(() => this.draw())
  }

  private draw(): void {
    const map = this._map
    if (!map) return
    const size = map.getSize()
    const ratio = window.devicePixelRatio || 1
    const topLeft = map.containerPointToLayerPoint([0, 0])
    L.DomUtil.setPosition(this.canvas, topLeft)
    this.canvas.width = size.x * ratio
    this.canvas.height = size.y * ratio
    this.canvas.style.width = `${size.x}px`
    this.canvas.style.height = `${size.y}px`
    const g = this.canvas.getContext('2d')!
    g.setTransform(ratio, 0, 0, ratio, 0, 0)
    g.clearRect(0, 0, size.x, size.y)
    this.hits = []

    const zoom = Math.round(map.getZoom())
    const b = map.getBounds().pad(0.1)
    const bbox: [number, number, number, number] = [b.getWest(), b.getSouth(), b.getEast(), b.getNorth()]
    const clusterZoom = zoom >= (this.options.clusterUntilZoom ?? 13) ? 99 : zoom
    const items = this.index.getClusters(bbox, Math.min(clusterZoom, 17))
    const singles: VehiclePoint[] = []

    for (const item of items) {
      const [lng, lat] = item.geometry.coordinates as [number, number]
      const pt = map.latLngToContainerPoint([lat, lng])
      const props = item.properties as Partial<ClusterProperties> & { i?: number }
      if (props.cluster) {
        this.drawCluster(g, pt.x, pt.y, props.point_count ?? 0)
        this.hits.push({ x: pt.x, y: pt.y, r: 18, clusterId: props.cluster_id, lat, lng })
      } else if (props.i != null) {
        const p = this.points[props.i]
        if (p) singles.push(p)
      }
    }

    const showLabels = zoom >= (this.options.labelFromZoom ?? 14) && singles.length <= MAX_LABELS
    // 选中的车最后画，压在最上面
    singles.sort((a, b) => Number(a.id === this.selected) - Number(b.id === this.selected))
    for (const p of singles) {
      const pt = map.latLngToContainerPoint([p.lat, p.lng])
      this.drawVehicle(g, pt.x, pt.y, p, showLabels)
      this.hits.push({ x: pt.x, y: pt.y, r: 14, id: p.id, lat: p.lat, lng: p.lng })
    }
  }

  private drawCluster(g: CanvasRenderingContext2D, x: number, y: number, count: number): void {
    const r = count < 10 ? 14 : count < 100 ? 17 : count < 1000 ? 20 : 24
    g.beginPath()
    g.arc(x, y, r + 4, 0, Math.PI * 2)
    g.fillStyle = 'rgba(31, 111, 235, 0.22)'
    g.fill()
    g.beginPath()
    g.arc(x, y, r, 0, Math.PI * 2)
    g.fillStyle = '#1f6feb'
    g.fill()
    g.fillStyle = '#fff'
    g.font = '600 12px system-ui, sans-serif'
    g.textAlign = 'center'
    g.textBaseline = 'middle'
    g.fillText(count >= 10000 ? `${Math.round(count / 1000)}k` : String(count), x, y)
  }

  private drawVehicle(
    g: CanvasRenderingContext2D,
    x: number,
    y: number,
    p: VehiclePoint,
    label: boolean,
  ): void {
    const selected = p.id === this.selected
    if (selected) {
      g.beginPath()
      g.arc(x, y, ICON_SIZE / 2 + 3, 0, Math.PI * 2)
      g.fillStyle = 'rgba(31, 111, 235, 0.25)'
      g.fill()
    }
    g.save()
    g.translate(x, y)
    g.lineWidth = 1.5
    g.strokeStyle = '#fff'
    g.fillStyle = p.color
    const image = this.icons.get(p.icon, p.color, Math.round(ICON_SIZE * (window.devicePixelRatio || 1)))
    if (image) {
      // 车标画成车头朝北，按方向角整体旋转；淡阴影让浅色底图上也看得清
      g.rotate(((p.direction || 0) * Math.PI) / 180)
      g.shadowColor = 'rgba(0, 0, 0, 0.35)'
      g.shadowBlur = 3
      g.drawImage(image, -ICON_SIZE / 2, -ICON_SIZE / 2, ICON_SIZE, ICON_SIZE)
    } else if (p.arrow) {
      g.rotate(((p.direction || 0) * Math.PI) / 180)
      g.fill(ARROW)
      g.stroke(ARROW)
    } else {
      g.beginPath()
      g.arc(0, 0, 6, 0, Math.PI * 2)
      g.fill()
      g.stroke()
    }
    g.restore()
    if (label || selected) {
      g.font = '600 11px system-ui, sans-serif'
      const w = g.measureText(p.label).width + 8
      g.fillStyle = selected ? '#1f6feb' : 'rgba(17, 24, 39, 0.78)'
      g.beginPath()
      g.roundRect(x - w / 2, y + ICON_SIZE / 2, w, 17, 3)
      g.fill()
      g.fillStyle = '#fff'
      g.textAlign = 'center'
      g.textBaseline = 'middle'
      g.fillText(p.label, x, y + ICON_SIZE / 2 + 9)
    }
  }

  private hitTest(point: L.Point) {
    // 后画的在上面，倒序找
    for (let i = this.hits.length - 1; i >= 0; i--) {
      const h = this.hits[i]!
      if ((h.x - point.x) ** 2 + (h.y - point.y) ** 2 <= h.r * h.r) return h
    }
    return undefined
  }

  private onClick(e: L.LeafletMouseEvent): void {
    const hit = this.hitTest(e.containerPoint)
    if (!hit) return
    if (hit.clusterId != null) {
      const zoom = Math.min(this.index.getClusterExpansionZoom(hit.clusterId), 18)
      this._map.setView([hit.lat, hit.lng], zoom)
    } else if (hit.id) {
      this.options.onSelect?.(hit.id)
    }
  }

  private onMouseMove(e: L.LeafletMouseEvent): void {
    this._map.getContainer().style.cursor = this.hitTest(e.containerPoint) ? 'pointer' : ''
  }
}
