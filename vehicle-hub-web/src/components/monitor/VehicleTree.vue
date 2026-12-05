<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import type { TreeNodeData } from 'element-plus'
import { useOrgStore } from '@/stores/org'
import { useRealtimeStore } from '@/stores/realtime'
import type { Id } from '@/types/common'
import type { VehicleStatus } from '@/types/monitor'
import type { OrgNode } from '@/types/system'
import { STATUS_COLORS, statusKey } from '@/composables/useVehicleColors'

/**
 * 按组织分组的车辆树（虚拟滚动，几千辆车也只渲染可见的几十行）。
 * 树结构只在车辆集合变化时重建；行内的状态点、速度直接读实时数据，每秒跟着刷新。
 */
const props = defineProps<{ vehicles: VehicleStatus[]; selected: Id | null }>()
const emit = defineEmits<{ select: [id: Id] }>()

interface Node extends TreeNodeData {
  id: string
  label: string
  vehicleId?: Id
  total?: number
  online?: number
  children?: Node[]
}

const { t } = useI18n()
const org = useOrgStore()
const realtime = useRealtimeStore()
const box = ref<HTMLDivElement>()
const height = ref(400)
const data = shallowRef<Node[]>([])
const expanded = shallowRef<string[]>([])
let signature = ''
let observer: ResizeObserver | undefined

function build(list: VehicleStatus[]) {
  const byOrg = new Map<Id, VehicleStatus[]>()
  for (const v of list) {
    const arr = byOrg.get(v.orgId)
    if (arr) arr.push(v)
    else byOrg.set(v.orgId, [v])
  }
  const placed = new Set<Id>()
  const walk = (n: OrgNode): Node | null => {
    const children = (n.children ?? []).map(walk).filter((c): c is Node => c != null)
    const own = (byOrg.get(n.id) ?? []).sort((a, b) => a.plateNo.localeCompare(b.plateNo, 'zh-CN'))
    own.forEach((v) => placed.add(v.vehicleId))
    const total = own.length + children.reduce((s, c) => s + (c.total ?? 0), 0)
    if (!total) return null
    const online = own.filter((v) => v.online).length + children.reduce((s, c) => s + (c.online ?? 0), 0)
    return {
      id: `o${n.id}`,
      label: n.name,
      total,
      online,
      children: [
        ...children,
        ...own.map((v) => ({ id: `v${v.vehicleId}`, label: v.plateNo, vehicleId: v.vehicleId })),
      ],
    }
  }
  const roots = org.tree.map(walk).filter((n): n is Node => n != null)
  // 组织树里找不到的（没有组织查看权限、组织刚删）放进「其他」
  const rest = list.filter((v) => !placed.has(v.vehicleId))
  if (rest.length) {
    roots.push({
      id: 'o-other',
      label: t('monitor.tree.other'),
      total: rest.length,
      online: rest.filter((v) => v.online).length,
      children: rest.map((v) => ({ id: `v${v.vehicleId}`, label: v.plateNo, vehicleId: v.vehicleId })),
    })
  }
  data.value = roots
  // 默认展开前两层组织
  expanded.value = roots.flatMap((r) => [
    r.id,
    ...(r.children ?? []).filter((c) => !c.vehicleId).map((c) => c.id),
  ])
}

// 车辆集合、每辆车的组织、组织树任何一样变了才重建（位置刷新不重建，避免树闪动）。
// 组织树通常比车辆晚到，签名里必须带上它，否则车辆先到时全部落进「其他」后就不再归位。
let treeRef: unknown = null
watch(
  () => [props.vehicles, org.tree] as const,
  ([list, tree]) => {
    const sig = list.map((v) => `${v.vehicleId}:${v.orgId}`).join(',')
    if (sig === signature && tree === treeRef && data.value.length) return
    signature = sig
    treeRef = tree
    build(list)
  },
  { immediate: true },
)

function liveOf(id: Id | undefined) {
  return id ? realtime.vehicles.get(id) : undefined
}

function onClick(node: TreeNodeData) {
  const n = node as Node
  if (n.vehicleId) emit('select', n.vehicleId)
}

onMounted(() => {
  void org.load()
  observer = new ResizeObserver(([entry]) => (height.value = Math.max(200, entry!.contentRect.height)))
  observer.observe(box.value!)
})
onBeforeUnmount(() => observer?.disconnect())
</script>

<template>
  <div ref="box" class="vtree">
    <el-tree-v2
      :data="data"
      :props="{ value: 'id', label: 'label', children: 'children' }"
      :height="height"
      :item-size="30"
      :default-expanded-keys="expanded"
      :current-node-key="selected ? `v${selected}` : undefined"
      :highlight-current="true"
      :expand-on-click-node="true"
      @node-click="onClick"
    >
      <template #default="{ data: node }">
        <template v-if="node.vehicleId">
          <span
            class="status-dot"
            :style="{
              background: liveOf(node.vehicleId)
                ? STATUS_COLORS[statusKey(liveOf(node.vehicleId)!)]
                : undefined,
            }"
          />
          <span class="vtree__plate ellipsis">{{ node.label }}</span>
          <span v-if="liveOf(node.vehicleId)?.online" class="vtree__speed muted">
            {{ (liveOf(node.vehicleId)?.speed ?? 0).toFixed(0) }} km/h
          </span>
        </template>
        <template v-else>
          <el-icon class="vtree__org"><OfficeBuilding /></el-icon>
          <span class="ellipsis">{{ node.label }}</span>
          <span class="vtree__count muted">{{ node.online }}/{{ node.total }}</span>
        </template>
      </template>
    </el-tree-v2>
    <el-empty
      v-if="!data.length"
      :description="t('monitor.tree.empty')"
      :image-size="56"
      class="vtree__empty"
    />
  </div>
</template>

<style scoped lang="scss">
.vtree {
  position: relative;
  flex: 1;
  min-height: 0;

  &__plate {
    flex: 1;
  }

  &__speed,
  &__count {
    flex: none;
    padding-right: 8px;
    margin-left: auto;
    font-size: 12px;
  }

  &__org {
    margin-right: 6px;
    color: var(--el-text-color-secondary);
  }

  &__empty {
    position: absolute;
    inset: 40px 0 auto;
  }

  :deep(.el-tree-node__content) {
    font-size: 13px;
  }
}
</style>
