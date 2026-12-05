<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { useOrgStore } from '@/stores/org'
import type { Id } from '@/types/common'
import type { VehicleScope, VehicleScopeType } from '@/types/integration'
import VehicleSelect from '@/components/common/VehicleSelect.vue'

/** 车辆范围：全部 / 指定组织 / 指定车辆（推送订阅、808 转发、809 链路共用） */
const model = defineModel<VehicleScope>({ required: true })
const { t } = useI18n()
const org = useOrgStore()
void org.load()

function setType(type: VehicleScopeType) {
  model.value = { type, ids: [], includeUnregistered: false }
}

function setIds(ids: Id[] | Id | undefined | null) {
  model.value = { ...model.value, ids: Array.isArray(ids) ? ids : ids ? [ids] : [] }
}
</script>

<template>
  <div class="scope">
    <el-radio-group
      :model-value="model.type"
      @change="(v: string | number | boolean | undefined) => setType(v as VehicleScopeType)"
    >
      <el-radio value="ALL">{{ t('integration.scope.all') }}</el-radio>
      <el-radio value="ORG">{{ t('integration.scope.org') }}</el-radio>
      <el-radio value="VEHICLE">{{ t('integration.scope.vehicle') }}</el-radio>
    </el-radio-group>
    <el-checkbox
      v-if="model.type === 'ALL'"
      :model-value="model.includeUnregistered"
      @update:model-value="(v: string | number | boolean) => (model = { ...model, includeUnregistered: !!v })"
    >
      {{ t('integration.scope.includeUnregistered') }}
    </el-checkbox>
    <el-tree-select
      v-else-if="model.type === 'ORG'"
      :model-value="model.ids"
      :data="org.tree"
      :props="{ label: 'name', children: 'children' }"
      node-key="id"
      multiple
      check-strictly
      show-checkbox
      default-expand-all
      :placeholder="t('integration.scope.orgPlaceholder')"
      style="width: 100%"
      @update:model-value="setIds"
    />
    <VehicleSelect
      v-else
      :model-value="model.ids"
      multiple
      style="width: 100%"
      @update:model-value="setIds"
    />
  </div>
</template>

<style scoped>
.scope {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;
}
</style>
