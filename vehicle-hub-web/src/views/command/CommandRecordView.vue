<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { commandApi } from '@/api/command'
import { useTable } from '@/composables/useTable'
import type { Id } from '@/types/common'
import type { CommandStatus, CommandView } from '@/types/command'
import { COMMAND_STATUS } from '@/utils/commands'
import { rangeParams, rangeShortcuts } from '@/utils/dates'
import { formatTime } from '@/utils/format'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import JsonBlock from '@/components/common/JsonBlock.vue'
import TablePager from '@/components/common/TablePager.vue'
import CommandResult from '@/components/command/CommandResult.vue'

const { t } = useI18n()
const range = ref<[Date, Date] | null>(null)
const table = useTable(
  (q) => commandApi.page({ ...q, ...rangeParams(range.value) }),
  { terminalId: '', vehicleId: undefined as Id | undefined, status: undefined as CommandStatus | undefined },
  { refreshOnActivated: true },
)
const detail = ref<CommandView>()
const detailVisible = ref(false)

async function show(row: CommandView) {
  detail.value = row.status === 'PENDING' ? await commandApi.get(row.id) : row
  detailVisible.value = true
}

function reset() {
  range.value = null
  void table.reset()
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item><VehicleSelect v-model="table.query.vehicleId" /></el-form-item>
        <el-form-item>
          <el-input
            v-model="table.query.terminalId"
            :placeholder="t('command.record.terminalId')"
            clearable
          />
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.status" :placeholder="t('command.record.result')" clearable>
            <el-option v-for="(s, k) in COMMAND_STATUS" :key="k" :label="s.label" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-date-picker
            v-model="range"
            type="datetimerange"
            :shortcuts="rangeShortcuts"
            :start-placeholder="t('command.record.start')"
            :end-placeholder="t('command.record.end')"
            style="width: 340px"
          />
        </el-form-item>
        <el-button type="primary" native-type="submit">
          <el-icon><Search /></el-icon>
          {{ t('common.action.search') }}
        </el-button>
        <el-button @click="reset">{{ t('common.action.reset') }}</el-button>
      </el-form>
    </div>
    <div class="vh-card vh-table-card">
      <el-table v-loading="table.loading" :data="table.rows" row-key="id">
        <el-table-column :label="t('command.record.terminalId')" min-width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="commandName" :label="t('command.record.command')" width="130" />
        <el-table-column :label="t('command.record.params')" min-width="200">
          <template #default="{ row }">
            <span class="mono ellipsis" :title="row.payload">{{ row.payload }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('command.record.result')" width="100">
          <template #default="{ row }">
            <el-tag :type="COMMAND_STATUS[row.status as CommandStatus].type" size="small">
              {{ COMMAND_STATUS[row.status as CommandStatus].label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('command.record.mode')" width="70">
          <template #default="{ row }">
            {{ row.async ? t('command.record.async') : t('command.record.sync') }}
          </template>
        </el-table-column>
        <el-table-column prop="operatorName" :label="t('command.record.operator')" width="100" />
        <el-table-column :label="t('command.record.sentAt')" width="170">
          <template #default="{ row }">{{ formatTime(row.sentAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('command.record.repliedAt')" width="170">
          <template #default="{ row }">{{ formatTime(row.repliedAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="80" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="show(row as CommandView)">
              {{ t('common.action.detail') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>
    <el-dialog v-model="detailVisible" :title="t('command.record.detailTitle')" width="640px">
      <template v-if="detail">
        <CommandResult :record="detail" />
        <div class="muted payload-title">{{ t('command.record.payload') }}</div>
        <JsonBlock :value="detail.payload" max-height="220px" />
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.payload-title {
  margin: 12px 0 6px;
}
</style>
