<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { ref } from 'vue'
import { monitorApi } from '@/api/monitor'
import { useTable } from '@/composables/useTable'
import { formatRelative, formatTime } from '@/utils/format'
import TablePager from '@/components/common/TablePager.vue'
import RawMessageDialog from '@/components/monitor/RawMessageDialog.vue'

const { t } = useI18n()

const table = useTable((q) => monitorApi.sessions(q), { keyword: '' }, { refreshOnActivated: true })
const rawVisible = ref(false)
const rawTerminal = ref<string | null>(null)

function showRaw(terminalId: string) {
  rawTerminal.value = terminalId
  rawVisible.value = true
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item>
          <el-input v-model="table.query.keyword" :placeholder="t('device.session.keyword')" clearable />
        </el-form-item>
        <el-button type="primary" native-type="submit">
          <el-icon><Search /></el-icon>
          {{ t('common.action.search') }}
        </el-button>
        <el-button @click="table.load()">
          <el-icon><Refresh /></el-icon>
          {{ t('common.action.refresh') }}
        </el-button>
      </el-form>
    </div>
    <div class="vh-card vh-table-card">
      <el-table v-loading="table.loading" :data="table.rows" row-key="terminalId">
        <el-table-column :label="t('ledger.field.terminalNo')" min-width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="plateNo" :label="t('ledger.field.plate')" width="120" />
        <el-table-column :label="t('ledger.field.protocol')" width="130">
          <template #default="{ row }">
            {{ row.protocol }}
            <span v-if="row.protocolVersion" class="muted">/ {{ row.protocolVersion }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="remoteAddress" :label="t('device.session.remoteAddress')" min-width="160" />
        <el-table-column prop="nodeId" :label="t('device.session.node')" width="120" />
        <el-table-column :label="t('device.session.connectedAt')" width="170">
          <template #default="{ row }">{{ formatTime(row.connectedAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('device.session.lastActive')" width="120">
          <template #default="{ row }">{{ formatRelative(row.lastActiveAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="showRaw(row.terminalId)">
              {{ t('ledger.terminal.rawMessages') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>
    <RawMessageDialog v-model="rawVisible" :terminal-id="rawTerminal" />
  </div>
</template>
