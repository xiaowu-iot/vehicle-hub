<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { useRealtimeStore } from '@/stores/realtime'
import { useOrgStore } from '@/stores/org'
import { useTalk } from '@/composables/useTalk'
import { usePermission } from '@/composables/usePermission'
import { videoChannelsOf } from '@/composables/useVideoChannels'
import { gbChannelApi } from '@/api/gb28181'
import type { Id } from '@/types/common'
import type { GbChannelView } from '@/types/gb28181'
import type { VideoChannel } from '@/types/ledger'
import type { CellSource } from '@/types/video'
import type { VehicleStatus } from '@/types/monitor'
import type { OrgNode } from '@/types/system'
import VideoCell from '@/components/video/VideoCell.vue'
import PtzPanel from '@/components/video/PtzPanel.vue'

const LAYOUTS = [1, 4, 9, 16] as const

const { t } = useI18n()
const realtime = useRealtimeStore()
const org = useOrgStore()
const route = useRoute()
const { can } = usePermission()
const talk = useTalk()

const layout = ref<(typeof LAYOUTS)[number]>(4)
const cells = ref<(CellSource | null)[]>(Array.from({ length: 16 }, () => null))
const activeCell = ref(0)
const keyword = ref('')
const onlyOnline = ref(true)
const expanded = ref<Id | null>(null)
const channels = shallowRef<VideoChannel[]>([])
/** 展开的车辆绑定的国标通道（和 1078 通道并排显示） */
const gbChannels = shallowRef<GbChannelView[]>([])

const vehicles = computed<VehicleStatus[]>(() => {
  void realtime.version
  const kw = keyword.value.trim().toLowerCase()
  const list = [...realtime.vehicles.values()].filter(
    (v) => v.terminalId && (!onlyOnline.value || v.online) && (!kw || v.plateNo.toLowerCase().includes(kw)),
  )
  return list
    .sort((a, b) => Number(b.online) - Number(a.online) || a.plateNo.localeCompare(b.plateNo, 'zh-CN'))
    .slice(0, 2000)
})

/** 按组织分组的树：组织（在线 / 总数）→ 车辆 → 通道。组织树里找不到的车放进「其他」 */
interface OrgGroup {
  id: string
  name: string
  depth: number
  total: number
  online: number
  vehicles: VehicleStatus[]
  children: OrgGroup[]
}
type Row = { kind: 'org'; group: OrgGroup } | { kind: 'vehicle'; vehicle: VehicleStatus; depth: number }

const collapsed = ref(new Set<string>())

const groups = computed<OrgGroup[]>(() => {
  const byOrg = new Map<Id, VehicleStatus[]>()
  for (const v of vehicles.value) {
    const list = byOrg.get(v.orgId)
    if (list) list.push(v)
    else byOrg.set(v.orgId, [v])
  }
  const placed = new Set<Id>()
  const walk = (n: OrgNode, depth: number): OrgGroup | null => {
    const children = (n.children ?? []).map((c) => walk(c, depth + 1)).filter((c): c is OrgGroup => c != null)
    const own = byOrg.get(n.id) ?? []
    own.forEach((v) => placed.add(v.vehicleId))
    const total = own.length + children.reduce((s, c) => s + c.total, 0)
    if (!total) return null
    const online = own.filter((v) => v.online).length + children.reduce((s, c) => s + c.online, 0)
    return { id: String(n.id), name: n.name, depth, total, online, vehicles: own, children }
  }
  const roots = org.tree.map((n) => walk(n, 0)).filter((g): g is OrgGroup => g != null)
  const rest = vehicles.value.filter((v) => !placed.has(v.vehicleId))
  if (rest.length)
    roots.push({
      id: 'other',
      name: t('video.live.otherOrg'),
      depth: 0,
      total: rest.length,
      online: rest.filter((v) => v.online).length,
      vehicles: rest,
      children: [],
    })
  return roots
})

/** 展开成一行一行渲染；搜索时忽略折叠，匹配的车都露出来 */
const rows = computed<Row[]>(() => {
  const out: Row[] = []
  const searching = !!keyword.value.trim()
  const walk = (g: OrgGroup) => {
    out.push({ kind: 'org', group: g })
    if (collapsed.value.has(g.id) && !searching) return
    g.children.forEach(walk)
    g.vehicles.forEach((v) => out.push({ kind: 'vehicle', vehicle: v, depth: g.depth + 1 }))
  }
  groups.value.forEach(walk)
  return out
})

function toggleOrg(id: string) {
  const next = new Set(collapsed.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  collapsed.value = next
}

const activeSource = computed(() => cells.value[activeCell.value])

async function toggle(v: VehicleStatus) {
  if (expanded.value === v.vehicleId) {
    expanded.value = null
    return
  }
  expanded.value = v.vehicleId
  gbChannels.value = []
  const [list, gb] = await Promise.all([videoChannelsOf(v.vehicleId), gbChannelsOf(v.vehicleId)])
  channels.value = list
  gbChannels.value = gb
}

/** 车辆绑定的国标通道；没有国标模块或没权限时当作没有 */
function gbChannelsOf(vehicleId: Id): Promise<GbChannelView[]> {
  return gbChannelApi.ofVehicle(vehicleId).catch(() => [])
}

function gbSource(v: VehicleStatus, ch: GbChannelView): CellSource {
  return {
    key: `${v.vehicleId}-gb-${ch.deviceId}-${ch.channelId}`,
    title: `${v.plateNo} ${ch.name || ch.channelId}`,
    vehicleId: v.vehicleId,
    channel: 0,
    mode: 'live',
    gb: { deviceId: ch.deviceId, channelId: ch.channelId, channelRowId: ch.id, ptz: ch.ptz },
  }
}

/** 国标通道放进选中的格子，规则同 1078 通道 */
function openGb(v: VehicleStatus, ch: GbChannelView) {
  place(gbSource(v, ch))
}

function jtSource(v: VehicleStatus, ch: VideoChannel): CellSource {
  return {
    key: `${v.vehicleId}-${ch.no}`,
    title: t('video.channelTitle', { plate: v.plateNo, n: ch.no }),
    vehicleId: v.vehicleId,
    channel: ch.no,
    mode: 'live',
    ptz: ch.ptz,
  }
}

/** 放进选中的格子；选中的格子在播就放进第一个空格子 */
function open(v: VehicleStatus, ch: VideoChannel) {
  place(jtSource(v, ch))
}

function place(source: CellSource) {
  if (cells.value.some((c) => c?.key === source.key)) {
    ElMessage.info(t('video.live.already'))
    return
  }
  const visibleCells = cells.value.slice(0, layout.value)
  let index = visibleCells[activeCell.value] ? visibleCells.findIndex((c) => !c) : activeCell.value
  if (index < 0) index = activeCell.value
  cells.value[index] = source
  activeCell.value = (index + 1) % layout.value
}

/** 能装下 n 路的最小宫格 */
function layoutFor(n: number): (typeof LAYOUTS)[number] {
  return LAYOUTS.find((l) => l >= n) ?? 16
}

/**
 * 一键打开这辆车的全部通道（1078 通道在前，国标通道接在后面）。
 * 从第一个空格子往后填，已经在播的通道不重复打开，格子不够就放大宫格；16 格也装不下时清空重排。
 */
async function openAll(v: VehicleStatus) {
  const [list, gb] = await Promise.all([videoChannelsOf(v.vehicleId), gbChannelsOf(v.vehicleId)])
  const sources: CellSource[] = [...list.map((ch) => jtSource(v, ch)), ...gb.map((ch) => gbSource(v, ch))]
  const fresh = sources.filter((s) => !cells.value.some((c) => c?.key === s.key))
  if (!fresh.length) {
    if (sources.length) ElMessage.info(t('video.live.already'))
    return
  }
  const occupied = cells.value.filter((c) => c).length
  if (occupied + fresh.length > 16) {
    closeAll()
    layout.value = layoutFor(Math.max(layout.value, sources.length))
    sources.slice(0, layout.value).forEach((s, i) => (cells.value[i] = s))
    activeCell.value = 0
    return
  }
  layout.value = layoutFor(Math.max(layout.value, occupied + fresh.length))
  let last = -1
  for (const s of fresh) {
    last = cells.value.findIndex((c, i) => !c && i < layout.value)
    cells.value[last] = s
  }
  activeCell.value = (last + 1) % layout.value
}

function closeAll() {
  cells.value = cells.value.map(() => null)
}

/** 切到更少的宫格：多出来的格子关流 */
function setLayout(n: (typeof LAYOUTS)[number]) {
  layout.value = n
  cells.value = cells.value.map((c, i) => (i < n ? c : null))
  if (activeCell.value >= n) activeCell.value = 0
}

const layoutModel = computed({ get: () => layout.value, set: setLayout })

async function toggleTalk() {
  if (talk.active.value) {
    await talk.stop()
    return
  }
  const s = activeSource.value
  if (!s?.vehicleId) {
    ElMessage.warning(t('video.live.pickFirst'))
    return
  }
  await talk
    .start({ vehicleId: s.vehicleId })
    .catch(() => ElMessage.error(talk.error.value || t('video.live.talkFailed')))
}

function applyQuery() {
  const id = route.query.vehicleId
  if (typeof id !== 'string' || !id) return
  const v = realtime.vehicles.get(id)
  if (v) void openAll(v)
}

onMounted(async () => {
  void org.load()
  await realtime.acquire()
  applyQuery()
})
onActivated(applyQuery)
onBeforeUnmount(() => realtime.release())
</script>

<template>
  <div class="live">
    <aside class="live__side">
      <el-input v-model="keyword" :placeholder="t('video.live.search')" clearable size="small">
        <template #prefix>
          <el-icon><Search /></el-icon>
        </template>
      </el-input>
      <el-checkbox v-model="onlyOnline" size="small">{{ t('video.live.onlyOnline') }}</el-checkbox>
      <el-scrollbar class="live__list">
        <template
          v-for="row in rows"
          :key="row.kind === 'org' ? `o${row.group.id}` : `v${row.vehicle.vehicleId}`"
        >
          <div
            v-if="row.kind === 'org'"
            class="live__row live__org"
            :style="{ paddingLeft: `${4 + row.group.depth * 14}px` }"
            :title="t('video.live.orgOnline', { online: row.group.online, total: row.group.total })"
            @click="toggleOrg(row.group.id)"
          >
            <el-icon>
              <ArrowRight v-if="collapsed.has(row.group.id) && !keyword.trim()" />
              <ArrowDown v-else />
            </el-icon>
            <el-icon class="live__org-icon"><OfficeBuilding /></el-icon>
            <span class="ellipsis flex-1">{{ row.group.name }}</span>
            <span class="live__count">{{ row.group.online }}/{{ row.group.total }}</span>
          </div>
          <div v-else class="live__vehicle">
            <div
              class="live__row"
              :style="{ paddingLeft: `${4 + row.depth * 14}px` }"
              @click="toggle(row.vehicle)"
            >
              <el-icon>
                <ArrowDown v-if="expanded === row.vehicle.vehicleId" />
                <ArrowRight v-else />
              </el-icon>
              <span class="status-dot" :class="row.vehicle.online ? 'driving' : 'offline'" />
              <span class="ellipsis flex-1">{{ row.vehicle.plateNo }}</span>
              <el-button
                text
                size="small"
                :title="t('video.live.openAll')"
                @click.stop="openAll(row.vehicle)"
              >
                <el-icon><Grid /></el-icon>
              </el-button>
            </div>
            <!-- 通道缩进到车辆下面：竖线从车辆的展开箭头往下引，层级和组织树一致 -->
            <div
              v-if="expanded === row.vehicle.vehicleId"
              class="live__channels"
              :style="{ marginLeft: `${10 + row.depth * 14}px` }"
            >
              <button
                v-for="ch in channels"
                :key="ch.no"
                type="button"
                class="live__channel"
                :title="ch.ptz ? t('video.live.ptzChannel') : undefined"
                @click="open(row.vehicle, ch)"
              >
                <el-icon><VideoCamera /></el-icon>
                {{ t('video.live.channel', { n: ch.no }) }}
                <el-icon v-if="ch.ptz" class="live__ptz-mark"><Aim /></el-icon>
              </button>
              <button
                v-for="gb in gbChannels"
                :key="gb.id"
                type="button"
                class="live__channel live__channel--gb"
                :class="{ offline: !gb.online }"
                :title="`${t('video.live.gbChannel')} ${gb.channelId}`"
                @click="openGb(row.vehicle, gb)"
              >
                <el-icon><Camera /></el-icon>
                <span class="ellipsis">{{ gb.name || gb.channelId }}</span>
              </button>
              <span v-if="!channels.length && !gbChannels.length" class="muted">
                {{ t('video.live.noChannels') }}
              </span>
            </div>
          </div>
        </template>
        <el-empty v-if="!vehicles.length" :description="t('video.live.noVehicles')" :image-size="48" />
      </el-scrollbar>
      <PtzPanel
        v-if="activeSource?.gb?.ptz"
        :key="activeSource.key"
        :channel-id="activeSource.gb.channelRowId"
        :title="t('video.ptz.titleOf', { name: activeSource.title })"
      />
      <PtzPanel
        v-else-if="activeSource?.ptz && activeSource.mode === 'live'"
        :key="activeSource.key"
        :terminal="{
          terminalId: activeSource.terminalId,
          vehicleId: activeSource.vehicleId,
          channel: activeSource.channel,
        }"
        :title="t('video.ptz.titleOf', { name: activeSource.title })"
      />
    </aside>
    <section class="live__main">
      <div class="live__toolbar">
        <el-radio-group v-model="layoutModel" size="small">
          <el-radio-button v-for="n in LAYOUTS" :key="n" :value="n">
            {{ t('video.live.grid', n) }}
          </el-radio-button>
        </el-radio-group>
        <span class="flex-1" />
        <el-button
          v-if="can('video:talk')"
          size="small"
          :type="talk.active.value ? 'danger' : 'default'"
          :loading="talk.connecting.value"
          @click="toggleTalk"
        >
          <el-icon><Microphone /></el-icon>
          {{ talk.active.value ? t('video.live.stopTalk') : t('video.live.talk') }}
        </el-button>
        <el-button size="small" @click="closeAll">
          <el-icon><CircleClose /></el-icon>
          {{ t('video.live.closeAll') }}
        </el-button>
      </div>
      <div class="live__grid" :style="{ '--cols': Math.sqrt(layout) }">
        <VideoCell
          v-for="i in layout"
          :key="i"
          :source="cells[i - 1] ?? null"
          :active="activeCell === i - 1"
          @select="activeCell = i - 1"
          @close="cells[i - 1] = null"
        />
      </div>
    </section>
  </div>
</template>

<style scoped lang="scss">
.live {
  display: flex;
  gap: 10px;
  height: 100%;

  &__side {
    display: flex;
    flex: none;
    flex-direction: column;
    gap: 6px;
    width: 230px;
    padding: 10px;
    background: var(--vh-panel-bg);
    border: 1px solid var(--vh-border);
    border-radius: 6px;
  }

  &__list {
    flex: 1;
  }

  &__row {
    display: flex;
    gap: 4px;
    align-items: center;
    height: 30px;
    padding: 0 4px;
    font-size: 13px;
    cursor: pointer;
    border-radius: 4px;

    &:hover {
      background: var(--el-fill-color-light);
    }
  }

  &__org {
    font-weight: 600;
    color: var(--el-text-color-primary);
  }

  &__org-icon {
    color: var(--el-color-primary);
  }

  &__count {
    font-size: 12px;
    font-weight: normal;
    color: var(--el-text-color-secondary);
    font-variant-numeric: tabular-nums;
  }

  &__channels {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 4px;
    padding: 4px 4px 8px 12px;
    margin-bottom: 2px;
    border-left: 1px solid var(--el-border-color);
  }

  &__channel {
    display: flex;
    gap: 4px;
    align-items: center;
    padding: 4px 6px;
    font-size: 12px;
    white-space: nowrap;
    color: var(--el-text-color-regular);
    cursor: pointer;
    background: var(--el-fill-color-light);
    border: 1px solid var(--vh-border);
    border-radius: 4px;

    &:hover {
      color: var(--el-color-primary);
      border-color: var(--el-color-primary-light-5);
    }

    &--gb {
      min-width: 0;
      border-style: dashed;
    }
  }

  &__ptz-mark {
    flex-shrink: 0;
    margin-left: auto;
    color: var(--el-color-primary);

    &.offline {
      color: var(--el-text-color-placeholder);
    }
  }

  &__main {
    display: flex;
    flex: 1;
    flex-direction: column;
    gap: 8px;
    min-width: 0;
  }

  &__toolbar {
    display: flex;
    gap: 8px;
    align-items: center;
  }

  &__grid {
    display: grid;
    flex: 1;
    grid-template-rows: repeat(var(--cols), minmax(0, 1fr));
    grid-template-columns: repeat(var(--cols), minmax(0, 1fr));
    gap: 4px;
    min-height: 0;
  }
}
</style>
