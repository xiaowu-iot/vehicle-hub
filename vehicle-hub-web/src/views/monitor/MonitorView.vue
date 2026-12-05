<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { useRealtimeStore } from '@/stores/realtime'
import type { Id } from '@/types/common'
import type { QuickAction, VehicleStatus } from '@/types/monitor'
import type { CommandType } from '@/types/command'
import BaseMap from '@/components/map/BaseMap.vue'
import type { MapContext } from '@/components/map/context'
import { VehicleCanvasLayer, type VehiclePoint } from '@/components/map/VehicleCanvasLayer'
import VehicleTree from '@/components/monitor/VehicleTree.vue'
import VehicleDetailPanel from '@/components/monitor/VehicleDetailPanel.vue'
import RawMessageDialog from '@/components/monitor/RawMessageDialog.vue'
import CommandDialog from '@/components/command/CommandDialog.vue'
import DiagnoseDialog from '@/components/ai/DiagnoseDialog.vue'
import { STATUS_COLORS, statusKey, type StatusKey } from '@/composables/useVehicleColors'

type Filter = 'all' | 'online' | StatusKey

const { t } = useI18n()
const FILTERS = computed<{ key: Filter; label: string }[]>(() => [
  { key: 'all', label: t('common.label.all') },
  { key: 'online', label: t('common.state.online') },
  { key: 'driving', label: t('monitor.status.driving') },
  { key: 'parked', label: t('monitor.status.parked') },
  { key: 'alarm', label: t('monitor.status.alarm') },
  { key: 'offline', label: t('monitor.status.offline') },
])

const realtime = useRealtimeStore()
const route = useRoute()
const router = useRouter()

const filter = ref<Filter>('all')
const keyword = ref('')
const selectedId = ref<Id | null>(null)
const follow = ref(true)
const ctx = shallowRef<MapContext>()
let fitted = false
const layer = new VehicleCanvasLayer({ onSelect: (id) => select(id, false) })

// 对话框
const commandVisible = ref(false)
const commandType = ref<CommandType>('QUERY_LOCATION')
const rawVisible = ref(false)
const diagnoseVisible = ref(false)

// 拷贝一份：实时数据原地更新，返回同一个对象时依赖它的地方不会刷新
const selected = computed(() => {
  void realtime.version
  const v = selectedId.value ? realtime.vehicles.get(selectedId.value) : undefined
  return v ? { ...v } : undefined
})

function matches(v: VehicleStatus, f: Filter, kw: string): boolean {
  if (kw && !v.plateNo.toLowerCase().includes(kw) && !(v.terminalId ?? '').includes(kw)) return false
  if (f === 'all') return true
  if (f === 'online') return v.online
  return statusKey(v) === f
}

/** 各状态的数量（随实时数据更新） */
const counts = computed(() => {
  const c: Record<Filter, number> = {
    all: 0,
    online: 0,
    driving: 0,
    parked: 0,
    alarm: 0,
    offline: 0,
    never: 0,
  }
  for (const v of realtime.vehicles.values()) {
    c.all++
    if (v.online) c.online++
    const k = statusKey(v)
    c[k === 'never' ? 'offline' : k]++
  }
  return c
})

/**
 * 当前筛选下的车辆。实时数据每秒都会更新，这里节流成最多每秒算一次，
 * 地图和车辆树共用这份结果。
 */
const visible = shallowRef<VehicleStatus[]>([])
let throttle: ReturnType<typeof setTimeout> | undefined
let dirty = false

function recompute() {
  const kw = keyword.value.trim().toLowerCase()
  const list: VehicleStatus[] = []
  for (const v of realtime.vehicles.values()) if (matches(v, filter.value, kw)) list.push(v)
  visible.value = list
  drawMap(list)
}

function scheduleRecompute() {
  if (throttle) {
    dirty = true
    return
  }
  recompute()
  throttle = setTimeout(() => {
    throttle = undefined
    if (dirty) {
      dirty = false
      scheduleRecompute()
    }
  }, 1000)
}

watch(() => realtime.version, scheduleRecompute)
watch([filter, keyword], recompute)

function drawMap(list: VehicleStatus[]) {
  const c = ctx.value
  if (!c) return
  const points: VehiclePoint[] = []
  for (const v of list) {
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
  }
  layer.setPoints(points)
  // 第一次有数据、又没有指定车辆时，把视野调到车辆所在范围（默认中心可能离车很远）
  if (!fitted && points.length) {
    fitted = true
    if (!selectedId.value) fitAll()
  }
  // 跟随选中的车
  const s = selected.value
  if (follow.value && s?.lng != null && s.lat != null && s.online) {
    const ll = c.toLatLng({ lng: s.lng, lat: s.lat })
    if (!c.map.getBounds().pad(-0.2).contains(ll)) c.map.panTo(ll)
  }
}

function onMapReady(c: MapContext) {
  ctx.value = c
  layer.addTo(c.map)
  recompute()
  if (selectedId.value) locate(selectedId.value)
}

function locate(id: Id) {
  const v = realtime.vehicles.get(id)
  const c = ctx.value
  if (!c || v?.lng == null || v.lat == null) return
  c.map.setView(c.toLatLng({ lng: v.lng, lat: v.lat }), Math.max(c.map.getZoom(), 15))
}

function select(id: Id | null, pan = true) {
  selectedId.value = id
  layer.setSelected(id)
  if (id && pan) locate(id)
}

function fitAll() {
  const c = ctx.value
  const pts = visible.value.filter((v) => v.lng != null && v.lat != null && !(v.lng === 0 && v.lat === 0))
  if (!c || !pts.length) return
  const lls = pts.map((v) => c.toLatLng({ lng: v.lng!, lat: v.lat! }))
  c.map.fitBounds(
    lls.map((l) => [l.lat, l.lng] as [number, number]),
    { padding: [40, 40], maxZoom: 15 },
  )
}

function onAction(action: QuickAction) {
  const v = selected.value
  if (!v) return
  switch (action) {
    case 'text':
    case 'photo':
    case 'location':
    case 'command':
      commandType.value = (
        {
          text: 'SEND_TEXT',
          photo: 'TAKE_PHOTO',
          location: 'QUERY_LOCATION',
          command: 'QUERY_ATTRIBUTES',
        } as const
      )[action]
      commandVisible.value = true
      break
    case 'video':
      void router.push({ name: 'video', query: { vehicleId: v.vehicleId } })
      break
    case 'track':
      void router.push({ name: 'track', query: { vehicleId: v.vehicleId } })
      break
    case 'raw':
      rawVisible.value = true
      break
    case 'ai':
      diagnoseVisible.value = true
      break
  }
}

/** 从别的页面带 ?vehicleId= 过来：选中并定位 */
function applyQuery() {
  const id = route.query.vehicleId
  if (typeof id === 'string' && id) select(id)
}

onMounted(async () => {
  await realtime.acquire()
  recompute()
  applyQuery()
})
onActivated(applyQuery)
onBeforeUnmount(() => {
  clearTimeout(throttle)
  realtime.release()
})
</script>

<template>
  <div class="monitor">
    <aside class="monitor__side">
      <div class="monitor__search">
        <el-input v-model="keyword" :placeholder="t('monitor.searchPh')" clearable>
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
      </div>
      <div class="monitor__filters">
        <button
          v-for="f in FILTERS"
          :key="f.key"
          type="button"
          class="monitor__filter"
          :class="{ active: filter === f.key }"
          @click="filter = f.key"
        >
          <span>{{ f.label }}</span>
          <b>{{ counts[f.key] }}</b>
        </button>
      </div>
      <VehicleTree
        v-loading="realtime.loading && !realtime.loaded"
        :vehicles="visible"
        :selected="selectedId"
        @select="select"
      />
    </aside>

    <section class="monitor__map">
      <BaseMap @ready="onMapReady" />
      <div class="monitor__tools">
        <el-button-group>
          <el-button size="small" :title="t('monitor.fitAll')" @click="fitAll">
            <el-icon><FullScreen /></el-icon>
          </el-button>
          <el-button
            size="small"
            :type="follow ? 'primary' : 'default'"
            :title="t('monitor.followTip')"
            @click="follow = !follow"
          >
            <el-icon><Aim /></el-icon>
          </el-button>
          <el-button
            size="small"
            :title="t('common.action.refresh')"
            :loading="realtime.loading"
            @click="realtime.reload()"
          >
            <el-icon><Refresh /></el-icon>
          </el-button>
        </el-button-group>
      </div>
      <div class="monitor__legend">
        <span>
          <i class="status-dot driving" />
          {{ t('monitor.status.driving') }}
        </span>
        <span>
          <i class="status-dot parked" />
          {{ t('monitor.status.parked') }}
        </span>
        <span>
          <i class="status-dot alarm" />
          {{ t('monitor.status.alarm') }}
        </span>
        <span>
          <i class="status-dot offline" />
          {{ t('monitor.status.offline') }}
        </span>
      </div>
    </section>

    <aside v-if="selectedId" class="monitor__detail">
      <VehicleDetailPanel :vehicle-id="selectedId" @close="select(null)" @action="onAction" />
    </aside>

    <CommandDialog
      v-model="commandVisible"
      v-model:type="commandType"
      :vehicle-id="selected?.vehicleId"
      :terminal-id="selected?.terminalId"
      :title="selected?.plateNo"
    />
    <RawMessageDialog v-model="rawVisible" :terminal-id="selected?.terminalId" />
    <DiagnoseDialog
      v-model="diagnoseVisible"
      :vehicle-id="selected?.vehicleId"
      :terminal-id="selected?.terminalId"
      :title="selected?.plateNo"
    />
  </div>
</template>

<style scoped lang="scss">
.monitor {
  display: flex;
  height: 100%;

  &__side {
    display: flex;
    flex: none;
    flex-direction: column;
    width: 280px;
    background: var(--vh-panel-bg);
    border-right: 1px solid var(--vh-border);
  }

  &__search {
    padding: 10px 10px 6px;
  }

  &__filters {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 4px;
    padding: 0 10px 8px;
    border-bottom: 1px solid var(--vh-border);
  }

  &__filter {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 4px 8px;
    font-size: 12px;
    color: var(--el-text-color-regular);
    cursor: pointer;
    background: var(--el-fill-color-light);
    border: 1px solid transparent;
    border-radius: 4px;

    b {
      font-variant-numeric: tabular-nums;
    }

    &.active {
      color: var(--el-color-primary);
      background: var(--el-color-primary-light-9);
      border-color: var(--el-color-primary-light-5);
    }
  }

  &__map {
    position: relative;
    flex: 1;
    min-width: 0;
  }

  &__tools {
    position: absolute;
    top: 10px;
    right: 10px;
    z-index: 500;
  }

  &__legend {
    position: absolute;
    bottom: 22px;
    left: 10px;
    z-index: 500;
    display: flex;
    gap: 12px;
    padding: 6px 10px;
    font-size: 12px;
    background: var(--el-bg-color-overlay);
    border: 1px solid var(--vh-border);
    border-radius: 4px;

    span {
      display: inline-flex;
      align-items: center;
    }
  }

  &__detail {
    flex: none;
    width: 360px;
    background: var(--vh-panel-bg);
    border-left: 1px solid var(--vh-border);
  }
}
</style>
