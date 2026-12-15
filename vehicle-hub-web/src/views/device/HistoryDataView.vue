<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { trackApi } from '@/api/track'
import type { Id } from '@/types/common'
import type { HistoryResult, HistoryRow } from '@/types/track'
import { rangeParams, rangeShortcuts } from '@/utils/dates'
import { formatTime } from '@/utils/format'
import VehicleSelect from '@/components/common/VehicleSelect.vue'

/** 历史数据：一辆车一段时间内每个定位点的全部字段（轨迹字段 + 附加信息），可选列、导出 */
const { t } = useI18n()

const vehicleId = ref<Id | undefined>()
const range = ref<[Date, Date] | null>([dayjs().startOf('day').toDate(), new Date()])
const loading = ref(false)
const exporting = ref(false)
const result = ref<HistoryResult | null>(null)
const page = reactive({ current: 1, size: 100 })

/** 可以隐藏的固定列（时间、经纬度、速度、方向一直显示） */
const OPTIONAL = [
  'receivedAt',
  'altitude',
  'mileage',
  'fuel',
  'recorderSpeed',
  'signal',
  'satellites',
  'accOn',
  'located',
  'alarmFlags',
  'statusFlags',
  'replay',
] as const
type Optional = (typeof OPTIONAL)[number]
const hidden = ref<string[]>(['receivedAt', 'statusFlags'])
const shown = (key: string) => !hidden.value.includes(key)

const extraKeys = computed(() => result.value?.extraKeys ?? [])
const rows = computed(() => result.value?.rows ?? [])
const pageRows = computed(() => rows.value.slice((page.current - 1) * page.size, page.current * page.size))

function params() {
  if (vehicleId.value == null) {
    ElMessage.warning(t('device.history.pickVehicle'))
    return null
  }
  const r = rangeParams(range.value)
  if (!r.from || !r.to) {
    ElMessage.warning(t('device.history.pickRange'))
    return null
  }
  return { vehicleId: vehicleId.value, from: r.from, to: r.to }
}

async function search() {
  const p = params()
  if (!p) return
  loading.value = true
  try {
    result.value = await trackApi.history(p.vehicleId, p.from, p.to)
    page.current = 1
  } finally {
    loading.value = false
  }
}

async function exportFile() {
  const p = params()
  if (!p) return
  exporting.value = true
  try {
    await trackApi.exportHistory(p.vehicleId, p.from, p.to)
  } finally {
    exporting.value = false
  }
}

function reset() {
  vehicleId.value = undefined
  range.value = [dayjs().startOf('day').toDate(), new Date()]
  result.value = null
}

const num = (v: number | null | undefined, digits = 1) => (v == null ? '' : Number(v.toFixed(digits)))
const hex = (v: number) => '0x' + v.toString(16).toUpperCase().padStart(8, '0')
const yesNo = (v: boolean) => (v ? t('device.history.yes') : t('device.history.no'))

function extraText(row: HistoryRow, key: string) {
  const v = row.extras[key]
  if (v == null) return ''
  return typeof v === 'object' ? JSON.stringify(v) : String(v)
}

function optionalLabel(key: Optional) {
  return t(`device.history.col.${key}`)
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="search">
        <el-form-item><VehicleSelect v-model="vehicleId" /></el-form-item>
        <el-form-item>
          <el-date-picker
            v-model="range"
            type="datetimerange"
            :shortcuts="rangeShortcuts"
            :start-placeholder="t('device.filter.start')"
            :end-placeholder="t('device.filter.end')"
            style="width: 340px"
          />
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="loading">
          <el-icon><Search /></el-icon>
          {{ t('common.action.search') }}
        </el-button>
        <el-button @click="reset">{{ t('common.action.reset') }}</el-button>
        <el-button :loading="exporting" @click="exportFile">
          <el-icon><Download /></el-icon>
          {{ t('common.action.export') }}
        </el-button>
      </el-form>
    </div>
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <span class="muted">{{ t('device.history.hint') }}</span>
        <span class="spacer" />
        <span v-if="result" class="muted">{{ t('device.history.count', { n: rows.length }) }}</span>
        <el-popover trigger="click" width="260" placement="bottom-end">
          <template #reference>
            <el-button size="small">{{ t('device.history.columns') }}</el-button>
          </template>
          <el-checkbox-group v-model="hidden" class="cols">
            <div class="muted">{{ t('device.history.hideColumns') }}</div>
            <el-checkbox v-for="key in OPTIONAL" :key="key" :value="key">
              {{ optionalLabel(key) }}
            </el-checkbox>
            <template v-if="extraKeys.length">
              <div class="muted">{{ t('device.history.extras') }}</div>
              <el-checkbox v-for="key in extraKeys" :key="'x-' + key" :value="'x:' + key">
                {{ key }}
              </el-checkbox>
            </template>
          </el-checkbox-group>
        </el-popover>
      </div>
      <el-alert
        v-if="result?.truncated"
        type="warning"
        :closable="false"
        :title="t('device.history.truncated')"
        class="mb-8"
      />
      <el-table
        v-loading="loading"
        :data="pageRows"
        size="small"
        border
        :empty-text="t('device.history.empty')"
      >
        <el-table-column :label="t('device.history.col.t')" width="160" fixed>
          <template #default="{ row }">{{ formatTime(row.t) }}</template>
        </el-table-column>
        <el-table-column v-if="shown('receivedAt')" :label="optionalLabel('receivedAt')" width="160">
          <template #default="{ row }">{{ formatTime(row.receivedAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('device.history.col.lng')" width="110">
          <template #default="{ row }">{{ num(row.lng, 6) }}</template>
        </el-table-column>
        <el-table-column :label="t('device.history.col.lat')" width="110">
          <template #default="{ row }">{{ num(row.lat, 6) }}</template>
        </el-table-column>
        <el-table-column :label="t('device.history.col.speed')" width="90">
          <template #default="{ row }">{{ num(row.speed) }}</template>
        </el-table-column>
        <el-table-column prop="direction" :label="t('device.history.col.direction')" width="70" />
        <el-table-column
          v-if="shown('altitude')"
          prop="altitude"
          :label="optionalLabel('altitude')"
          width="80"
        />
        <el-table-column v-if="shown('mileage')" :label="optionalLabel('mileage')" width="100">
          <template #default="{ row }">{{ num(row.mileage) }}</template>
        </el-table-column>
        <el-table-column v-if="shown('fuel')" :label="optionalLabel('fuel')" width="80">
          <template #default="{ row }">{{ num(row.fuel) }}</template>
        </el-table-column>
        <el-table-column v-if="shown('recorderSpeed')" :label="optionalLabel('recorderSpeed')" width="110">
          <template #default="{ row }">{{ num(row.recorderSpeed) }}</template>
        </el-table-column>
        <el-table-column v-if="shown('signal')" prop="signal" :label="optionalLabel('signal')" width="70" />
        <el-table-column
          v-if="shown('satellites')"
          prop="satellites"
          :label="optionalLabel('satellites')"
          width="80"
        />
        <el-table-column v-if="shown('accOn')" :label="optionalLabel('accOn')" width="70">
          <template #default="{ row }">{{ yesNo(row.accOn) }}</template>
        </el-table-column>
        <el-table-column v-if="shown('located')" :label="optionalLabel('located')" width="70">
          <template #default="{ row }">{{ yesNo(row.located) }}</template>
        </el-table-column>
        <el-table-column v-if="shown('alarmFlags')" :label="optionalLabel('alarmFlags')" width="110">
          <template #default="{ row }">
            <span class="mono">{{ hex(row.alarmFlags) }}</span>
          </template>
        </el-table-column>
        <el-table-column v-if="shown('statusFlags')" :label="optionalLabel('statusFlags')" width="110">
          <template #default="{ row }">
            <span class="mono">{{ hex(row.statusFlags) }}</span>
          </template>
        </el-table-column>
        <el-table-column v-if="shown('replay')" :label="optionalLabel('replay')" width="70">
          <template #default="{ row }">{{ yesNo(row.replay) }}</template>
        </el-table-column>
        <template v-for="key in extraKeys" :key="'x-' + key">
          <el-table-column v-if="shown('x:' + key)" :label="key" min-width="110" show-overflow-tooltip>
            <template #default="{ row }">{{ extraText(row as HistoryRow, key) }}</template>
          </el-table-column>
        </template>
      </el-table>
      <el-pagination
        v-if="rows.length > page.size"
        v-model:current-page="page.current"
        v-model:page-size="page.size"
        :total="rows.length"
        :page-sizes="[50, 100, 200, 500]"
        layout="total, sizes, prev, pager, next"
        class="pager"
      />
    </div>
  </div>
</template>

<style scoped>
.spacer {
  flex: 1;
}

.cols {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: 360px;
  overflow: auto;
}

.mb-8 {
  margin-bottom: 8px;
}

.pager {
  margin-top: 12px;
  justify-content: flex-end;
}
</style>
