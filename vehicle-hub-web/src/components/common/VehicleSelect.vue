<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { ref, watch } from 'vue'
import { vehicleApi } from '@/api/ledger'
import type { Id } from '@/types/common'
import type { VehicleView } from '@/types/ledger'

const { t } = useI18n()

/**
 * 车辆选择（远程搜索车牌 / VIN）。v-model 是车辆 ID，选中后通过 change 事件给出整条车辆记录，
 * 需要终端号的地方（指令、视频）从 terminalIds 里取。
 */
const props = withDefaults(defineProps<{ placeholder?: string; multiple?: boolean; clearable?: boolean }>(), {
  clearable: true,
})
const model = defineModel<Id | Id[] | undefined | null>()
const emit = defineEmits<{ change: [vehicle: VehicleView | undefined] }>()

const options = ref<VehicleView[]>([])
const loading = ref(false)
const known = new Map<Id, VehicleView>()

async function search(keyword: string) {
  loading.value = true
  try {
    const page = await vehicleApi.page({ keyword: keyword || undefined, page: 1, size: 30 })
    page.items.forEach((v) => known.set(v.id, v))
    options.value = page.items
  } finally {
    loading.value = false
  }
}

// 外部传进来的 ID 不在当前选项里（比如从监控页带过来）：补查一次，显示车牌而不是 ID
watch(
  model,
  async (value) => {
    const ids = (Array.isArray(value) ? value : value ? [value] : []).filter((id) => !known.has(id))
    for (const id of ids) {
      try {
        const v = await vehicleApi.get(id)
        known.set(v.id, v)
        if (!options.value.some((o) => o.id === v.id)) options.value = [v, ...options.value]
      } catch {
        // 车辆不存在或无权限，保持原样
      }
    }
  },
  { immediate: true },
)

function onChange(value: Id | Id[] | undefined) {
  if (!props.multiple) emit('change', value ? known.get(value as Id) : undefined)
}
</script>

<template>
  <el-select
    v-model="model"
    filterable
    remote
    :remote-method="search"
    :loading="loading"
    :multiple="multiple"
    :collapse-tags="multiple"
    :collapse-tags-tooltip="multiple"
    :clearable="clearable"
    :placeholder="placeholder ?? t('ledger.widget.searchVehicle')"
    @visible-change="(v: boolean) => v && !options.length && search('')"
    @change="onChange"
  >
    <el-option v-for="v in options" :key="v.id" :label="v.plateNo" :value="v.id">
      <span>{{ v.plateNo }}</span>
      <span class="muted vehicle-select__sub">{{ v.terminalIds[0] ?? t('ledger.widget.noTerminal') }}</span>
    </el-option>
  </el-select>
</template>

<style scoped>
.vehicle-select__sub {
  float: right;
  margin-left: 12px;
  font-size: 12px;
}
</style>
