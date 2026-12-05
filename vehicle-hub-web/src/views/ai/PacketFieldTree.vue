<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { PacketField } from '@/types/ai'

const { t } = useI18n()
defineProps<{ fields: PacketField[] }>()
</script>

<template>
  <el-table
    :data="fields"
    row-key="name"
    size="small"
    default-expand-all
    :tree-props="{ children: 'children' }"
    border
  >
    <el-table-column prop="name" :label="t('ai.packet.field')" min-width="180" />
    <el-table-column :label="t('ai.packet.offset')" width="70">
      <template #default="{ row }">{{ row.offset }}</template>
    </el-table-column>
    <el-table-column :label="t('ai.packet.length')" width="60">
      <template #default="{ row }">{{ row.length }}</template>
    </el-table-column>
    <el-table-column :label="t('ai.packet.rawBytes')" min-width="160">
      <template #default="{ row }">
        <span class="mono">{{ row.hex }}</span>
      </template>
    </el-table-column>
    <el-table-column :label="t('ai.packet.value')" min-width="200">
      <template #default="{ row }">
        <span>{{ row.value }}</span>
        <div v-if="row.problem" class="text-danger">{{ row.problem }}</div>
      </template>
    </el-table-column>
  </el-table>
</template>
