<script setup lang="ts">
import { computed, markRaw, onBeforeUnmount, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { Picture, Timer, Van, WarningFilled } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { alarmApi } from '@/api/alarm'
import { reportApi } from '@/api/report'
import { screenApi } from '@/api/screen'
import { trackApi } from '@/api/track'
import { useRealtimeStore } from '@/stores/realtime'
import { useSettingsStore } from '@/stores/settings'
import { useOrgStore } from '@/stores/org'
import { useAppStore } from '@/stores/app'
import { useInterval } from '@/composables/useInterval'
import { usePermission } from '@/composables/usePermission'
import { useSpeech } from '@/composables/useSpeech'
import { STATUS_COLORS, statusKey } from '@/composables/useVehicleColors'
import type { Id } from '@/types/common'
import type { VehicleStatus } from '@/types/monitor'
import type { AlarmInfo } from '@/types/realtime'
import type { TrendPoint } from '@/types/report'
import type { AlarmAdvice, ScreenBriefing, ScreenStats, VideoMode } from '@/types/screen'
import L from 'leaflet'
import BaseMap from '@/components/map/BaseMap.vue'
import type { MapContext } from '@/components/map/context'
import { VehicleCanvasLayer, type VehiclePoint } from '@/components/map/VehicleCanvasLayer'
import EChart from '@/components/chart/EChart.vue'
import type { ChartOption } from '@/components/chart/echarts'
import AiDrawer from '@/components/ai/AiDrawer.vue'
import ScreenPanel from '@/components/screen/ScreenPanel.vue'
import CountUp from '@/components/screen/CountUp.vue'
import DigitRoll from '@/components/screen/DigitRoll.vue'
import OrbitGauge from '@/components/screen/OrbitGauge.vue'
import LevelRings from '@/components/screen/LevelRings.vue'
import BriefingBar from '@/components/screen/BriefingBar.vue'
import AlarmAdviceDialog from '@/components/screen/AlarmAdviceDialog.vue'
import ScreenVideoWindow from '@/components/screen/ScreenVideoWindow.vue'
import ScreenCommandPanel from '@/components/screen/ScreenCommandPanel.vue'
import { AlarmPulseLayer } from '@/components/screen/AlarmPulseLayer'
import { fromRecord, type ScreenAlarm } from '@/components/screen/screenAlarm'
import { AUTO_MAX_LEVEL, useAiDuty } from '@/components/screen/useAiDuty'
import { levelOf } from '@/utils/alarm'
import { formatNumber } from '@/utils/format'
import { isGap, NORMAL_GRADIENT, OVER_GRADIENT, SPEED_COLORS, speedColor } from '@/utils/speedColor'

/**
 * 车辆监控大屏：按 1920×1080 设计，等比缩放铺满窗口，深色。
 * 中间是真实底图（车辆实时位置、报警车辆脉冲光圈、新报警提示），两侧是车辆状态、今日运营、组织分布、
 * 里程排行、实时报警、报警分析和趋势；底部是 AI 播报字幕。AI 值守给新报警出处置建议，可按级别自动处置。
 */
const LEVEL_COLORS: Record<number, string> = { 1: '#60a5fa', 2: '#fbbf24', 3: '#f97316', 4: '#ef4444' }
const AXIS = '#7f9fc4'
const SPLIT = 'rgba(120, 170, 230, 0.08)'
const BRIEFING_INTERVALS = [5, 10, 30, 60]
/** 状态条的格数（每格 5%） */
const SEGMENTS = 20
const OPS_ICONS = {
  drive: markRaw(Timer),
  active: markRaw(Van),
  safety: markRaw(WarningFilled),
  media: markRaw(Picture),
}
const STORAGE_VOICE = 'vh.screen.voice'
const STORAGE_INTERVAL = 'vh.screen.briefingMinutes'

const { t, locale } = useI18n()
const router = useRouter()
const realtime = useRealtimeStore()
const settings = useSettingsStore()
const org = useOrgStore()
const app = useAppStore()
const { can } = usePermission()
const speech = useSpeech()

const scale = ref(1)
const offset = ref({ x: 0, y: 0 })
const now = ref(dayjs())
const stats = shallowRef<ScreenStats | null>(null)
const trends = shallowRef<TrendPoint[]>([])
const alarms = ref<ScreenAlarm[]>([])
const alarmTab = ref<'alarms' | 'duty'>('alarms')
const trendTab = ref<'today' | 'week'>('today')
const briefing = shallowRef<ScreenBriefing | null>(null)
const briefingLoading = ref(false)
const voiceOn = ref(localStorage.getItem(STORAGE_VOICE) === '1')
const briefingMinutes = ref(Number(localStorage.getItem(STORAGE_INTERVAL)) || 10)
const toast = shallowRef<ScreenAlarm | null>(null)
const selected = shallowRef<VehicleStatus | null>(null)
const advice = reactive({ visible: false, alarm: null as ScreenAlarm | null })
const isFullscreen = ref(false)
const wasDark = document.documentElement.classList.contains('dark')

const duty = useAiDuty({
  canHandle: () => can('alarm:handle'),
  onAdvice: (a, adv) => {
    if (voiceOn.value && a.level >= 3) {
      speech.speak(t('screen.voice.advice', { plate: a.plateNo ?? a.terminalId, summary: adv.summary }))
    }
  },
  onAutoHandled: (a, adv) => updateAlarm(a.id, { handleStatus: adv.result }),
})

// ======================= 缩放、时钟、全屏 =======================

function fit() {
  const s = Math.min(window.innerWidth / 1920, window.innerHeight / 1080)
  scale.value = s
  // 宽高比和 16:9 不一致时居中，两侧或上下留边
  offset.value = { x: (window.innerWidth - 1920 * s) / 2, y: (window.innerHeight - 1080 * s) / 2 }
}

function toggleFullscreen() {
  if (document.fullscreenElement) void document.exitFullscreen()
  else void document.documentElement.requestFullscreen()
}

const onFullscreen = () => (isFullscreen.value = !!document.fullscreenElement)

// ======================= 实时车辆统计 =======================

const live = computed(() => {
  void realtime.version
  const s = { total: 0, online: 0, driving: 0, parked: 0, alarm: 0, offline: 0, never: 0 }
  for (const v of realtime.vehicles.values()) {
    s.total++
    if (v.online) s.online++
    s[statusKey(v)]++
  }
  return s
})
const onlineRate = computed(() => (live.value.total ? (live.value.online / live.value.total) * 100 : 0))

const statusRows = computed(() =>
  (['driving', 'parked', 'alarm', 'offline', 'never'] as const).map((k) => ({
    key: k,
    label: t(`screen.status.${k}`),
    count: live.value[k],
    color: k === 'offline' ? '#64748b' : k === 'never' ? '#475569' : STATUS_COLORS[k],
    pct: live.value.total ? (live.value[k] / live.value.total) * 100 : 0,
    /** 点亮的格数：有车就至少亮一格 */
    blocks: live.value[k] ? Math.max(1, Math.round((live.value[k] / live.value.total) * SEGMENTS)) : 0,
  })),
)

const opsItems = computed(() => {
  const d = stats.value?.today
  return [
    {
      key: 'drive',
      icon: OPS_ICONS.drive,
      label: t('screen.operation.driveHours'),
      value: (d?.driveSeconds ?? 0) / 3600,
      decimals: 1,
      unit: 'h',
      tone: 'cyan',
    },
    {
      key: 'active',
      icon: OPS_ICONS.active,
      label: t('screen.operation.activeVehicles'),
      value: d?.activeVehicles ?? 0,
      decimals: 0,
      unit: t('screen.unit.vehicle'),
      tone: 'green',
    },
    {
      key: 'safety',
      icon: OPS_ICONS.safety,
      label: t('screen.operation.safetyAlarms'),
      value: d?.safetyAlarms ?? 0,
      decimals: 0,
      unit: '',
      tone: 'amber',
    },
    {
      key: 'media',
      icon: OPS_ICONS.media,
      label: t('screen.operation.media'),
      value: d?.media ?? 0,
      decimals: 0,
      unit: '',
      tone: 'violet',
    },
  ]
})

/** 组织分布：只有一个根组织时按它的下级统计，否则按根组织；车辆数前 6 */
const orgRows = computed(() => {
  void realtime.version
  const roots = org.tree.length === 1 && org.tree[0]!.children?.length ? org.tree[0]!.children! : org.tree
  const rows = roots.map((n) => {
    const ids = org.subtreeIds(n.id)
    let total = 0
    let online = 0
    for (const v of realtime.vehicles.values()) {
      if (!ids.has(v.orgId)) continue
      total++
      if (v.online) online++
    }
    return { name: n.name, total, online }
  })
  return rows
    .filter((r) => r.total > 0)
    .sort((a, b) => b.total - a.total)
    .slice(0, 6)
})

// ======================= 地图 =======================

const layer = new VehicleCanvasLayer({ clusterUntilZoom: 11, onSelect: (id) => select(id) })
const pulses = new AlarmPulseLayer()
let ctx: MapContext | undefined
let fitted = false

/** 报警车辆的最高报警级别（来自报警列表里未结束的报警），列表里没有的按一般 */
const alarmLevelByVehicle = computed(() => {
  const m = new Map<Id, number>()
  for (const a of alarms.value) {
    if (!a.active || !a.vehicleId) continue
    m.set(a.vehicleId, Math.max(m.get(a.vehicleId) ?? 0, a.level))
  }
  return m
})

function draw() {
  if (!ctx) return
  const c = ctx
  const points: VehiclePoint[] = []
  const rings = []
  for (const v of realtime.vehicles.values()) {
    if (v.lng == null || v.lat == null || (v.lng === 0 && v.lat === 0)) continue
    const ll = c.toLatLng({ lng: v.lng, lat: v.lat })
    const key = statusKey(v)
    points.push({
      id: v.vehicleId,
      lat: ll.lat,
      lng: ll.lng,
      direction: v.direction ?? 0,
      color: STATUS_COLORS[key],
      label: v.plateNo,
      icon: v.icon,
      arrow: v.online,
    })
    if (key === 'alarm') {
      rings.push({
        id: v.vehicleId,
        lat: ll.lat,
        lng: ll.lng,
        level: alarmLevelByVehicle.value.get(v.vehicleId) ?? 2,
      })
    }
  }
  layer.setPoints(points)
  pulses.setPoints(rings)
  if (!fitted && points.length) {
    fitted = true
    c.map.fitBounds(
      points.map((p) => [p.lat, p.lng] as [number, number]),
      { padding: [60, 60], maxZoom: 13 },
    )
  }
  if (selected.value) selected.value = realtime.vehicles.get(selected.value.vehicleId) ?? null
}

let drawTimer: ReturnType<typeof setTimeout> | undefined
watch(
  () => [realtime.version, alarmLevelByVehicle.value] as const,
  () => {
    if (drawTimer) return
    drawTimer = setTimeout(() => {
      drawTimer = undefined
      draw()
    }, 1000)
  },
)

function onMapReady(c: MapContext) {
  ctx = c
  trackLayer.addTo(c.map)
  pulses.addTo(c.map)
  layer.addTo(c.map)
  draw()
}

function select(id: Id) {
  selected.value = realtime.vehicles.get(id) ?? null
  layer.setSelected(id)
}

function closeSelected() {
  selected.value = null
  layer.setSelected(null)
}

// ======================= 搜索车辆 =======================

const SEARCH_LIMIT = 8
const search = ref('')
const searchOpen = ref(false)
const searchActive = ref(0)

/** 按车牌或终端号模糊匹配实时车辆，最多列 8 辆 */
const searchResults = computed<VehicleStatus[]>(() => {
  void realtime.version
  const q = search.value.trim().toUpperCase()
  if (!q) return []
  const out: VehicleStatus[] = []
  for (const v of realtime.vehicles.values()) {
    if (v.plateNo.toUpperCase().includes(q) || (v.terminalId ?? '').includes(q)) {
      out.push(v)
      if (out.length >= SEARCH_LIMIT) break
    }
  }
  return out
})

watch(search, () => {
  searchActive.value = 0
  searchOpen.value = true
})

function moveSearch(step: number) {
  const n = searchResults.value.length
  if (n) searchActive.value = (searchActive.value + step + n) % n
}

/** 选中搜索结果：飞到车的位置并打开车辆卡片（没有位置的车只打开卡片） */
function pickSearch(v?: VehicleStatus) {
  const target = v ?? searchResults.value[searchActive.value]
  if (!target) return
  searchOpen.value = false
  if (ctx && target.lng != null && target.lat != null) {
    ctx.map.flyTo(ctx.toLatLng({ lng: target.lng, lat: target.lat }), Math.max(ctx.map.getZoom(), 15), {
      duration: 1.2,
    })
  }
  select(target.vehicleId)
}

function clearSearch() {
  search.value = ''
  searchOpen.value = false
}

// ======================= 车辆：轨迹、视频、对讲、AI 指令 =======================

/** 轨迹时段：最近 1 小时、4 小时、今天 */
const TRACK_RANGES = ['1h', '4h', 'today'] as const
type TrackRange = (typeof TRACK_RANGES)[number]
/** 轨迹着色的超速阈值（km/h） */
const TRACK_SPEED_LIMIT = 80
const trackLayer = L.layerGroup()
const track = shallowRef<{
  vehicleId: Id
  plateNo: string
  range: TrackRange
  loading: boolean
  mileageKm: number
  maxSpeed: number
  points: number
} | null>(null)
const video = reactive({
  visible: false,
  vehicleId: '' as Id,
  plateNo: '',
  mode: 'live' as VideoMode,
  talk: false,
})

async function showTrack(v: VehicleStatus, range: TrackRange = track.value?.range ?? '1h') {
  if (!ctx) return
  const c = ctx
  const to = dayjs()
  const from = range === 'today' ? to.startOf('day') : to.subtract(range === '1h' ? 1 : 4, 'hour')
  track.value = {
    vehicleId: v.vehicleId,
    plateNo: v.plateNo,
    range,
    loading: true,
    mileageKm: 0,
    maxSpeed: 0,
    points: 0,
  }
  try {
    const r = await trackApi.query({
      vehicleId: v.vehicleId,
      from: from.toISOString(),
      to: to.toISOString(),
      filterDrift: true,
    })
    if (track.value?.vehicleId !== v.vehicleId) return
    trackLayer.clearLayers()
    const pts = r.points
    if (pts.length > 1) {
      const lls = pts.map((p) => c.toLatLng(p))
      // 同色相邻段合并成一条线，按车速着色，断点画虚线
      let seg: L.LatLng[] = [lls[0]!]
      let style = ''
      const flush = () => {
        if (seg.length < 2) return
        const opts: L.PolylineOptions =
          style === 'gap'
            ? { color: SPEED_COLORS.gap, weight: 3, opacity: 0.9, dashArray: '6 8' }
            : { color: style, weight: 5, opacity: 0.95, lineCap: 'round', lineJoin: 'round' }
        L.polyline(seg, { ...opts, interactive: false }).addTo(trackLayer)
      }
      for (let i = 1; i < pts.length; i++) {
        const a = pts[i - 1]!
        const b = pts[i]!
        const next = isGap(a, b) ? 'gap' : speedColor((a.speed + b.speed) / 2, TRACK_SPEED_LIMIT)
        if (next !== style) {
          flush()
          seg = [lls[i - 1]!]
          style = next
        }
        seg.push(lls[i]!)
      }
      flush()
      // 发光底线，让轨迹在深色底图上更清楚
      L.polyline(lls, { color: '#38bdf8', weight: 12, opacity: 0.12, interactive: false })
        .addTo(trackLayer)
        .bringToBack()
      L.circleMarker(lls[0]!, {
        radius: 6,
        color: '#fff',
        weight: 2,
        fillColor: '#22c55e',
        fillOpacity: 1,
      }).addTo(trackLayer)
      c.map.flyToBounds(L.latLngBounds(lls), { padding: [80, 80], maxZoom: 15, duration: 1 })
    }
    track.value = {
      ...track.value!,
      loading: false,
      mileageKm: r.stats.meterKm ?? r.stats.distanceKm,
      maxSpeed: r.stats.maxSpeed,
      points: pts.length,
    }
  } catch {
    track.value = track.value ? { ...track.value, loading: false } : null
  }
}

function clearTrack() {
  trackLayer.clearLayers()
  track.value = null
}

function changeTrackRange(range: TrackRange) {
  const v = track.value && realtime.vehicles.get(track.value.vehicleId)
  if (v) void showTrack(v, range)
}

function openVideo(v: VehicleStatus, mode: VideoMode, talk = false) {
  Object.assign(video, { visible: true, vehicleId: v.vehicleId, plateNo: v.plateNo, mode, talk })
}

const commandPanel = reactive({ visible: false, vehicleId: '' as Id, plateNo: '' })

function openCommand(v: VehicleStatus) {
  Object.assign(commandPanel, { visible: true, vehicleId: v.vehicleId, plateNo: v.plateNo })
}

/** 交给 AI 助手：预填「给 XX 下发指令：」，用户补一句话即可 */
function askAi(plateNo: string) {
  app.aiDraft = t('screen.vehicle.aiDraft', { plate: plateNo })
  app.aiDrawerOpen = true
}

/** 定位到报警位置（或车辆当前位置） */
function locate(a: ScreenAlarm) {
  if (!ctx) return
  const v = a.vehicleId ? realtime.vehicles.get(a.vehicleId) : undefined
  const lng = v?.lng ?? a.lng
  const lat = v?.lat ?? a.lat
  if (lng == null || lat == null) return
  ctx.map.flyTo(ctx.toLatLng({ lng, lat }), Math.max(ctx.map.getZoom(), 15), { duration: 1.2 })
  if (v) select(v.vehicleId)
}

// ======================= 统计 =======================

async function loadStats() {
  stats.value = await screenApi.stats().catch(() => stats.value)
}

let statsTimer: ReturnType<typeof setTimeout> | undefined
/** 报警事件密集时合并成一次刷新 */
function refreshStatsSoon() {
  clearTimeout(statsTimer)
  statsTimer = setTimeout(() => void loadStats(), 3000)
}

useInterval(() => (now.value = dayjs()), 1000)
useInterval(() => void loadStats(), 30_000, { immediate: true })
useInterval(
  () =>
    void reportApi
      .trends(7)
      .then((r) => (trends.value = r))
      .catch(() => undefined),
  10 * 60_000,
  { immediate: true },
)

// ======================= 报警 =======================

function fromInfo(a: AlarmInfo): ScreenAlarm {
  return {
    id: a.alarmId,
    vehicleId: a.device.vehicleId,
    terminalId: a.device.terminalId,
    plateNo: a.device.plateNo,
    type: a.type,
    typeName: a.typeName,
    level: a.level,
    source: a.source,
    active: a.endedAt == null,
    startedAt: a.startedAt,
    lng: a.position?.lng ?? null,
    lat: a.position?.lat ?? null,
    handleStatus: 'UNHANDLED',
  }
}

function updateAlarm(id: Id, patch: Partial<ScreenAlarm>) {
  const hit = alarms.value.find((a) => String(a.id) === String(id))
  if (hit) Object.assign(hit, patch)
}

async function loadAlarms() {
  if (!can('alarm:view')) return
  const page = await alarmApi.page({ page: 1, size: 40 }, { silent: true }).catch(() => null)
  if (page) alarms.value = page.items.map(fromRecord)
}

const unhandledCount = computed(() => alarms.value.filter((a) => a.handleStatus === 'UNHANDLED').length)

/** 报警列表自动滚动：每 2.5 秒上移一行，到底回到顶部；鼠标悬停时暂停，新报警到来时回到顶部 */
const alarmBox = ref<HTMLDivElement>()
const alarmHover = ref(false)
const ROW_HEIGHT = 38
useInterval(() => {
  const el = alarmBox.value
  if (!el || alarmHover.value || el.scrollHeight <= el.clientHeight + 4) return
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 4) el.scrollTo({ top: 0, behavior: 'smooth' })
  else el.scrollBy({ top: ROW_HEIGHT, behavior: 'smooth' })
}, 2500)

let toastTimer: ReturnType<typeof setTimeout> | undefined
function onRaised(a: ScreenAlarm) {
  alarms.value = [a, ...alarms.value.filter((x) => String(x.id) !== String(a.id))].slice(0, 60)
  const item = alarms.value[0]!
  if (!alarmHover.value) alarmBox.value?.scrollTo({ top: 0, behavior: 'smooth' })
  if (a.level >= 2) {
    toast.value = item
    clearTimeout(toastTimer)
    toastTimer = setTimeout(() => (toast.value = null), 15_000)
  }
  if (voiceOn.value && a.level >= 3) {
    speech.speak(
      t('screen.voice.alarm', {
        level: levelOf(a.level).label,
        plate: a.plateNo ?? a.terminalId,
        type: a.typeName,
      }),
      a.level >= 4,
    )
  }
  duty.push(item)
  refreshStatsSoon()
}

function openAdvice(a: ScreenAlarm) {
  advice.alarm = a
  advice.visible = true
}

function onAdviceDone(id: Id, adv: AlarmAdvice) {
  updateAlarm(id, { handleStatus: adv.result })
  const a = alarms.value.find((x) => String(x.id) === String(id))
  if (a) duty.markManual(a, adv)
  if (toast.value && String(toast.value.id) === String(id)) toast.value = null
  refreshStatsSoon()
}

// ======================= AI 播报 =======================

async function brief(speak: boolean) {
  briefingLoading.value = true
  try {
    briefing.value = await screenApi.briefing()
    if (speak && voiceOn.value) speech.speak(briefing.value.text)
  } catch {
    // 下一轮再试
  } finally {
    briefingLoading.value = false
  }
}

let briefingTimer: ReturnType<typeof setInterval> | undefined
function scheduleBriefing() {
  clearInterval(briefingTimer)
  briefingTimer = setInterval(() => void brief(true), briefingMinutes.value * 60_000)
}

function toggleVoice() {
  voiceOn.value = !voiceOn.value
  if (!voiceOn.value) speech.stop()
  else if (briefing.value) speech.speak(briefing.value.text)
}

watch(voiceOn, (v) => localStorage.setItem(STORAGE_VOICE, v ? '1' : '0'))
watch(briefingMinutes, (v) => {
  localStorage.setItem(STORAGE_INTERVAL, String(v))
  scheduleBriefing()
})
// 切语言后播报和图表文字跟着换
watch(locale, () => void brief(false))

// ======================= 图表 =======================

/** 轮播焦点：组织、报警类型、里程排行每 3 秒高亮下一行，数据静止时画面也在动 */
const spot = ref(0)
useInterval(() => spot.value++, 3000)
const spotOf = (length: number) => (length ? spot.value % length : -1)

const orgMax = computed(() => Math.max(1, ...orgRows.value.map((r) => r.total)))

const levelItems = computed(() =>
  [4, 3, 2, 1].map((level) => ({
    key: level,
    label: levelOf(level).label,
    value: stats.value?.alarmLevels.find((l) => l.level === level)?.count ?? 0,
    color: LEVEL_COLORS[level]!,
  })),
)
const levelTotal = computed(() => levelItems.value.reduce((s, l) => s + l.value, 0))

const typeRows = computed(() => {
  const rows = stats.value?.alarmTypes ?? []
  const max = Math.max(1, ...rows.map((r) => r.count))
  return rows.slice(0, 5).map((r) => ({ name: r.label ?? r.key, count: r.count, pct: (r.count / max) * 100 }))
})

const trendOption = computed<ChartOption>(() => {
  if (trendTab.value === 'today') {
    const hourly = stats.value?.hourlyAlarms ?? []
    const current = now.value.hour()
    return {
      tooltip: { trigger: 'axis' },
      grid: { left: 36, right: 12, top: 18, bottom: 22 },
      xAxis: {
        type: 'category',
        boundaryGap: false,
        data: Array.from({ length: 24 }, (_, h) => `${String(h).padStart(2, '0')}:00`),
        axisLabel: { color: AXIS, interval: 3 },
        axisLine: { lineStyle: { color: SPLIT } },
      },
      yAxis: {
        type: 'value',
        minInterval: 1,
        axisLabel: { color: AXIS },
        splitLine: { lineStyle: { color: SPLIT } },
      },
      series: [
        {
          name: t('screen.trend.alarms'),
          type: 'line',
          smooth: true,
          symbol: 'none',
          data: hourly.map((v, h) => (h <= current ? v : null)),
          lineStyle: { color: '#fb7185', width: 2, shadowColor: '#f43f5e', shadowBlur: 10 },
          areaStyle: {
            color: {
              type: 'linear',
              x: 0,
              y: 0,
              x2: 0,
              y2: 1,
              colorStops: grad('rgba(248,113,113,0.45)', 'rgba(248,113,113,0)'),
            },
          },
        },
        {
          // 当前小时的点：涟漪扩散，表示数据还在增长
          type: 'effectScatter',
          data: [[current, hourly[current] ?? 0]],
          symbolSize: 8,
          rippleEffect: { brushType: 'stroke', scale: 4, period: 3 },
          itemStyle: { color: '#fda4af', shadowColor: '#f43f5e', shadowBlur: 10 },
          tooltip: { show: false },
          z: 3,
        },
      ],
    }
  }
  return {
    tooltip: { trigger: 'axis' },
    legend: { top: 0, right: 0, itemWidth: 10, itemHeight: 10, textStyle: { color: AXIS, fontSize: 12 } },
    grid: { left: 44, right: 36, top: 26, bottom: 22 },
    xAxis: {
      type: 'category',
      data: trends.value.map((p) => p.date.slice(5)),
      axisLabel: { color: AXIS },
      axisLine: { lineStyle: { color: SPLIT } },
    },
    yAxis: [
      { type: 'value', axisLabel: { color: AXIS }, splitLine: { lineStyle: { color: SPLIT } } },
      { type: 'value', minInterval: 1, axisLabel: { color: AXIS }, splitLine: { show: false } },
    ],
    series: [
      {
        name: t('screen.trend.mileage'),
        type: 'bar',
        barWidth: 12,
        data: trends.value.map((p) => Math.round(p.mileageKm)),
        itemStyle: {
          borderRadius: [6, 6, 0, 0],
          color: {
            type: 'linear',
            x: 0,
            y: 0,
            x2: 0,
            y2: 1,
            colorStops: grad('#67e8f9', 'rgba(29,78,216,0.2)'),
          },
          shadowColor: 'rgba(56,189,248,0.6)',
          shadowBlur: 8,
        },
        animationDelay: (i: number) => i * 80,
      },
      {
        name: t('screen.trend.alarms'),
        type: 'line',
        yAxisIndex: 1,
        smooth: true,
        symbol: 'circle',
        symbolSize: 6,
        data: trends.value.map((p) => p.alarms),
        itemStyle: { color: '#fb7185' },
        lineStyle: { width: 2, shadowColor: '#f43f5e', shadowBlur: 10 },
      },
    ],
  }
})

function grad(from: string, to: string) {
  return [
    { offset: 0, color: from },
    { offset: 1, color: to },
  ]
}

const mileageMax = computed(() => Math.max(1, ...(stats.value?.topMileage ?? []).map((m) => m.mileageKm)))

// ======================= 生命周期 =======================

let offRaised: (() => void) | undefined
let offClosed: (() => void) | undefined
let offHandled: (() => void) | undefined

onMounted(async () => {
  fit()
  window.addEventListener('resize', fit)
  document.addEventListener('fullscreenchange', onFullscreen)
  document.documentElement.classList.add('dark')
  void org.load()
  void loadAlarms()
  void brief(false)
  scheduleBriefing()
  offRaised = realtime.on('alarm.raised', (m) => onRaised(fromInfo(m.data.alarm)))
  offClosed = realtime.on('alarm.closed', (m) => updateAlarm(m.data.alarm.alarmId, { active: false }))
  offHandled = realtime.on('alarm.handled', (m) => {
    updateAlarm(m.data.alarm.alarmId, { handleStatus: m.data.result as ScreenAlarm['handleStatus'] })
    refreshStatsSoon()
  })
  realtime.connect()
  await realtime.acquire()
  draw()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', fit)
  document.removeEventListener('fullscreenchange', onFullscreen)
  if (!wasDark) document.documentElement.classList.remove('dark')
  clearTimeout(drawTimer)
  clearTimeout(statsTimer)
  clearTimeout(toastTimer)
  clearInterval(briefingTimer)
  offRaised?.()
  offClosed?.()
  offHandled?.()
  realtime.release()
})
</script>

<template>
  <div class="screen-wrap">
    <div class="screen" :style="{ transform: `translate(${offset.x}px, ${offset.y}px) scale(${scale})` }">
      <!-- 顶栏 -->
      <header class="hd">
        <div class="hd__left">
          <div class="hd__clock">
            <b>{{ now.format('HH:mm:ss') }}</b>
            <span>{{ now.format('YYYY-MM-DD') }} {{ t(`screen.week.${now.day()}`) }}</span>
          </div>
          <div class="hd__conn" :class="`hd__conn--${realtime.status}`">
            <i />
            {{ realtime.statusText }}
          </div>
        </div>
        <div class="hd__title">
          <h1>{{ t('screen.title', { name: settings.platformName }) }}</h1>
          <p>{{ t('screen.subtitle') }}</p>
        </div>
        <div class="hd__tools">
          <el-tooltip
            :content="speech.supported ? t('screen.tools.voiceTip') : t('screen.tools.voiceUnsupported')"
          >
            <button type="button" class="chip" :class="{ 'chip--on': voiceOn }" @click="toggleVoice">
              <el-icon><Microphone /></el-icon>
              {{ t('screen.tools.voice') }}
            </button>
          </el-tooltip>
          <el-select v-model="briefingMinutes" size="small" class="hd__interval" popper-class="screen-popper">
            <el-option
              v-for="m in BRIEFING_INTERVALS"
              :key="m"
              :value="m"
              :label="t('screen.tools.every', { n: m })"
            />
          </el-select>
          <template v-if="can('alarm:handle')">
            <el-tooltip :content="t('screen.tools.dutyTip')">
              <button
                type="button"
                class="chip"
                :class="{ 'chip--on': duty.enabled.value }"
                @click="duty.enabled.value = !duty.enabled.value"
              >
                <el-icon><Cpu /></el-icon>
                {{ t('screen.tools.duty') }}
                <i v-if="duty.busy.value" class="chip__busy" />
              </button>
            </el-tooltip>
            <el-tooltip :content="t('screen.tools.autoTip', { level: levelOf(AUTO_MAX_LEVEL).label })">
              <button
                type="button"
                class="chip chip--warn"
                :class="{ 'chip--on': duty.autoExecute.value }"
                :disabled="!duty.enabled.value"
                @click="duty.autoExecute.value = !duty.autoExecute.value"
              >
                <el-icon><MagicStick /></el-icon>
                {{ t('screen.tools.auto') }}
              </button>
            </el-tooltip>
          </template>
          <button v-if="can('ai:use')" type="button" class="chip chip--ai" @click="app.aiDrawerOpen = true">
            <el-icon><ChatDotRound /></el-icon>
            {{ t('screen.tools.assistant') }}
          </button>
          <button
            type="button"
            class="icon-btn"
            :title="t('screen.tools.fullscreen')"
            @click="toggleFullscreen"
          >
            <el-icon>
              <Aim v-if="isFullscreen" />
              <FullScreen v-else />
            </el-icon>
          </button>
          <button type="button" class="icon-btn" :title="t('screen.tools.back')" @click="router.push('/')">
            <el-icon><Back /></el-icon>
          </button>
        </div>
      </header>

      <div class="body">
        <!-- 左栏 -->
        <aside class="col">
          <ScreenPanel :title="t('screen.panel.status')" class="h-status">
            <div class="status">
              <div class="status__gauge">
                <OrbitGauge :value="onlineRate" :label="t('screen.kpi.onlineRate')" />
              </div>
              <ul class="status__list">
                <li v-for="r in statusRows" :key="r.key">
                  <span class="status__label">
                    <i :style="{ background: r.color, boxShadow: `0 0 6px ${r.color}` }" />
                    {{ r.label }}
                  </span>
                  <div class="seg">
                    <i
                      v-for="n in SEGMENTS"
                      :key="n"
                      :style="
                        n <= r.blocks
                          ? {
                              background: r.color,
                              boxShadow: `0 0 4px ${r.color}`,
                              transitionDelay: `${n * 25}ms`,
                            }
                          : undefined
                      "
                    />
                  </div>
                  <b><CountUp :value="r.count" /></b>
                </li>
              </ul>
            </div>
          </ScreenPanel>

          <ScreenPanel
            :title="t('screen.panel.operation')"
            :subtitle="
              stats?.today.mileageAt
                ? t('screen.operation.updatedAt', { time: dayjs(stats.today.mileageAt).format('HH:mm') })
                : ''
            "
            class="h-operation"
          >
            <div class="ops">
              <div v-for="o in opsItems" :key="o.key" class="ops__item" :class="`ops__item--${o.tone}`">
                <div class="hex">
                  <i class="hex__ring" />
                  <el-icon><component :is="o.icon" /></el-icon>
                </div>
                <div class="ops__text">
                  <span>{{ o.label }}</span>
                  <b>
                    <CountUp :value="o.value" :decimals="o.decimals" />
                    <small v-if="o.unit">{{ o.unit }}</small>
                  </b>
                </div>
              </div>
            </div>
          </ScreenPanel>

          <ScreenPanel :title="t('screen.panel.org')" :subtitle="t('screen.org.legend')" class="grow">
            <ul v-if="orgRows.length" class="flist">
              <li
                v-for="(r, i) in orgRows"
                :key="r.name"
                :class="{ 'flist__row--spot': i === spotOf(orgRows.length) }"
                class="flist__row"
              >
                <span class="flist__no">{{ String(i + 1).padStart(2, '0') }}</span>
                <span class="flist__name">{{ r.name }}</span>
                <div class="flow">
                  <em :style="{ width: `${(r.total / orgMax) * 100}%` }">
                    <i :style="{ width: `${r.total ? (r.online / r.total) * 100 : 0}%` }" />
                  </em>
                </div>
                <b>
                  {{ r.online }}
                  <small>/{{ r.total }}</small>
                </b>
              </li>
            </ul>
            <div v-else class="empty">{{ t('screen.empty') }}</div>
          </ScreenPanel>

          <ScreenPanel :title="t('screen.panel.topMileage')" class="h-top">
            <ol v-if="stats?.topMileage.length" class="rank">
              <li
                v-for="(m, i) in stats.topMileage"
                :key="m.vehicleId"
                :class="{ 'rank__row--spot': i === spotOf(stats.topMileage.length) }"
                class="rank__row"
              >
                <span class="rank__no" :class="`rank__no--${i + 1}`">{{ i + 1 }}</span>
                <span class="rank__plate">{{ m.plateNo }}</span>
                <div class="flow flow--rank">
                  <em :style="{ width: `${(m.mileageKm / mileageMax) * 100}%` }">
                    <i style="width: 100%" />
                  </em>
                </div>
                <b>
                  {{ formatNumber(m.mileageKm, 1) }}
                  <small>km</small>
                </b>
              </li>
            </ol>
            <div v-else class="empty">{{ t('screen.topMileage.empty') }}</div>
          </ScreenPanel>
        </aside>

        <!-- 中间 -->
        <main class="center">
          <div class="kpis">
            <div class="kpi">
              <span>{{ t('screen.kpi.total') }}</span>
              <b><DigitRoll :value="live.total" /></b>
            </div>
            <div class="kpi">
              <span>{{ t('screen.kpi.online') }}</span>
              <b class="green"><DigitRoll :value="live.online" /></b>
            </div>
            <div class="kpi">
              <span>{{ t('screen.kpi.mileage') }}</span>
              <b class="cyan">
                <DigitRoll :value="stats?.today.mileageKm ?? 0" :decimals="1" />
                <small>km</small>
              </b>
            </div>
            <div class="kpi">
              <span>{{ t('screen.kpi.alarms') }}</span>
              <b class="orange"><DigitRoll :value="stats?.today.alarms ?? 0" /></b>
            </div>
            <div class="kpi">
              <span>{{ t('screen.kpi.unhandled') }}</span>
              <b class="red"><DigitRoll :value="stats?.today.unhandled ?? 0" /></b>
              <em>
                {{ t('screen.kpi.handleRate', { rate: formatNumber(stats?.today.handleRate ?? 100, 0) }) }}
              </em>
            </div>
          </div>

          <div class="map">
            <BaseMap :zoom-control="false" @ready="onMapReady" />
            <i class="map__frame" />

            <div class="legend">
              <span v-for="r in statusRows.slice(0, 4)" :key="r.key">
                <i :style="{ background: r.color }" />
                {{ r.label }} {{ r.count }}
              </span>
            </div>

            <div class="vsearch">
              <div class="vsearch__box">
                <el-icon><Search /></el-icon>
                <input
                  v-model="search"
                  type="text"
                  :placeholder="t('screen.search.placeholder')"
                  @focus="searchOpen = true"
                  @blur="searchOpen = false"
                  @keydown.down.prevent="moveSearch(1)"
                  @keydown.up.prevent="moveSearch(-1)"
                  @keydown.enter.prevent="pickSearch()"
                  @keydown.esc="clearSearch"
                />
                <button v-if="search" type="button" @mousedown.prevent="clearSearch">
                  <el-icon><Close /></el-icon>
                </button>
              </div>
              <ul v-if="searchOpen && search.trim()" class="vsearch__list">
                <li
                  v-for="(v, i) in searchResults"
                  :key="v.vehicleId"
                  :class="{ active: i === searchActive }"
                  @mousedown.prevent="pickSearch(v)"
                  @mouseenter="searchActive = i"
                >
                  <i :style="{ background: STATUS_COLORS[statusKey(v)] }" />
                  <b>{{ v.plateNo }}</b>
                  <span>{{ org.nameOf(v.orgId) }}</span>
                  <em v-if="v.lng == null || v.lat == null">{{ t('screen.search.noLocation') }}</em>
                </li>
                <li v-if="!searchResults.length" class="empty">{{ t('screen.search.empty') }}</li>
              </ul>
            </div>

            <transition name="fade">
              <div v-if="selected" class="vcard">
                <header>
                  <b>{{ selected.plateNo }}</b>
                  <em :style="{ color: STATUS_COLORS[statusKey(selected)] }">
                    {{ t(`screen.status.${statusKey(selected)}`) }}
                  </em>
                  <button type="button" @click="closeSelected">
                    <el-icon><Close /></el-icon>
                  </button>
                </header>
                <dl>
                  <dt>{{ t('screen.vehicle.speed') }}</dt>
                  <dd>{{ formatNumber(selected.speed ?? 0, 0) }} km/h</dd>
                  <dt>{{ t('screen.vehicle.org') }}</dt>
                  <dd>{{ org.nameOf(selected.orgId) }}</dd>
                  <dt>{{ t('screen.vehicle.driver') }}</dt>
                  <dd>{{ selected.driverName || '—' }}</dd>
                  <dt>{{ t('screen.vehicle.located') }}</dt>
                  <dd>{{ selected.locatedAt ? dayjs(selected.locatedAt).format('MM-DD HH:mm:ss') : '—' }}</dd>
                </dl>
                <div class="vcard__actions">
                  <button type="button" @click="showTrack(selected)">
                    <el-icon><Guide /></el-icon>
                    {{ t('screen.vehicle.track') }}
                  </button>
                  <button v-if="can('video:live')" type="button" @click="openVideo(selected, 'live')">
                    <el-icon><VideoCamera /></el-icon>
                    {{ t('screen.vehicle.live') }}
                  </button>
                  <button v-if="can('video:playback')" type="button" @click="openVideo(selected, 'playback')">
                    <el-icon><VideoPlay /></el-icon>
                    {{ t('screen.vehicle.playback') }}
                  </button>
                  <button v-if="can('video:talk')" type="button" @click="openVideo(selected, 'live', true)">
                    <el-icon><Microphone /></el-icon>
                    {{ t('screen.vehicle.talk') }}
                  </button>
                  <button v-if="can('command:send')" type="button" class="ai" @click="openCommand(selected)">
                    <el-icon><Promotion /></el-icon>
                    {{ t('screen.vehicle.command') }}
                  </button>
                </div>
              </div>
            </transition>

            <transition name="slide">
              <div v-if="toast" :key="toast.id" class="toast" :class="`toast--l${toast.level}`">
                <div class="toast__head">
                  <i />
                  {{ t('screen.toast.title') }}
                  <span>{{ dayjs(toast.startedAt).format('HH:mm:ss') }}</span>
                  <button type="button" @click="toast = null">
                    <el-icon><Close /></el-icon>
                  </button>
                </div>
                <div class="toast__body">
                  <b>{{ toast.plateNo ?? toast.terminalId }}</b>
                  <span>{{ toast.typeName }}</span>
                  <el-tag size="small" effect="dark" :type="levelOf(toast.level).type">
                    {{ levelOf(toast.level).label }}
                  </el-tag>
                </div>
                <p v-if="duty.advices.get(toast.id)" class="toast__advice">
                  <el-icon><Cpu /></el-icon>
                  {{ duty.advices.get(toast.id)!.summary }}
                </p>
                <div class="toast__actions">
                  <button type="button" @click="locate(toast)">
                    <el-icon><Location /></el-icon>
                    {{ t('screen.toast.locate') }}
                  </button>
                  <button v-if="can('alarm:handle')" type="button" class="primary" @click="openAdvice(toast)">
                    <el-icon><MagicStick /></el-icon>
                    {{ t('screen.toast.handle') }}
                  </button>
                </div>
              </div>
            </transition>

            <transition name="fade">
              <div v-if="track" class="tbar">
                <el-icon class="tbar__icon"><Guide /></el-icon>
                <b>{{ track.plateNo }}</b>
                <span class="tbar__label">{{ t('screen.track.title') }}</span>
                <div class="tbar__ranges">
                  <button
                    v-for="r in TRACK_RANGES"
                    :key="r"
                    type="button"
                    :class="{ on: track.range === r }"
                    @click="changeTrackRange(r)"
                  >
                    {{ t(`screen.track.range.${r}`) }}
                  </button>
                </div>
                <el-icon v-if="track.loading" class="is-loading"><Loading /></el-icon>
                <template v-else-if="track.points > 1">
                  <span>
                    {{ t('screen.track.mileage') }}
                    <em>{{ formatNumber(track.mileageKm, 1) }}</em>
                    km
                  </span>
                  <span>
                    {{ t('screen.track.maxSpeed') }}
                    <em>{{ formatNumber(track.maxSpeed, 0) }}</em>
                    km/h
                  </span>
                  <span class="tbar__legend">
                    <i :style="{ background: NORMAL_GRADIENT }" />
                    {{ t('screen.track.normal') }}
                    <i :style="{ background: OVER_GRADIENT }" />
                    {{ t('screen.track.over') }}
                  </span>
                </template>
                <span v-else class="tbar__muted">{{ t('screen.track.empty') }}</span>
                <button type="button" class="tbar__close" @click="clearTrack">
                  <el-icon><Close /></el-icon>
                </button>
              </div>
            </transition>

            <transition name="fade">
              <ScreenVideoWindow
                v-if="video.visible"
                v-model:mode="video.mode"
                class="map__video"
                :vehicle-id="video.vehicleId"
                :plate-no="video.plateNo"
                :auto-talk="video.talk"
                @close="video.visible = false"
              />
            </transition>

            <transition name="fade">
              <ScreenCommandPanel
                v-if="commandPanel.visible"
                class="map__command"
                :vehicle-id="commandPanel.vehicleId"
                :plate-no="commandPanel.plateNo"
                @close="commandPanel.visible = false"
                @ask-ai="askAi(commandPanel.plateNo)"
              />
            </transition>

            <BriefingBar
              class="map__briefing"
              :briefing="briefing"
              :loading="briefingLoading"
              :speaking="speech.speaking.value"
              @refresh="brief(true)"
            />
          </div>
        </main>

        <!-- 右栏 -->
        <aside class="col">
          <ScreenPanel :title="t('screen.panel.alarms')" class="grow">
            <template #extra>
              <div class="tabs">
                <button type="button" :class="{ on: alarmTab === 'alarms' }" @click="alarmTab = 'alarms'">
                  {{ t('screen.alarms.tab') }}
                  <em v-if="unhandledCount">{{ unhandledCount }}</em>
                </button>
                <button type="button" :class="{ on: alarmTab === 'duty' }" @click="alarmTab = 'duty'">
                  {{ t('screen.alarms.dutyTab') }}
                  <em v-if="duty.records.value.length" class="blue">{{ duty.records.value.length }}</em>
                </button>
              </div>
            </template>
            <div
              v-if="alarmTab === 'alarms'"
              ref="alarmBox"
              class="alist"
              @mouseenter="alarmHover = true"
              @mouseleave="alarmHover = false"
            >
              <TransitionGroup name="row">
                <div
                  v-for="a in alarms"
                  :key="a.id"
                  class="alist__row"
                  :class="{ 'alist__row--done': a.handleStatus !== 'UNHANDLED' }"
                  @click="locate(a)"
                >
                  <i class="lv" :style="{ background: LEVEL_COLORS[a.level] }" />
                  <span class="alist__time">{{ dayjs(a.startedAt).format('HH:mm:ss') }}</span>
                  <span class="alist__plate">{{ a.plateNo ?? a.terminalId }}</span>
                  <span class="alist__type">{{ a.typeName }}</span>
                  <span v-if="a.handleStatus !== 'UNHANDLED'" class="alist__state">
                    {{ t(`screen.advice.results.${a.handleStatus}`) }}
                  </span>
                  <button
                    v-else-if="can('alarm:handle')"
                    type="button"
                    class="alist__ai"
                    :class="{ ready: duty.advices.has(a.id) }"
                    @click.stop="openAdvice(a)"
                  >
                    {{ t('screen.alarms.ai') }}
                  </button>
                  <span v-else class="alist__state alist__state--todo">
                    {{ t('screen.alarms.unhandled') }}
                  </span>
                </div>
              </TransitionGroup>
              <div v-if="!alarms.length" class="empty">{{ t('screen.alarms.empty') }}</div>
            </div>
            <div v-else class="alist">
              <div v-if="!duty.enabled.value" class="duty-off">
                <p>{{ t('screen.duty.off') }}</p>
                <button type="button" class="chip chip--on" @click="duty.enabled.value = true">
                  <el-icon><Cpu /></el-icon>
                  {{ t('screen.duty.turnOn') }}
                </button>
              </div>
              <div v-for="r in duty.records.value" :key="r.key" class="drec" @click="locate(r.alarm)">
                <div class="drec__head">
                  <span class="drec__tag" :class="`drec__tag--${r.outcome.toLowerCase()}`">
                    {{ t(`screen.duty.outcome.${r.outcome}`) }}
                  </span>
                  <b>{{ r.alarm.plateNo ?? r.alarm.terminalId }}</b>
                  <span>{{ r.alarm.typeName }}</span>
                  <time>{{ dayjs(r.at).format('HH:mm:ss') }}</time>
                </div>
                <p>{{ r.advice.summary }}</p>
                <div class="drec__foot">
                  <span>
                    {{ t('screen.duty.result', { result: t(`screen.advice.results.${r.advice.result}`) }) }}
                  </span>
                  <span v-if="r.error" class="err">{{ r.error }}</span>
                  <button
                    v-if="r.outcome !== 'AUTO' && r.alarm.handleStatus === 'UNHANDLED'"
                    type="button"
                    @click.stop="openAdvice(r.alarm)"
                  >
                    {{ t('screen.duty.review') }}
                  </button>
                </div>
              </div>
              <div v-if="duty.enabled.value && !duty.records.value.length" class="empty">
                {{ t('screen.duty.empty') }}
              </div>
            </div>
          </ScreenPanel>

          <ScreenPanel :title="t('screen.panel.analysis')" class="h-analysis">
            <div class="analysis">
              <div class="analysis__rings">
                <LevelRings :items="levelItems" :center-label="t('screen.analysis.today')" />
              </div>
              <div class="analysis__side">
                <div class="lvchips">
                  <span v-for="l in levelItems" :key="l.key" :style="{ '--c': l.color }">
                    <i />
                    {{ l.label }}
                    <b>{{ levelTotal ? Math.round((l.value / levelTotal) * 100) : 0 }}%</b>
                  </span>
                </div>
                <ul v-if="typeRows.length" class="flist flist--types">
                  <li
                    v-for="(r, i) in typeRows"
                    :key="r.name"
                    :class="{ 'flist__row--spot': i === spotOf(typeRows.length) }"
                    class="flist__row"
                  >
                    <span class="flist__name">{{ r.name }}</span>
                    <div class="flow flow--warm">
                      <em :style="{ width: `${r.pct}%` }"><i style="width: 100%" /></em>
                    </div>
                    <b>{{ r.count }}</b>
                  </li>
                </ul>
                <div v-else class="empty">{{ t('screen.alarms.empty') }}</div>
              </div>
            </div>
          </ScreenPanel>

          <ScreenPanel :title="t('screen.panel.trend')" class="h-trend">
            <template #extra>
              <div class="tabs">
                <button type="button" :class="{ on: trendTab === 'today' }" @click="trendTab = 'today'">
                  {{ t('screen.trend.today') }}
                </button>
                <button type="button" :class="{ on: trendTab === 'week' }" @click="trendTab = 'week'">
                  {{ t('screen.trend.week') }}
                </button>
              </div>
            </template>
            <EChart :option="trendOption" transparent />
          </ScreenPanel>
        </aside>
      </div>
    </div>

    <AlarmAdviceDialog
      v-model="advice.visible"
      :alarm="advice.alarm"
      :advice="advice.alarm ? duty.advices.get(advice.alarm.id) : null"
      @done="onAdviceDone"
    />
    <AiDrawer v-if="can('ai:use')" />
  </div>
</template>

<style scoped lang="scss">
$line: rgba(64, 140, 230, 0.22);
$text: #cfe0f1;
$muted: #7f9fc4;

.screen-wrap {
  width: 100vw;
  height: 100vh;
  // clip：缩放后的内容不能被滚动（聚焦、scrollIntoView 都不会把画面推走）
  overflow: clip;
  background: #030a17;
}

.screen {
  display: flex;
  flex-direction: column;
  width: 1920px;
  height: 1080px;
  color: $text;
  background:
    radial-gradient(ellipse 70% 50% at 50% 0%, rgba(30, 90, 190, 0.28) 0%, transparent 70%),
    linear-gradient(rgba(70, 130, 220, 0.04) 1px, transparent 1px) 0 0 / 40px 40px,
    linear-gradient(90deg, rgba(70, 130, 220, 0.04) 1px, transparent 1px) 0 0 / 40px 40px,
    #040d1d;
  transform-origin: 0 0;
}

/* ---------------- 顶栏 ---------------- */
.hd {
  position: relative;
  display: grid;
  flex: none;
  grid-template-columns: 1fr 680px 1fr;
  align-items: center;
  height: 86px;
  padding: 0 24px;

  &::after {
    position: absolute;
    right: 0;
    bottom: 6px;
    left: 0;
    height: 1px;
    content: '';
    background: linear-gradient(
      90deg,
      transparent,
      rgba(70, 150, 240, 0.6) 20%,
      rgba(70, 150, 240, 0.6) 80%,
      transparent
    );
  }

  &__left {
    display: flex;
    gap: 24px;
    align-items: center;
  }

  &__clock {
    display: flex;
    flex-direction: column;

    b {
      font-family: var(--vh-mono);
      font-size: 28px;
      font-weight: 600;
      line-height: 1.1;
      color: #eaf4ff;
      letter-spacing: 1px;
    }

    span {
      font-size: 13px;
      color: $muted;
    }
  }

  &__conn {
    display: flex;
    gap: 6px;
    align-items: center;
    padding: 4px 10px;
    font-size: 13px;
    color: $muted;
    border: 1px solid $line;

    i {
      width: 8px;
      height: 8px;
      background: #f59e0b;
      border-radius: 50%;
    }

    &--open i {
      background: #22c55e;
      box-shadow: 0 0 8px #22c55e;
    }

    &--closed i {
      background: #ef4444;
    }
  }

  &__title {
    position: relative;
    height: 100%;
    text-align: center;
    background: linear-gradient(180deg, rgba(28, 86, 180, 0.45), rgba(28, 86, 180, 0.05));
    clip-path: polygon(0 0, 100% 0, 92% 100%, 8% 100%);

    &::before {
      position: absolute;
      top: 0;
      right: 0;
      left: 0;
      height: 2px;
      content: '';
      background: linear-gradient(90deg, transparent, #4fb3ff, transparent);
    }

    h1 {
      margin: 14px 0 2px;
      font-size: 32px;
      font-weight: 700;
      letter-spacing: 4px;
      color: #f2f8ff;
      white-space: nowrap;
      text-shadow: 0 0 18px rgba(79, 179, 255, 0.55);
    }

    p {
      margin: 0;
      font-size: 12px;
      color: #6f93bb;
      letter-spacing: 4px;
      white-space: nowrap;
    }
  }

  // 英文标题比中文长得多，收紧字号和字距，保证一行放得下
  :global(html[lang='en-US']) &__title {
    h1 {
      font-size: 27px;
      letter-spacing: 1px;
    }

    p {
      letter-spacing: 1px;
    }
  }

  &__tools {
    display: flex;
    gap: 8px;
    align-items: center;
    justify-content: flex-end;
  }

  &__interval {
    width: 104px;

    :deep(.el-select__wrapper) {
      min-height: 30px;
      background: rgba(20, 60, 120, 0.35);
      box-shadow: 0 0 0 1px $line inset;
    }
  }
}

.chip {
  position: relative;
  display: inline-flex;
  gap: 5px;
  align-items: center;
  height: 30px;
  padding: 0 10px;
  white-space: nowrap;
  font-size: 13px;
  color: #a9c4e4;
  cursor: pointer;
  background: rgba(20, 60, 120, 0.35);
  border: 1px solid $line;
  transition: all 0.2s;

  &:hover:not(:disabled) {
    color: #eaf4ff;
    border-color: rgba(79, 179, 255, 0.6);
  }

  &:disabled {
    cursor: not-allowed;
    opacity: 0.45;
  }

  &--on {
    color: #fff;
    background: linear-gradient(180deg, #2a7bf0, #1d5fd6);
    border-color: #4fb3ff;
    box-shadow: 0 0 12px rgba(47, 134, 246, 0.5);
  }

  &--warn.chip--on {
    background: linear-gradient(180deg, #ea8a1a, #c96a08);
    border-color: #fbbf24;
    box-shadow: 0 0 12px rgba(245, 158, 11, 0.45);
  }

  &--ai {
    color: #d9ccff;
    border-color: rgba(139, 92, 246, 0.5);

    &:hover {
      background: rgba(139, 92, 246, 0.25);
    }
  }

  &__busy {
    width: 6px;
    height: 6px;
    background: #7cf;
    border-radius: 50%;
    animation: blink 1s infinite;
  }
}

.icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  font-size: 15px;
  color: #a9c4e4;
  cursor: pointer;
  background: rgba(20, 60, 120, 0.35);
  border: 1px solid $line;

  &:hover {
    color: #fff;
    border-color: rgba(79, 179, 255, 0.6);
  }
}

/* ---------------- 布局 ---------------- */
.body {
  display: grid;
  flex: 1;
  grid-template-columns: 450px 1fr 450px;
  gap: 16px;
  min-height: 0;
  padding: 10px 20px 20px;
}

.col {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: 0;
}

.grow {
  flex: 1;
}

.h-status {
  height: 250px;
}

.h-operation {
  height: 170px;
}

.h-top {
  height: 232px;
}

.h-analysis {
  height: 250px;
}

.h-trend {
  height: 236px;
}

.empty {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 100%;
  min-height: 60px;
  font-size: 13px;
  color: #56779c;
}

/* ---------------- 车辆状态 ---------------- */
.status {
  display: grid;
  grid-template-columns: 176px 1fr;
  gap: 14px;
  align-items: center;
  height: 100%;

  &__gauge {
    height: 176px;
  }

  &__list {
    display: flex;
    flex-direction: column;
    gap: 13px;
    padding: 0;
    margin: 0;
    list-style: none;

    li {
      display: flex;
      gap: 8px;
      align-items: center;
      font-size: 14px;
    }

    b {
      width: 44px;
      font-size: 18px;
      color: #eaf4ff;
      text-align: right;
    }
  }

  &__label {
    display: flex;
    flex: none;
    gap: 6px;
    align-items: center;
    width: 64px;
    color: #a9c4e4;

    i {
      width: 6px;
      height: 6px;
      transform: rotate(45deg);
    }
  }
}

/* LED 分段条：每格 5%，点亮时依次亮起 */
.seg {
  display: flex;
  flex: 1;
  gap: 2px;
  height: 10px;

  i {
    flex: 1;
    background: rgba(120, 170, 230, 0.1);
    transform: skewX(-20deg);
    transition:
      background 0.3s,
      box-shadow 0.3s;
  }
}

/* ---------------- 今日运营 ---------------- */
.ops {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  height: 100%;

  &__item {
    --tone: #38bdf8;

    position: relative;
    display: flex;
    gap: 10px;
    align-items: center;
    padding: 0 10px;
    overflow: hidden;
    background: linear-gradient(90deg, color-mix(in srgb, var(--tone) 16%, transparent), transparent);
    border: 1px solid color-mix(in srgb, var(--tone) 22%, transparent);

    &--green {
      --tone: #4ade80;
    }

    &--amber {
      --tone: #fbbf24;
    }

    &--violet {
      --tone: #a78bfa;
    }

    // 扫光
    &::after {
      position: absolute;
      top: 0;
      bottom: 0;
      left: -60%;
      width: 40%;
      content: '';
      background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.08), transparent);
      transform: skewX(-20deg);
      animation: sweep 5s ease-in-out infinite;
    }

    &:nth-child(2)::after {
      animation-delay: 1.2s;
    }

    &:nth-child(3)::after {
      animation-delay: 2.4s;
    }

    &:nth-child(4)::after {
      animation-delay: 3.6s;
    }
  }

  &__text {
    display: flex;
    flex-direction: column;
    min-width: 0;

    > span {
      font-size: 12px;
      color: $muted;
      white-space: nowrap;
    }

    b {
      font-size: 22px;
      font-weight: 700;
      line-height: 1.2;
      color: var(--tone);
      text-shadow: 0 0 10px color-mix(in srgb, var(--tone) 60%, transparent);
    }

    small {
      margin-left: 3px;
      font-size: 12px;
      font-weight: 400;
      color: $muted;
      text-shadow: none;
    }
  }
}

/* 六边形图标，外圈虚线旋转 */
.hex {
  position: relative;
  display: flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  font-size: 18px;
  color: var(--tone);
  background: color-mix(in srgb, var(--tone) 14%, transparent);
  clip-path: polygon(25% 3%, 75% 3%, 100% 50%, 75% 97%, 25% 97%, 0 50%);

  &__ring {
    position: absolute;
    inset: 3px;
    border: 1px dashed color-mix(in srgb, var(--tone) 60%, transparent);
    border-radius: 50%;
    animation: spin 8s linear infinite;
  }
}

/* ---------------- 流光条列表（组织、报警类型） ---------------- */
.flist {
  display: flex;
  flex-direction: column;
  justify-content: space-around;
  height: 100%;
  padding: 0;
  margin: 0;
  list-style: none;

  &__row {
    display: flex;
    gap: 10px;
    align-items: center;
    padding: 4px 6px;
    font-size: 14px;
    border-left: 2px solid transparent;
    transition:
      background 0.4s,
      border-color 0.4s;

    &--spot {
      background: linear-gradient(90deg, rgba(56, 189, 248, 0.16), transparent 80%);
      border-left-color: #38bdf8;

      .flist__name {
        color: #fff;
      }
    }
  }

  &__no {
    font-family: var(--vh-mono);
    font-size: 12px;
    color: #4f7cab;
  }

  &__name {
    flex: none;
    width: 96px;
    overflow: hidden;
    color: #bcd4ee;
    text-overflow: ellipsis;
    white-space: nowrap;
    transition: color 0.4s;
  }

  b {
    min-width: 54px;
    font-family: var(--vh-mono);
    font-size: 15px;
    color: #7dd3fc;
    text-align: right;

    small {
      font-size: 12px;
      color: $muted;
    }
  }

  &--types {
    gap: 2px;

    .flist__row {
      padding: 2px 4px;
      font-size: 13px;
    }

    .flist__name {
      width: 92px;
    }

    b {
      min-width: 36px;
      font-size: 13px;
      color: #fdba74;
    }
  }
}

/* 流光条：外层是总量（暗），内层是实际值（亮，带流动高光） */
.flow {
  flex: 1;
  height: 8px;
  background: rgba(120, 170, 230, 0.08);

  em {
    position: relative;
    display: block;
    height: 100%;
    background: rgba(120, 170, 230, 0.22);
    transition: width 0.8s cubic-bezier(0.22, 1, 0.36, 1);
  }

  i {
    position: relative;
    display: block;
    height: 100%;
    overflow: hidden;
    background: linear-gradient(90deg, #1d64d8, #38bdf8);
    box-shadow: 0 0 8px rgba(56, 189, 248, 0.6);
    transition: width 0.8s cubic-bezier(0.22, 1, 0.36, 1);

    &::after {
      position: absolute;
      inset: 0;
      content: '';
      background: linear-gradient(90deg, transparent 0%, rgba(255, 255, 255, 0.55) 50%, transparent 100%);
      background-size: 40% 100%;
      background-repeat: no-repeat;
      animation: flow 2.4s linear infinite;
    }
  }

  &--warm i {
    background: linear-gradient(90deg, #c2410c, #fbbf24);
    box-shadow: 0 0 8px rgba(251, 146, 60, 0.6);
  }

  &--rank i {
    background: linear-gradient(90deg, #0e7490, #67e8f9);
  }
}

/* ---------------- 里程排行 ---------------- */
.rank {
  display: flex;
  flex-direction: column;
  justify-content: space-around;
  height: 100%;
  padding: 0;
  margin: 0;
  list-style: none;

  &__row {
    display: flex;
    gap: 10px;
    align-items: center;
    padding: 3px 6px;
    font-size: 14px;
    border-left: 2px solid transparent;
    transition:
      background 0.4s,
      border-color 0.4s;

    &--spot {
      background: linear-gradient(90deg, rgba(103, 232, 249, 0.14), transparent 80%);
      border-left-color: #67e8f9;
    }
  }

  &__no {
    width: 22px;
    height: 22px;
    font-family: var(--vh-mono);
    font-size: 12px;
    line-height: 22px;
    color: #cfe0f1;
    text-align: center;
    background: rgba(120, 170, 230, 0.16);
    clip-path: polygon(25% 3%, 75% 3%, 100% 50%, 75% 97%, 25% 97%, 0 50%);

    &--1 {
      background: linear-gradient(135deg, #fde68a, #d97706);
    }

    &--2 {
      background: linear-gradient(135deg, #e2e8f0, #64748b);
    }

    &--3 {
      background: linear-gradient(135deg, #fdba74, #9a3412);
    }
  }

  &__plate {
    width: 92px;
    font-weight: 600;
    color: #eaf4ff;
  }

  b {
    width: 84px;
    font-family: var(--vh-mono);
    color: #67e8f9;
    text-align: right;

    small {
      margin-left: 2px;
      font-size: 11px;
      color: $muted;
    }
  }
}

/* ---------------- 中间 ---------------- */
.center {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
  min-height: 0;
}

.kpis {
  display: grid;
  flex: none;
  grid-template-columns: repeat(5, 1fr);
  gap: 12px;
}

.kpi {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 10px 0 8px;
  background: linear-gradient(180deg, rgba(30, 90, 180, 0.3), rgba(30, 90, 180, 0.06));
  border: 1px solid $line;

  &::before {
    position: absolute;
    top: -1px;
    left: 20%;
    width: 60%;
    height: 2px;
    content: '';
    background: linear-gradient(90deg, transparent, #4fb3ff, transparent);
  }

  > span {
    font-size: 14px;
    color: #a9c4e4;
  }

  b {
    margin-top: 4px;
    font-size: 26px;
    font-weight: 700;
    line-height: 1.3;
    color: #eaf4ff;

    &.green {
      color: #4ade80;
    }

    &.cyan {
      color: #22d3ee;
    }

    &.orange {
      color: #fb923c;
    }

    &.red {
      color: #f87171;
    }

    small {
      margin-left: 4px;
      font-size: 13px;
      font-weight: 400;
      color: $muted;
    }
  }

  em {
    margin-top: 2px;
    font-size: 12px;
    font-style: normal;
    color: #fca5a5;
  }
}

.map {
  position: relative;
  flex: 1;
  min-height: 0;
  overflow: hidden;
  background: #061224;
  border: 1px solid rgba(64, 140, 230, 0.35);

  // 底图压成深蓝夜间色调，车辆和报警更醒目（不用 BaseMap 自带的暗色滤镜）
  :deep(.leaflet-tile-pane) {
    filter: invert(1) hue-rotate(200deg) saturate(0.45) brightness(0.62) contrast(1.15);
  }

  &__frame {
    position: absolute;
    inset: 0;
    z-index: 500;
    pointer-events: none;
    box-shadow: inset 0 0 60px rgba(4, 13, 29, 0.85);
  }

  &__briefing {
    position: absolute;
    right: 16px;
    bottom: 16px;
    left: 16px;
    z-index: 600;
  }
}

.legend {
  position: absolute;
  bottom: 76px;
  left: 16px;
  z-index: 600;
  display: flex;
  gap: 14px;
  padding: 6px 12px;
  font-size: 13px;
  background: rgba(6, 20, 42, 0.85);
  border: 1px solid $line;

  span {
    display: flex;
    gap: 6px;
    align-items: center;
  }

  i {
    width: 8px;
    height: 8px;
    border-radius: 50%;
  }
}

.vsearch {
  position: absolute;
  top: 16px;
  left: 16px;
  z-index: 640;
  width: 280px;

  &__box {
    display: flex;
    gap: 8px;
    align-items: center;
    height: 38px;
    padding: 0 10px;
    color: $muted;
    background: rgba(6, 20, 42, 0.92);
    border: 1px solid rgba(64, 140, 230, 0.45);

    &:focus-within {
      border-color: rgba(90, 170, 255, 0.85);
      box-shadow: 0 0 10px rgba(47, 134, 246, 0.35);
    }

    input {
      flex: 1;
      min-width: 0;
      font-size: 14px;
      color: #eaf4ff;
      background: none;
      border: 0;
      outline: none;

      &::placeholder {
        color: $muted;
      }
    }

    button {
      color: $muted;
      cursor: pointer;
      background: none;
      border: 0;
    }
  }

  &__list {
    max-height: 320px;
    padding: 4px 0;
    margin: 2px 0 0;
    overflow-y: auto;
    list-style: none;
    background: rgba(6, 20, 42, 0.96);
    border: 1px solid rgba(64, 140, 230, 0.45);
    box-shadow: 0 6px 24px rgba(0, 0, 0, 0.4);

    li {
      display: flex;
      gap: 8px;
      align-items: center;
      padding: 7px 12px;
      font-size: 13px;
      color: #eaf4ff;
      cursor: pointer;

      &.active {
        background: rgba(47, 134, 246, 0.28);
      }

      &.empty {
        color: $muted;
        cursor: default;
      }

      i {
        flex: none;
        width: 8px;
        height: 8px;
        border-radius: 50%;
      }

      span {
        overflow: hidden;
        color: $muted;
        text-overflow: ellipsis;
        white-space: nowrap;
      }

      em {
        margin-left: auto;
        font-size: 12px;
        font-style: normal;
        color: $muted;
      }
    }
  }
}

.vcard {
  position: absolute;
  top: 64px;
  left: 16px;
  z-index: 600;
  width: 280px;
  background: rgba(6, 20, 42, 0.92);
  border: 1px solid rgba(64, 140, 230, 0.45);
  box-shadow: 0 6px 24px rgba(0, 0, 0, 0.4);

  header {
    display: flex;
    gap: 10px;
    align-items: center;
    padding: 10px 12px;
    background: rgba(30, 90, 180, 0.3);

    b {
      font-size: 17px;
      color: #fff;
    }

    em {
      font-size: 13px;
      font-style: normal;
    }

    button {
      margin-left: auto;
      color: $muted;
      cursor: pointer;
      background: none;
      border: 0;
    }
  }

  dl {
    display: grid;
    grid-template-columns: 72px 1fr;
    gap: 8px 6px;
    padding: 12px;
    margin: 0;
    font-size: 13px;
  }

  dt {
    color: $muted;
  }

  dd {
    margin: 0;
    color: #eaf4ff;
  }
}

.vcard__actions {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 6px;
  padding: 0 12px 12px;

  button {
    display: inline-flex;
    gap: 4px;
    align-items: center;
    justify-content: center;
    height: 28px;
    font-size: 12px;
    color: #cfe6ff;
    cursor: pointer;
    background: rgba(47, 134, 246, 0.16);
    border: 1px solid rgba(79, 179, 255, 0.4);
    transition: all 0.2s;

    &:hover {
      color: #fff;
      background: rgba(47, 134, 246, 0.4);
      box-shadow: 0 0 8px rgba(47, 134, 246, 0.5);
    }

    &.ai {
      color: #ddd6fe;
      background: rgba(139, 92, 246, 0.18);
      border-color: rgba(167, 139, 250, 0.5);

      &:hover {
        background: rgba(139, 92, 246, 0.45);
        box-shadow: 0 0 8px rgba(139, 92, 246, 0.5);
      }
    }
  }
}

.map__video {
  position: absolute;
  top: 16px;
  left: 312px;
  z-index: 620;
  width: 620px;
  height: 450px;
}

.map__command {
  position: absolute;
  top: 16px;
  right: 16px;
  z-index: 630;
  width: 560px;
  height: 420px;
}

.tbar {
  position: absolute;
  right: 16px;
  bottom: 124px;
  z-index: 600;
  display: flex;
  gap: 12px;
  align-items: center;
  height: 40px;
  padding: 0 8px 0 12px;
  font-size: 13px;
  color: #a9c4e4;
  background: rgba(6, 20, 42, 0.92);
  border: 1px solid rgba(64, 140, 230, 0.45);
  box-shadow: 0 0 16px rgba(20, 90, 200, 0.3);

  b {
    color: #fff;
  }

  em {
    font-family: var(--vh-mono);
    font-size: 15px;
    font-style: normal;
    color: #67e8f9;
  }

  &__icon {
    color: #38bdf8;
  }

  &__label {
    color: #7f9fc4;
  }

  &__ranges {
    display: flex;

    button {
      height: 24px;
      padding: 0 8px;
      font-size: 12px;
      color: #8fb0d3;
      cursor: pointer;
      background: transparent;
      border: 1px solid rgba(64, 140, 230, 0.3);

      & + button {
        border-left: 0;
      }

      &.on {
        color: #fff;
        background: rgba(47, 134, 246, 0.5);
      }
    }
  }

  &__legend {
    display: flex;
    gap: 4px;
    align-items: center;
    font-size: 12px;

    i {
      width: 18px;
      height: 4px;
      margin-left: 4px;
    }
  }

  &__muted {
    color: #56779c;
  }

  &__close {
    display: inline-flex;
    padding: 4px;
    color: #7f9fc4;
    cursor: pointer;
    background: none;
    border: 0;
  }
}

.toast {
  position: absolute;
  top: 16px;
  right: 16px;
  z-index: 650;
  width: 340px;
  background: rgba(30, 10, 14, 0.92);
  border: 1px solid rgba(248, 113, 113, 0.55);
  box-shadow: 0 0 24px rgba(239, 68, 68, 0.35);

  &--l2 {
    background: rgba(30, 24, 8, 0.92);
    border-color: rgba(251, 191, 36, 0.55);
    box-shadow: 0 0 24px rgba(245, 158, 11, 0.3);
  }

  &__head {
    display: flex;
    gap: 8px;
    align-items: center;
    padding: 8px 12px;
    font-size: 14px;
    font-weight: 600;
    color: #fecaca;
    border-bottom: 1px solid rgba(248, 113, 113, 0.25);

    i {
      width: 8px;
      height: 8px;
      background: #ef4444;
      border-radius: 50%;
      animation: blink 0.8s infinite;
    }

    span {
      margin-left: auto;
      font-family: var(--vh-mono);
      font-weight: 400;
      color: $muted;
    }

    button {
      color: $muted;
      cursor: pointer;
      background: none;
      border: 0;
    }
  }

  &__body {
    display: flex;
    gap: 10px;
    align-items: center;
    padding: 12px 12px 6px;
    font-size: 15px;

    b {
      font-size: 18px;
      color: #fff;
    }
  }

  &__advice {
    display: flex;
    gap: 6px;
    padding: 0 12px;
    margin: 4px 0;
    font-size: 13px;
    line-height: 1.6;
    color: #a5d8ff;
  }

  &__actions {
    display: flex;
    gap: 8px;
    justify-content: flex-end;
    padding: 8px 12px 12px;

    button {
      display: inline-flex;
      gap: 4px;
      align-items: center;
      height: 28px;
      padding: 0 12px;
      font-size: 13px;
      color: #cfe0f1;
      cursor: pointer;
      background: rgba(120, 170, 230, 0.12);
      border: 1px solid rgba(120, 170, 230, 0.35);

      &.primary {
        color: #fff;
        background: linear-gradient(180deg, #2a7bf0, #1d5fd6);
        border-color: #4fb3ff;
      }
    }
  }
}

/* ---------------- 右栏 ---------------- */
.tabs {
  display: flex;

  button {
    display: inline-flex;
    gap: 4px;
    align-items: center;
    height: 24px;
    padding: 0 10px;
    font-size: 12px;
    color: $muted;
    cursor: pointer;
    background: transparent;
    border: 1px solid $line;

    & + button {
      border-left: 0;
    }

    &.on {
      color: #fff;
      background: rgba(47, 134, 246, 0.45);
      border-color: rgba(79, 179, 255, 0.6);
    }

    em {
      min-width: 16px;
      padding: 0 4px;
      font-size: 11px;
      font-style: normal;
      line-height: 16px;
      color: #fff;
      background: #dc2626;
      border-radius: 8px;

      &.blue {
        background: #2563eb;
      }
    }
  }
}

.alist {
  height: 100%;
  margin: -4px -6px;
  overflow: auto;
  scrollbar-width: thin;

  &__row {
    display: flex;
    gap: 10px;
    align-items: center;
    height: 38px;
    padding: 0 8px;
    font-size: 14px;
    cursor: pointer;
    border-bottom: 1px dashed rgba(64, 140, 230, 0.14);

    &:hover {
      background: rgba(47, 134, 246, 0.12);
    }

    &--done {
      opacity: 0.55;
    }
  }

  &__time {
    font-family: var(--vh-mono);
    font-size: 13px;
    color: $muted;
  }

  &__plate {
    flex: none;
    width: 90px;
    font-weight: 600;
    color: #eaf4ff;
  }

  &__type {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__state {
    flex: none;
    font-size: 12px;
    color: #64748b;

    &--todo {
      color: #f87171;
    }
  }

  &__ai {
    flex: none;
    height: 22px;
    padding: 0 8px;
    font-size: 12px;
    color: #c4b5fd;
    cursor: pointer;
    background: rgba(139, 92, 246, 0.16);
    border: 1px solid rgba(139, 92, 246, 0.5);

    &.ready {
      color: #fff;
      background: rgba(139, 92, 246, 0.55);
    }

    &:hover {
      background: rgba(139, 92, 246, 0.4);
    }
  }
}

.lv {
  flex: none;
  width: 4px;
  height: 18px;
}

.duty-off {
  display: flex;
  flex-direction: column;
  gap: 12px;
  align-items: center;
  padding: 36px 20px;
  font-size: 13px;
  line-height: 1.7;
  color: $muted;
  text-align: center;

  p {
    margin: 0;
  }
}

.drec {
  padding: 10px 8px;
  cursor: pointer;
  border-bottom: 1px dashed rgba(64, 140, 230, 0.14);

  &:hover {
    background: rgba(47, 134, 246, 0.1);
  }

  &__head {
    display: flex;
    gap: 8px;
    align-items: center;
    font-size: 14px;

    b {
      color: #eaf4ff;
    }

    time {
      margin-left: auto;
      font-family: var(--vh-mono);
      font-size: 12px;
      color: $muted;
    }
  }

  &__tag {
    padding: 0 6px;
    font-size: 12px;
    line-height: 18px;
    color: #c4b5fd;
    border: 1px solid rgba(139, 92, 246, 0.5);

    &--auto {
      color: #86efac;
      border-color: rgba(34, 197, 94, 0.5);
    }

    &--failed {
      color: #fca5a5;
      border-color: rgba(239, 68, 68, 0.5);
    }
  }

  p {
    margin: 6px 0;
    font-size: 13px;
    line-height: 1.6;
    color: #a9c4e4;
  }

  &__foot {
    display: flex;
    gap: 10px;
    align-items: center;
    font-size: 12px;
    color: $muted;

    .err {
      color: #fca5a5;
    }

    button {
      margin-left: auto;
      height: 22px;
      padding: 0 8px;
      font-size: 12px;
      color: #c4b5fd;
      cursor: pointer;
      background: rgba(139, 92, 246, 0.16);
      border: 1px solid rgba(139, 92, 246, 0.5);
    }
  }
}

.analysis {
  display: grid;
  grid-template-columns: 158px 1fr;
  gap: 12px;
  height: 100%;

  &__rings {
    align-self: center;
    height: 158px;
  }

  &__side {
    display: flex;
    flex-direction: column;
    gap: 6px;
    min-width: 0;
  }
}

.lvchips {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 4px;

  span {
    display: flex;
    flex-direction: column;
    align-items: center;
    padding: 3px 0;
    font-size: 12px;
    color: #a9c4e4;
    background: color-mix(in srgb, var(--c) 12%, transparent);
    border-top: 2px solid var(--c);

    i {
      display: none;
    }

    b {
      font-family: var(--vh-mono);
      font-size: 14px;
      color: var(--c);
    }
  }
}

/* ---------------- 动画 ---------------- */
@keyframes flow {
  from {
    background-position: -40% 0;
  }

  to {
    background-position: 140% 0;
  }
}

@keyframes sweep {
  0%,
  60% {
    left: -60%;
  }

  100% {
    left: 130%;
  }
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.row-enter-active {
  transition: all 0.4s;
}

.row-enter-from {
  background: rgba(239, 68, 68, 0.3);
  opacity: 0;
  transform: translateX(16px);
}

.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.2s;
}

.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

.slide-enter-active,
.slide-leave-active {
  transition: all 0.3s;
}

.slide-enter-from,
.slide-leave-to {
  opacity: 0;
  transform: translateX(30px);
}

@keyframes blink {
  50% {
    opacity: 0.25;
  }
}
</style>

<style lang="scss">
/* 报警脉冲光圈（Leaflet 标记在组件作用域外） */
.screen-pulse {
  pointer-events: none;

  i {
    position: absolute;
    inset: 0;
    border: 2px solid var(--pulse);
    border-radius: 50%;
    opacity: 0;
    animation: screen-pulse 2s ease-out infinite;

    &:nth-child(2) {
      animation-delay: 1s;
    }
  }

  &--l1 {
    --pulse: #60a5fa;
  }

  &--l2 {
    --pulse: #fbbf24;
  }

  &--l3 {
    --pulse: #f97316;
  }

  &--l4 {
    --pulse: #ef4444;
  }
}

@keyframes screen-pulse {
  0% {
    opacity: 0.9;
    transform: scale(0.25);
  }

  100% {
    opacity: 0;
    transform: scale(1);
  }
}

.screen-popper.el-popper {
  background: #0a1a33;
  border-color: rgba(64, 140, 230, 0.35);
}
</style>
