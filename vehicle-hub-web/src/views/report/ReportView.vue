<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { reportApi } from '@/api/report'
import { useTable } from '@/composables/useTable'
import { usePermission } from '@/composables/usePermission'
import { useOrgStore } from '@/stores/org'
import type { Id } from '@/types/common'
import type { AlarmGroupBy, AlarmStats } from '@/types/alarm'
import type { DayOnline, ReportQuery } from '@/types/report'
import type { TrackStop } from '@/types/track'
import { formatDuration, formatNumber, formatTime } from '@/utils/format'
import EChart from '@/components/chart/EChart.vue'
import type { ChartOption } from '@/components/chart/echarts'
import OrgTreeSelect from '@/components/common/OrgTreeSelect.vue'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import TablePager from '@/components/common/TablePager.vue'

/** 统计报表：里程、在线率、报警统计、停车明细、车辆日报。数据来自每天凌晨算好的日统计，当天的数据第二天才有 */
type Tab = 'mileage' | 'online' | 'alarms' | 'stops' | 'daily'
const GROUP_BY_KEYS: AlarmGroupBy[] = ['TYPE', 'LEVEL', 'VEHICLE', 'DAY', 'SOURCE', 'HANDLE_STATUS']

const { t } = useI18n()
const GROUP_BY = computed(
  () =>
    Object.fromEntries(GROUP_BY_KEYS.map((g) => [g, t(`report.groupBy.${g}`)])) as Record<
      AlarmGroupBy,
      string
    >,
)
const org = useOrgStore()
const { can } = usePermission()
const tab = ref<Tab>('mileage')
const filter = reactive({
  dates: [
    dayjs().subtract(7, 'day').format('YYYY-MM-DD'),
    dayjs().subtract(1, 'day').format('YYYY-MM-DD'),
  ] as [string, string],
  orgId: undefined as Id | undefined,
  vehicleId: undefined as Id | undefined,
})
const query = (): ReportQuery => ({
  from: filter.dates[0],
  to: filter.dates[1],
  orgId: filter.orgId,
  vehicleId: filter.vehicleId,
})

const mileage = useTable((q) => reportApi.mileage({ ...query(), ...q }), {})
const daily = useTable((q) => reportApi.daily({ ...query(), ...q }), {}, { immediate: false })
const onlineDaily = shallowRef<DayOnline[]>([])
const online = useTable(
  async (q) => {
    const r = await reportApi.online({ ...query(), ...q })
    onlineDaily.value = r.daily
    return r.vehicles
  },
  {},
  { immediate: false },
)
const groupBy = ref<AlarmGroupBy>('TYPE')
const alarmStats = shallowRef<AlarmStats>()
const alarmLoading = ref(false)
const stops = shallowRef<TrackStop[]>([])
const stopsLoading = ref(false)
const minMinutes = ref(5)
const loaded = new Set<Tab>(['mileage'])

async function loadAlarms() {
  alarmLoading.value = true
  try {
    const from = dayjs(filter.dates[0]).startOf('day').toISOString()
    const to = dayjs(filter.dates[1]).endOf('day').toISOString()
    alarmStats.value = await reportApi.alarms(
      { from, to, orgId: filter.orgId, vehicleId: filter.vehicleId },
      groupBy.value,
    )
  } finally {
    alarmLoading.value = false
  }
}

async function loadStops() {
  if (!filter.vehicleId) {
    stops.value = []
    return
  }
  stopsLoading.value = true
  try {
    stops.value = await reportApi.stops(
      filter.vehicleId,
      dayjs(filter.dates[0]).startOf('day').toISOString(),
      dayjs(filter.dates[1]).endOf('day').toISOString(),
      minMinutes.value,
    )
  } finally {
    stopsLoading.value = false
  }
}

function load(name: Tab = tab.value) {
  loaded.add(name)
  switch (name) {
    case 'mileage':
      return mileage.search()
    case 'online':
      return online.search()
    case 'daily':
      return daily.search()
    case 'alarms':
      return loadAlarms()
    case 'stops':
      if (!filter.vehicleId) ElMessage.info(t('report.stopsNeedVehicle'))
      return loadStops()
  }
}

watch(tab, (name) => {
  if (!loaded.has(name)) void load(name)
})

function exportCurrent() {
  const q = query()
  switch (tab.value) {
    case 'mileage':
      return reportApi.exportMileage(q)
    case 'online':
      return reportApi.exportOnline(q)
    case 'alarms':
      return reportApi.exportAlarms(q)
    case 'daily':
      return reportApi.exportDaily(q)
    case 'stops':
      if (!filter.vehicleId) return ElMessage.warning(t('report.pickVehicle'))
      return reportApi.exportStops(
        filter.vehicleId,
        dayjs(filter.dates[0]).startOf('day').toISOString(),
        dayjs(filter.dates[1]).endOf('day').toISOString(),
        minMinutes.value,
      )
  }
}

async function recompute() {
  await reportApi.recompute(filter.dates[1], filter.vehicleId)
  ElMessage.success(t('report.recomputeStarted', { date: filter.dates[1] }))
}

const mileageOption = computed<ChartOption>(() => {
  const rows = mileage.rows.slice(0, 20)
  return {
    tooltip: { trigger: 'axis' },
    grid: { left: 48, right: 16, top: 20, bottom: 60 },
    xAxis: { type: 'category', data: rows.map((r) => r.plateNo), axisLabel: { rotate: 40 } },
    yAxis: { type: 'value', name: 'km' },
    series: [{ type: 'bar', data: rows.map((r) => Number(r.mileageKm.toFixed(1))), barMaxWidth: 26 }],
  }
})

const onlineOption = computed<ChartOption>(() => ({
  tooltip: { trigger: 'axis' },
  legend: { data: [t('report.onlineRate'), t('report.onlineVehicles')], top: 0 },
  grid: { left: 48, right: 48, top: 30, bottom: 28 },
  xAxis: { type: 'category', data: onlineDaily.value.map((d) => d.date.slice(5)) },
  yAxis: [
    { type: 'value', name: '%', max: 100 },
    { type: 'value', name: t('report.unitVehicles'), splitLine: { show: false } },
  ],
  series: [
    {
      name: t('report.onlineRate'),
      type: 'line',
      smooth: true,
      data: onlineDaily.value.map((d) => Number((d.rate * 100).toFixed(1))),
    },
    {
      name: t('report.onlineVehicles'),
      type: 'bar',
      yAxisIndex: 1,
      barMaxWidth: 24,
      data: onlineDaily.value.map((d) => d.onlineVehicles),
    },
  ],
}))

const alarmOption = computed<ChartOption>(() => {
  const items = alarmStats.value?.items ?? []
  if (groupBy.value === 'DAY') {
    return {
      tooltip: { trigger: 'axis' },
      grid: { left: 48, right: 16, top: 20, bottom: 28 },
      xAxis: { type: 'category', data: items.map((i) => i.label) },
      yAxis: { type: 'value' },
      series: [{ type: 'line', smooth: true, areaStyle: { opacity: 0.15 }, data: items.map((i) => i.count) }],
    }
  }
  return {
    tooltip: { trigger: 'item' },
    legend: { type: 'scroll', orient: 'vertical', right: 0, top: 'middle' },
    series: [
      {
        type: 'pie',
        radius: ['40%', '70%'],
        center: ['38%', '50%'],
        data: items.slice(0, 15).map((i) => ({ name: i.label, value: i.count })),
      },
    ],
  }
})
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <div class="vh-query">
        <el-date-picker
          v-model="filter.dates"
          type="daterange"
          value-format="YYYY-MM-DD"
          :clearable="false"
          :range-separator="t('report.rangeTo')"
          style="width: 260px"
        />
        <OrgTreeSelect v-model="filter.orgId" />
        <VehicleSelect v-model="filter.vehicleId" />
        <el-button type="primary" @click="load()">
          <el-icon><Search /></el-icon>
          {{ t('common.action.search') }}
        </el-button>
        <el-button @click="exportCurrent">
          <el-icon><Download /></el-icon>
          {{ t('common.action.export') }}
        </el-button>
        <el-button v-if="can('setting:manage')" text @click="recompute">
          {{ t('report.recompute') }}
        </el-button>
      </div>
    </div>
    <el-tabs v-model="tab" class="vh-card report">
      <el-tab-pane :label="t('report.tabMileage')" name="mileage">
        <div class="report__chart"><EChart :option="mileageOption" :loading="mileage.loading" /></div>
        <el-table v-loading="mileage.loading" :data="mileage.rows" row-key="vehicleId">
          <el-table-column prop="plateNo" :label="t('report.plate')" width="120" />
          <el-table-column :label="t('common.label.org')" min-width="120">
            <template #default="{ row }">{{ org.nameOf(row.orgId) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.mileageKm')" width="110" sortable prop="mileageKm">
            <template #default="{ row }">{{ formatNumber(row.mileageKm, 1) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.driveTime')" width="130">
            <template #default="{ row }">{{ formatDuration(row.driveSeconds) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.maxSpeed')" width="100">
            <template #default="{ row }">{{ formatNumber(row.maxSpeed) }}</template>
          </el-table-column>
          <el-table-column prop="activeDays" :label="t('report.activeDays')" width="90" />
          <el-table-column prop="stopCount" :label="t('report.stopCount')" width="90" />
          <el-table-column prop="alarmCount" :label="t('report.alarmCount')" width="80" />
        </el-table>
        <TablePager :table="mileage" />
      </el-tab-pane>

      <el-tab-pane :label="t('report.tabOnline')" name="online">
        <div class="report__chart"><EChart :option="onlineOption" :loading="online.loading" /></div>
        <el-table v-loading="online.loading" :data="online.rows" row-key="vehicleId">
          <el-table-column prop="plateNo" :label="t('report.plate')" width="120" />
          <el-table-column :label="t('common.label.org')" min-width="120">
            <template #default="{ row }">{{ org.nameOf(row.orgId) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.onlineTime')" width="140">
            <template #default="{ row }">{{ formatDuration(row.onlineSeconds) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.onlineRate')" min-width="200">
            <template #default="{ row }">
              <el-progress :percentage="Math.round(row.onlineRate * 1000) / 10" :stroke-width="10" />
            </template>
          </el-table-column>
          <el-table-column prop="activeDays" :label="t('report.onlineDays')" width="90" />
        </el-table>
        <TablePager :table="online" />
      </el-tab-pane>

      <el-tab-pane :label="t('report.tabAlarms')" name="alarms">
        <div class="vh-query">
          <el-radio-group v-model="groupBy" size="small" @change="loadAlarms">
            <el-radio-button v-for="(n, g) in GROUP_BY" :key="g" :value="g">{{ n }}</el-radio-button>
          </el-radio-group>
          <span v-if="alarmStats" class="muted">
            {{
              t('report.total', {
                total: alarmStats.total,
                active: alarmStats.active,
                unhandled: alarmStats.unhandled,
              })
            }}
          </span>
        </div>
        <div class="report__body">
          <div class="report__chart report__chart--side">
            <EChart :option="alarmOption" :loading="alarmLoading" />
          </div>
          <el-table v-loading="alarmLoading" :data="alarmStats?.items ?? []" max-height="420" class="flex-1">
            <el-table-column prop="label" :label="t('report.group')" min-width="160" />
            <el-table-column prop="count" :label="t('report.count')" width="100" sortable />
          </el-table>
        </div>
      </el-tab-pane>

      <el-tab-pane :label="t('report.tabStops')" name="stops">
        <div class="vh-query">
          <span class="muted">{{ t('report.stopOver') }}</span>
          <el-input-number v-model="minMinutes" :min="1" :max="1440" size="small" />
          <span class="muted">{{ t('report.minutesHint') }}</span>
          <el-button size="small" @click="loadStops">{{ t('common.action.refresh') }}</el-button>
        </div>
        <el-table v-loading="stopsLoading" :data="stops" style="margin-top: 10px">
          <el-table-column :label="t('report.start')" width="170">
            <template #default="{ row }">{{ formatTime(row.start) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.end')" width="170">
            <template #default="{ row }">{{ formatTime(row.end) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.duration')" width="140">
            <template #default="{ row }">{{ formatDuration(row.seconds) }}</template>
          </el-table-column>
          <el-table-column label="ACC" width="70">
            <template #default="{ row }">
              {{ row.accOn ? t('common.state.on') : t('common.state.off') }}
            </template>
          </el-table-column>
          <el-table-column :label="t('report.position')">
            <template #default="{ row }">
              <span class="mono">{{ row.lng.toFixed(6) }}, {{ row.lat.toFixed(6) }}</span>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane :label="t('report.tabDaily')" name="daily">
        <el-table v-loading="daily.loading" :data="daily.rows">
          <el-table-column prop="date" :label="t('report.date')" width="110" />
          <el-table-column prop="plateNo" :label="t('report.plate')" width="110" />
          <el-table-column :label="t('report.mileageKm')" width="100">
            <template #default="{ row }">{{ formatNumber(row.mileageKm, 1) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.drive')" width="120">
            <template #default="{ row }">{{ formatDuration(row.driveSeconds) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.online')" width="120">
            <template #default="{ row }">{{ formatDuration(row.onlineSeconds) }}</template>
          </el-table-column>
          <el-table-column :label="t('report.maxAvgSpeed')" width="130">
            <template #default="{ row }">
              {{ formatNumber(row.maxSpeed) }} / {{ formatNumber(row.avgSpeed) }}
            </template>
          </el-table-column>
          <el-table-column prop="stopCount" :label="t('report.stops')" width="70" />
          <el-table-column prop="alarmCount" :label="t('report.alarms')" width="70" />
          <el-table-column prop="pointCount" :label="t('report.points')" width="80" />
          <el-table-column :label="t('report.firstLast')" min-width="200">
            <template #default="{ row }">
              {{ formatTime(row.firstAt, 'HH:mm') }} ~ {{ formatTime(row.lastAt, 'HH:mm') }}
            </template>
          </el-table-column>
        </el-table>
        <TablePager :table="daily" />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped lang="scss">
.report {
  &__chart {
    height: 240px;
    margin-bottom: 10px;

    &--side {
      flex: 0 0 48%;
      height: 360px;
    }
  }

  &__body {
    display: flex;
    gap: 16px;
    margin-top: 10px;
  }
}
</style>
