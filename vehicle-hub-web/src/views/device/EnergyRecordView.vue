<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { ref } from 'vue'
import { archiveApi } from '@/api/archive'
import { useTable } from '@/composables/useTable'
import type { Id } from '@/types/common'
import { rangeParams } from '@/utils/dates'
import { formatTime } from '@/utils/format'
import { ENERGY_COMMANDS } from '@/utils/jt808'
import JsonBlock from '@/components/common/JsonBlock.vue'
import TablePager from '@/components/common/TablePager.vue'
import RecordFilter from './RecordFilter.vue'

const { t } = useI18n()

const range = ref<[Date, Date] | null>(null)
const table = useTable((q) => archiveApi.energyRecords({ ...q, ...rangeParams(range.value) }), {
  vehicleId: undefined as Id | undefined,
  terminalId: '',
})

function reset() {
  range.value = null
  void table.reset()
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <RecordFilter
        v-model:vehicle-id="table.query.vehicleId"
        v-model:terminal-id="table.query.terminalId"
        v-model:range="range"
        @search="table.search()"
        @reset="reset"
      />
    </div>
    <div class="vh-card vh-table-card">
      <el-table v-loading="table.loading" :data="table.rows" row-key="id">
        <el-table-column type="expand">
          <template #default="{ row }"><JsonBlock :value="row.data" /></template>
        </el-table-column>
        <el-table-column prop="protocol" :label="t('ledger.field.protocol')" width="100" />
        <el-table-column :label="t('device.energy.vinTerminal')" min-width="180">
          <template #default="{ row }">
            <span class="mono">{{ row.vin ?? row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('device.energy.command')" width="120">
          <template #default="{ row }">
            {{ ENERGY_COMMANDS[row.command] ?? `0x${row.command.toString(16)}` }}
          </template>
        </el-table-column>
        <el-table-column :label="t('device.energy.collectedAt')" width="170">
          <template #default="{ row }">{{ formatTime(row.collectedAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('device.receivedAt')" width="170">
          <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>
  </div>
</template>
