<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import L from 'leaflet'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { trackApi } from '@/api/track'
import { vehicleApi } from '@/api/ledger'
import type { Id } from '@/types/common'
import type { TrackResult, TrackStop } from '@/types/track'
import BaseMap from '@/components/map/BaseMap.vue'
import type { MapContext } from '@/components/map/context'
import EChart from '@/components/chart/EChart.vue'
import type { ChartOption } from '@/components/chart/echarts'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import { useTrackPlayer } from '@/composables/useTrackPlayer'
import { STATUS_COLORS, statusKey } from '@/composables/useVehicleColors'
import { usePermission } from '@/composables/usePermission'
import { useRealtimeStore } from '@/stores/realtime'
import { useOrgStore } from '@/stores/org'
import { useAppStore } from '@/stores/app'
import type { VideoMode } from '@/types/screen'
import ScreenVideoWindow from '@/components/screen/ScreenVideoWindow.vue'
import ScreenCommandPanel from '@/components/screen/ScreenCommandPanel.vue'
import { vehicleSvg } from '@/components/map/vehicleIcons'
import { formatDuration, formatNumber, formatTime } from '@/utils/format'
import { alarmBitNames } from '@/utils/jt808'
import { isGap, NORMAL_GRADIENT, OVER_GRADIENT, SPEED_COLORS, speedColor } from '@/utils/speedColor'
import { rangeShortcuts, todayRange } from '@/utils/dates'

const SPEEDS = [1, 10, 30, 60, 120, 300, 600]

const route = useRoute()
const { t, locale } = useI18n()
const vehicleId = ref<Id>()
const range = ref<[Date, Date]>(todayRange())
const simplify = ref(true)
const filterDrift = ref(true)
const overspeed = ref(80)
const loading = ref(false)
const result = shallowRef<TrackResult>()
const player = useTrackPlayer()

let ctx: MapContext | undefined
const group = L.featureGroup()
/** 回放的车用这辆车自己的车标，车头跟着方向转 */
const vehicleIcon = ref<string | null>(null)
const moverIcon = (deg: number) =>
  L.divIcon({
    className: 'track-arrow',
    html: vehicleSvg(vehicleIcon.value, STATUS_COLORS.driving, 32, deg),
    iconSize: [32, 32],
    iconAnchor: [16, 16],
  })
const mover = L.marker([0, 0], { icon: moverIcon(0), zIndexOffset: 1000 })
const plateNo = ref('')
watch(vehicleId, async (id) => {
  vehicleIcon.value = null
  plateNo.value = ''
  closeVehicleCard()
  if (!id) return
  const v = await vehicleApi.get(id).catch(() => undefined)
  vehicleIcon.value = v?.icon ?? null
  plateNo.value = v?.plateNo ?? ''
})

// ---------------- 点回放中的车：和大屏一样看视频、对讲、下发指令 ----------------

const router = useRouter()
const realtime = useRealtimeStore()
const org = useOrgStore()
const app = useAppStore()
const { can } = usePermission()
const cardOpen = ref(false)
const video = reactive({ visible: false, mode: 'live' as VideoMode, talk: false })
const commandVisible = ref(false)

/** 车辆当前的实时状态（不在线或还没有位置时为空）；实时数据原地更新，按版本号拷贝一份 */
const live = computed(() => {
  void realtime.version
  const v = vehicleId.value ? realtime.vehicles.get(vehicleId.value) : undefined
  return v ? { ...v } : undefined
})

mover.on('click', () => (cardOpen.value = true))
mover.bindTooltip(() => t('track.vehicleTip'), { direction: 'top', offset: [0, -14] })

function openVideo(mode: VideoMode, talk = false) {
  Object.assign(video, { visible: true, mode, talk })
}

function closeVehicleCard() {
  cardOpen.value = false
  video.visible = false
  commandVisible.value = false
}

/** 交给 AI 助手：预填「给 XX 下发指令：」，用户补一句话即可 */
function askAi() {
  app.aiDraft = t('screen.vehicle.aiDraft', { plate: plateNo.value })
  app.aiDrawerOpen = true
}

function toMonitor() {
  if (vehicleId.value) void router.push({ name: 'monitor', query: { vehicleId: vehicleId.value } })
}

onMounted(() => void realtime.acquire())
onBeforeUnmount(() => realtime.release())

function onMapReady(c: MapContext) {
  ctx = c
  group.addTo(c.map)
  if (result.value) draw()
}

async function query() {
  if (!vehicleId.value) {
    ElMessage.warning(t('track.pickVehicle'))
    return
  }
  loading.value = true
  try {
    const r = await trackApi.query({
      vehicleId: vehicleId.value,
      from: dayjs(range.value[0]).toISOString(),
      to: dayjs(range.value[1]).toISOString(),
      simplify: simplify.value ? 5 : undefined,
      filterDrift: filterDrift.value,
    })
    result.value = r
    player.load(r.points)
    if (!r.points.length) ElMessage.info(t('track.noTrack'))
    if (r.truncated) ElMessage.warning(t('track.truncated'))
    draw()
  } finally {
    loading.value = false
  }
}

/**
 * 画轨迹：每段按两端平均车速取色（见 utils/speedColor），相邻同色的段合并成一条折线；
 * 数据缺失的段画灰色虚线。停留点、起终点打标记。
 */
function draw() {
  group.clearLayers()
  const r = result.value
  if (!ctx || !r?.points.length) return
  const c = ctx
  const pts = r.points
  const lls = pts.map((p) => c.toLatLng(p))
  const limit = overspeed.value
  let seg: L.LatLng[] = [lls[0]!]
  let style = ''
  const flush = () => {
    if (seg.length < 2) return
    const options: L.PolylineOptions =
      style === 'gap'
        ? { color: SPEED_COLORS.gap, weight: 3, opacity: 0.9, dashArray: '6 8' }
        : { color: style, weight: 5, opacity: 0.92, lineCap: 'round', lineJoin: 'round' }
    L.polyline(seg, options).addTo(group)
  }
  for (let i = 1; i < pts.length; i++) {
    const a = pts[i - 1]!
    const b = pts[i]!
    const next = isGap(a, b) ? 'gap' : speedColor((a.speed + b.speed) / 2, limit)
    if (next !== style) {
      flush()
      seg = [lls[i - 1]!]
      style = next
    }
    seg.push(lls[i]!)
  }
  flush()
  r.stops.forEach((s) => {
    L.circleMarker(c.toLatLng(s), {
      radius: 7,
      color: '#fff',
      weight: 2,
      fillColor: '#f59e0b',
      fillOpacity: 1,
    })
      .bindTooltip(
        `${t('track.stopTip', { duration: formatDuration(s.seconds) })}<br>${formatTime(s.start, 'HH:mm')} ~ ${formatTime(s.end, 'HH:mm')}`,
      )
      .addTo(group)
  })
  const endpoint = (ll: L.LatLng, text: string, color: string) =>
    L.marker(ll, {
      icon: L.divIcon({
        className: 'track-endpoint',
        html: `<span style="background:${color}">${text}</span>`,
        iconSize: [22, 22],
        iconAnchor: [11, 11],
      }),
    }).addTo(group)
  endpoint(lls[0]!, t('track.startMark'), '#16a34a')
  endpoint(lls[lls.length - 1]!, t('track.endMark'), '#dc2626')
  mover.setLatLng(lls[0]!).addTo(group)
  c.map.fitBounds(L.latLngBounds(lls), { padding: [40, 40] })
}

watch(overspeed, () => draw())
// 切换语言：标记和提示文字重画
watch(locale, () => draw())

// 播放：移动箭头，超出视野时跟随
watch(
  () => player.frame.value,
  (f) => {
    if (!f || !ctx) return
    const ll = ctx.toLatLng(f)
    mover.setLatLng(ll)
    mover.setIcon(moverIcon(f.direction))
    if (player.playing.value && !ctx.map.getBounds().pad(-0.15).contains(ll))
      ctx.map.panTo(ll, { animate: false })
  },
)

const current = computed(() => {
  const f = player.frame.value
  return f ? result.value?.points[f.index] : undefined
})

function locateStop(s: TrackStop) {
  if (!ctx) return
  ctx.map.setView(ctx.toLatLng(s), 16)
  player.seek(Date.parse(s.start))
}

// ---------------- 速度曲线 ----------------

const chartOption = computed<ChartOption>(() => {
  const r = result.value
  const data = r?.points.map((p) => [Date.parse(p.t), p.speed]) ?? []
  return {
    animation: false,
    grid: { left: 44, right: 16, top: 16, bottom: 26 },
    tooltip: { trigger: 'axis', valueFormatter: (v: unknown) => `${Number(v).toFixed(1)} km/h` },
    xAxis: { type: 'time' },
    yAxis: { type: 'value', name: 'km/h', splitNumber: 3 },
    series: [
      {
        type: 'line',
        data,
        showSymbol: false,
        lineStyle: { width: 1.5 },
        areaStyle: { opacity: 0.12 },
        markLine: {
          symbol: 'none',
          silent: true,
          data: [
            {
              yAxis: overspeed.value,
              lineStyle: { color: '#dc2626', type: 'dashed' },
              label: { formatter: t('track.overLine') },
            },
          ],
        },
        markArea: {
          silent: true,
          itemStyle: { color: 'rgba(245, 158, 11, 0.12)' },
          data: r?.stops.map((s) => [{ xAxis: Date.parse(s.start) }, { xAxis: Date.parse(s.end) }]) ?? [],
        },
      },
    ],
  }
})

const chartRef = ref<InstanceType<typeof EChart>>()
let cursorTimer: ReturnType<typeof setTimeout> | undefined
// 当前播放位置在速度曲线上的竖线（节流，避免每帧重绘图表）
watch(
  () => player.current.value,
  (cursor) => {
    if (cursorTimer) return
    cursorTimer = setTimeout(() => {
      cursorTimer = undefined
      chartRef.value?.chart?.setOption({
        series: [
          {
            markLine: {
              data: [
                {
                  yAxis: overspeed.value,
                  lineStyle: { color: '#dc2626', type: 'dashed' },
                  label: { formatter: t('track.overLine') },
                },
                { xAxis: cursor, lineStyle: { color: '#1f6feb' }, label: { show: false } },
              ],
            },
          },
        ],
      })
    }, 200)
  },
)

function onChartClick(params: unknown) {
  const value = (params as { value?: [number, number] }).value
  if (value) player.seek(value[0])
}

/** 从别的页面跳过来（报警详情的「轨迹回放」）：带车辆和时间段，自动查询 */
function applyQuery() {
  const { vehicleId: id, start, end } = route.query
  const from = typeof start === 'string' ? dayjs(start) : null
  const to = typeof end === 'string' ? dayjs(end) : null
  const rangeChanged =
    !!from?.isValid() &&
    !!to?.isValid() &&
    (from.valueOf() !== range.value[0].getTime() || to.valueOf() !== range.value[1].getTime())
  if (rangeChanged) range.value = [from!.toDate(), to!.toDate()]
  if (typeof id === 'string' && id && (id !== vehicleId.value || rangeChanged)) {
    vehicleId.value = id
    void query()
  }
}
applyQuery()
onActivated(applyQuery)
</script>

<template>
  <div class="track">
    <div class="track__bar vh-card">
      <div class="vh-query">
        <VehicleSelect v-model="vehicleId" style="width: 180px" />
        <el-date-picker
          v-model="range"
          type="datetimerange"
          :shortcuts="rangeShortcuts"
          :range-separator="t('track.rangeTo')"
          :start-placeholder="t('alarm.list.rangeStart')"
          :end-placeholder="t('alarm.list.rangeEnd')"
          :clearable="false"
          style="width: 360px"
        />
        <el-checkbox v-model="simplify">{{ t('track.simplify') }}</el-checkbox>
        <el-checkbox v-model="filterDrift">{{ t('track.filterDrift') }}</el-checkbox>
        <span class="muted">{{ t('track.overspeedThreshold') }}</span>
        <el-input-number
          v-model="overspeed"
          :min="10"
          :max="200"
          :step="10"
          size="small"
          style="width: 110px"
        />
        <el-button type="primary" :loading="loading" @click="query">
          <el-icon><Search /></el-icon>
          {{ t('common.action.search') }}
        </el-button>
      </div>
    </div>

    <div class="track__body">
      <section class="track__map">
        <BaseMap @ready="onMapReady" />
        <div v-if="result?.points.length" class="track__legend">
          <span>
            <i class="track__legend-dot" :style="{ background: SPEED_COLORS.stop }" />
            {{ t('trackColor.stop') }}
          </span>
          <span>
            <i class="track__legend-bar" :style="{ background: NORMAL_GRADIENT }" />
            {{ t('trackColor.normal') }}
          </span>
          <span>
            <i class="track__legend-bar" :style="{ background: OVER_GRADIENT }" />
            {{ t('trackColor.over', { limit: overspeed }) }}
          </span>
          <span>
            <i class="track__legend-gap" />
            {{ t('trackColor.gap') }}
          </span>
        </div>
        <div v-if="current" class="track__cursor">
          <div>
            <b>{{ formatTime(player.frame.value?.time) }}</b>
          </div>
          <div>
            {{ t('track.cursor', { speed: current.speed.toFixed(1), dir: current.direction }) }}
          </div>
          <div v-if="alarmBitNames(current.alarmFlags).length" class="track__alarm">
            {{ alarmBitNames(current.alarmFlags).join(t('track.sepDot')) }}
          </div>
        </div>

        <transition name="el-fade-in">
          <div v-if="cardOpen && vehicleId" class="track__card">
            <div class="track__card-head">
              <b>{{ plateNo || '—' }}</b>
              <span v-if="live" :style="{ color: STATUS_COLORS[statusKey(live)] }">
                {{ t(`screen.status.${statusKey(live)}`) }}
              </span>
              <span class="flex-1" />
              <el-button text size="small" @click="closeVehicleCard">
                <el-icon><Close /></el-icon>
              </el-button>
            </div>
            <dl>
              <dt>{{ t('screen.vehicle.speed') }}</dt>
              <dd>{{ live ? `${formatNumber(live.speed ?? 0, 0)} km/h` : '—' }}</dd>
              <dt>{{ t('screen.vehicle.org') }}</dt>
              <dd>{{ live ? org.nameOf(live.orgId) : '—' }}</dd>
              <dt>{{ t('screen.vehicle.driver') }}</dt>
              <dd>{{ live?.driverName || '—' }}</dd>
              <dt>{{ t('screen.vehicle.located') }}</dt>
              <dd>{{ live?.locatedAt ? formatTime(live.locatedAt, 'MM-DD HH:mm:ss') : '—' }}</dd>
            </dl>
            <div class="track__card-actions">
              <el-button v-if="can('video:live')" size="small" @click="openVideo('live')">
                <el-icon><VideoCamera /></el-icon>
                {{ t('screen.vehicle.live') }}
              </el-button>
              <el-button v-if="can('video:playback')" size="small" @click="openVideo('playback')">
                <el-icon><VideoPlay /></el-icon>
                {{ t('screen.vehicle.playback') }}
              </el-button>
              <el-button v-if="can('video:talk')" size="small" @click="openVideo('live', true)">
                <el-icon><Microphone /></el-icon>
                {{ t('screen.vehicle.talk') }}
              </el-button>
              <el-button
                v-if="can('command:send')"
                size="small"
                type="primary"
                plain
                @click="commandVisible = true"
              >
                <el-icon><Promotion /></el-icon>
                {{ t('screen.vehicle.command') }}
              </el-button>
              <el-button v-if="can('monitor:view')" size="small" @click="toMonitor">
                <el-icon><Location /></el-icon>
                {{ t('track.toMonitor') }}
              </el-button>
            </div>
          </div>
        </transition>

        <ScreenVideoWindow
          v-if="video.visible && vehicleId"
          v-model:mode="video.mode"
          class="track__video"
          :vehicle-id="vehicleId"
          :plate-no="plateNo"
          :auto-talk="video.talk"
          @close="video.visible = false"
        />
        <ScreenCommandPanel
          v-if="commandVisible && vehicleId"
          class="track__command"
          :vehicle-id="vehicleId"
          :plate-no="plateNo"
          @close="commandVisible = false"
          @ask-ai="askAi"
        />
      </section>
      <aside class="track__side">
        <el-descriptions :column="2" size="small" border :title="t('track.stats')">
          <el-descriptions-item :label="t('track.mileage')">
            {{ formatNumber(result?.stats.distanceKm, 2) }} km
          </el-descriptions-item>
          <el-descriptions-item :label="t('track.meterMileage')">
            {{ formatNumber(result?.stats.meterKm, 2) }} km
          </el-descriptions-item>
          <el-descriptions-item :label="t('track.maxSpeed')">
            {{ formatNumber(result?.stats.maxSpeed) }} km/h
          </el-descriptions-item>
          <el-descriptions-item :label="t('track.avgSpeed')">
            {{ formatNumber(result?.stats.avgSpeed) }} km/h
          </el-descriptions-item>
          <el-descriptions-item :label="t('track.duration')">
            {{ formatDuration(result?.stats.durationSeconds) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('track.points')">
            {{ result?.stats.pointCount ?? '—' }} / {{ result?.stats.rawCount ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('track.drift')">
            {{ result?.stats.driftCount ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('track.stopsCount')">
            {{ result ? t('track.times', { n: result.stops.length }) : '—' }}
          </el-descriptions-item>
        </el-descriptions>
        <div class="track__stops-title">{{ t('track.stopsTitle') }}</div>
        <el-table
          :data="result?.stops ?? []"
          size="small"
          height="100%"
          class="track__stops"
          @row-click="locateStop"
        >
          <el-table-column :label="t('track.stopStart')" width="90">
            <template #default="{ row }">{{ formatTime(row.start, 'MM-DD HH:mm') }}</template>
          </el-table-column>
          <el-table-column :label="t('track.duration')">
            <template #default="{ row }">{{ formatDuration(row.seconds) }}</template>
          </el-table-column>
          <el-table-column label="ACC" width="56">
            <template #default="{ row }">
              {{ row.accOn ? t('common.state.on') : t('common.state.off') }}
            </template>
          </el-table-column>
        </el-table>
      </aside>
    </div>

    <div class="track__player vh-card">
      <div class="track__controls">
        <el-button
          v-if="!player.playing.value"
          type="primary"
          circle
          :disabled="!result?.points.length"
          @click="player.play()"
        >
          <el-icon><VideoPlay /></el-icon>
        </el-button>
        <el-button v-else type="primary" circle @click="player.pause()">
          <el-icon><VideoPause /></el-icon>
        </el-button>
        <el-select v-model="player.speed.value" size="small" style="width: 92px">
          <el-option v-for="s in SPEEDS" :key="s" :label="t('track.speedX', { n: s })" :value="s" />
        </el-select>
        <el-slider
          v-model="player.progress.value"
          :max="Math.max(1, player.total.value)"
          :step="1"
          :show-tooltip="true"
          :format-tooltip="(v: number) => formatTime(player.start.value + v * 1000, 'HH:mm:ss')"
          :disabled="!result?.points.length"
          class="track__slider"
        />
        <span class="muted mono">{{ formatTime(player.frame.value?.time, 'HH:mm:ss') }}</span>
      </div>
      <div class="track__chart">
        <EChart ref="chartRef" :option="chartOption" @click="onChartClick" />
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.track {
  display: flex;
  flex-direction: column;
  gap: 10px;
  height: 100%;
  padding: 10px;

  &__bar {
    padding: 10px 12px;
  }

  &__body {
    display: flex;
    flex: 1;
    gap: 10px;
    min-height: 0;
  }

  &__map {
    position: relative;
    flex: 1;
    overflow: hidden;
    border: 1px solid var(--vh-border);
    border-radius: 6px;
  }

  &__cursor {
    position: absolute;
    top: 10px;
    left: 54px;
    z-index: 500;
    padding: 8px 12px;
    font-size: 12.5px;
    line-height: 1.7;
    background: var(--el-bg-color-overlay);
    border: 1px solid var(--vh-border);
    border-radius: 4px;
  }

  &__alarm {
    color: var(--el-color-danger);
  }

  &__card {
    position: absolute;
    top: 10px;
    right: 10px;
    z-index: 600;
    width: 280px;
    font-size: 13px;
    background: var(--el-bg-color-overlay);
    border: 1px solid var(--vh-border);
    border-radius: 6px;
    box-shadow: var(--el-box-shadow-light);

    dl {
      display: grid;
      grid-template-columns: 72px 1fr;
      gap: 6px;
      padding: 10px 12px;
      margin: 0;
    }

    dt {
      color: var(--el-text-color-secondary);
    }

    dd {
      margin: 0;
    }
  }

  &__card-head {
    display: flex;
    gap: 10px;
    align-items: center;
    padding: 8px 8px 8px 12px;
    border-bottom: 1px solid var(--vh-border);

    b {
      font-size: 15px;
    }
  }

  &__card-actions {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    padding: 0 12px 12px;

    .el-button + .el-button {
      margin-left: 0;
    }
  }

  &__video {
    position: absolute;
    top: 10px;
    left: 54px;
    z-index: 620;
    width: 620px;
    max-width: calc(100% - 360px);
    height: 450px;
    max-height: calc(100% - 20px);
  }

  &__command {
    position: absolute;
    top: 10px;
    right: 300px;
    z-index: 630;
    width: 560px;
    max-width: calc(100% - 320px);
    height: 420px;
    max-height: calc(100% - 20px);
  }

  &__legend {
    position: absolute;
    bottom: 10px;
    left: 10px;
    z-index: 500;
    display: flex;
    flex-wrap: wrap;
    gap: 4px 14px;
    align-items: center;
    max-width: calc(100% - 120px);
    padding: 6px 10px;
    font-size: 12px;
    background: var(--el-bg-color-overlay);
    border: 1px solid var(--vh-border);
    border-radius: 4px;

    span {
      display: inline-flex;
      gap: 6px;
      align-items: center;
      white-space: nowrap;
    }
  }

  &__legend-dot {
    width: 10px;
    height: 10px;
    border-radius: 50%;
  }

  &__legend-bar {
    width: 36px;
    height: 5px;
    border-radius: 3px;
  }

  &__legend-gap {
    width: 30px;
    border-top: 3px dashed #94a3b8;
  }

  &__side {
    display: flex;
    flex: none;
    flex-direction: column;
    width: 320px;
    padding: 12px;
    background: var(--vh-panel-bg);
    border: 1px solid var(--vh-border);
    border-radius: 6px;
  }

  &__stops-title {
    margin: 12px 0 6px;
    font-weight: 600;
  }

  &__stops {
    flex: 1;
    min-height: 0;
    cursor: pointer;
  }

  &__player {
    flex: none;
    padding: 8px 12px;
  }

  &__controls {
    display: flex;
    gap: 12px;
    align-items: center;
  }

  &__slider {
    flex: 1;
  }

  &__chart {
    height: 150px;
  }
}

:global(.track-arrow) {
  background: none;
  border: none;
}

:global(.track-endpoint span) {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  font-size: 12px;
  color: #fff;
  border: 2px solid #fff;
  border-radius: 50%;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.3);
}
</style>
