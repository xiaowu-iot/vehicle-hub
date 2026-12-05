<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { ref } from 'vue'
import { archiveApi } from '@/api/archive'
import { useTable } from '@/composables/useTable'
import type { Id } from '@/types/common'
import { rangeParams } from '@/utils/dates'
import { formatTime } from '@/utils/format'
import TablePager from '@/components/common/TablePager.vue'
import RecordFilter from './RecordFilter.vue'

const { t } = useI18n()

const range = ref<[Date, Date] | null>(null)
const table = useTable((q) => archiveApi.driverEvents({ ...q, ...rangeParams(range.value) }), {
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
        <el-table-column :label="t('ledger.field.terminalNo')" min-width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('device.event.action')" width="170">
          <template #default="{ row }">
            <el-tag :type="row.cardState === 1 ? 'success' : 'info'" size="small">
              {{ row.cardState === 1 ? t('device.event.clockIn') : t('device.event.clockOut') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('device.event.readResult')" width="100">
          <template #default="{ row }">
            {{
              row.readResult === 0
                ? t('device.event.readOk')
                : t('device.event.readFailed', { code: row.readResult })
            }}
          </template>
        </el-table-column>
        <el-table-column prop="driverName" :label="t('device.event.driver')" width="110" />
        <el-table-column prop="certificateNo" :label="t('ledger.driver.certificateNo')" min-width="170" />
        <el-table-column :label="t('device.event.cardTime')" width="170">
          <template #default="{ row }">{{ formatTime(row.eventTime) }}</template>
        </el-table-column>
        <el-table-column :label="t('device.receivedAt')" width="170">
          <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>
  </div>
</template>
