<script setup lang="ts">
import { computed, onActivated, onMounted, ref, shallowRef } from 'vue'
import { useRoute } from 'vue-router'
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { pushApi } from '@/api/integration'
import { useTable } from '@/composables/useTable'
import { usePermission } from '@/composables/usePermission'
import type { Id } from '@/types/common'
import type { DeadLetter, PushMinuteStat, PushTargetView, RecentError } from '@/types/integration'
import { rangeParams, rangeShortcuts } from '@/utils/dates'
import { formatTime } from '@/utils/format'
import EChart from '@/components/chart/EChart.vue'
import type { ChartOption } from '@/components/chart/echarts'
import JsonBlock from '@/components/common/JsonBlock.vue'
import TablePager from '@/components/common/TablePager.vue'

/** 投递监控：按分钟的成功 / 失败 / 死信和耗时，最近失败明细，死信查询和重投 */
const { t } = useI18n()
const route = useRoute()
const { can } = usePermission()
const targets = shallowRef<PushTargetView[]>([])
const targetId = ref<Id>()
const hours = ref(1)
const stats = shallowRef<PushMinuteStat[]>([])
const failures = shallowRef<RecentError[]>([])
const statsLoading = ref(false)
const deadRange = ref<[Date, Date] | null>(null)
const dead = useTable(
  (q) => pushApi.deadLetters({ ...q, targetId: targetId.value, ...rangeParams(deadRange.value) }),
  {},
  { immediate: false },
)
const payload = ref<DeadLetter>()

async function loadStats() {
  if (!targetId.value) return
  statsLoading.value = true
  try {
    const from = dayjs().subtract(hours.value, 'hour').toISOString()
    ;[stats.value, failures.value] = await Promise.all([
      pushApi.stats(targetId.value, from, new Date().toISOString()),
      pushApi.failures(targetId.value).catch(() => []),
    ])
  } finally {
    statsLoading.value = false
  }
}

function reload() {
  void loadStats()
  void dead.search()
}

const option = computed<ChartOption>(() => ({
  tooltip: { trigger: 'axis' },
  legend: {
    data: [
      t('integration.delivery.success'),
      t('integration.delivery.failure'),
      t('integration.delivery.dead'),
      t('integration.delivery.avgLatency'),
    ],
    top: 0,
  },
  grid: { left: 48, right: 56, top: 34, bottom: 28 },
  xAxis: { type: 'time' },
  yAxis: [
    { type: 'value', name: t('integration.delivery.unitCount') },
    { type: 'value', name: 'ms', splitLine: { show: false } },
  ],
  series: [
    {
      name: t('integration.delivery.success'),
      type: 'bar',
      stack: 'n',
      data: stats.value.map((s) => [s.minute, s.success]),
      itemStyle: { color: '#16a34a' },
    },
    {
      name: t('integration.delivery.failure'),
      type: 'bar',
      stack: 'n',
      data: stats.value.map((s) => [s.minute, s.failure]),
      itemStyle: { color: '#f59e0b' },
    },
    {
      name: t('integration.delivery.dead'),
      type: 'bar',
      stack: 'n',
      data: stats.value.map((s) => [s.minute, s.dead]),
      itemStyle: { color: '#dc2626' },
    },
    {
      name: t('integration.delivery.avgLatency'),
      type: 'line',
      yAxisIndex: 1,
      showSymbol: false,
      data: stats.value.map((s) => [s.minute, Math.round(s.avgLatencyMs)]),
    },
  ],
}))

const totals = computed(() =>
  stats.value.reduce(
    (acc, s) => ({
      success: acc.success + s.success,
      failure: acc.failure + s.failure,
      dead: acc.dead + s.dead,
    }),
    { success: 0, failure: 0, dead: 0 },
  ),
)

async function redeliver(row: DeadLetter) {
  await pushApi.redeliver(row.id)
  ElMessage.success(t('integration.delivery.requeued'))
  void dead.load()
}

async function redeliverRange() {
  const r = rangeParams(deadRange.value)
  if (!r.from || !r.to) {
    ElMessage.warning(t('integration.delivery.pickRange'))
    return
  }
  try {
    await ElMessageBox.confirm(
      t('integration.delivery.confirmRange'),
      t('integration.delivery.confirmTitle'),
      { type: 'warning' },
    )
  } catch {
    return
  }
  const { count } = await pushApi.redeliverRange(targetId.value, r.from, r.to)
  ElMessage.success(t('integration.delivery.requeuedCount', { n: count }))
  void dead.load()
}

function applyQuery() {
  const id = route.query.targetId
  if (typeof id === 'string' && id && id !== targetId.value) {
    targetId.value = id
    reload()
  }
}

onMounted(async () => {
  targets.value = await pushApi.targets().catch(() => [])
  if (!route.query.targetId && targets.value[0]) {
    targetId.value = targets.value[0].id
    reload()
  }
  applyQuery()
})
onActivated(applyQuery)
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <div class="vh-query">
        <el-select
          v-model="targetId"
          :placeholder="t('integration.delivery.target')"
          style="width: 220px"
          @change="reload"
        >
          <el-option v-for="tg in targets" :key="tg.id" :label="tg.name" :value="tg.id" />
        </el-select>
        <el-radio-group v-model="hours" @change="loadStats">
          <el-radio-button :value="1">{{ t('integration.delivery.hour1') }}</el-radio-button>
          <el-radio-button :value="6">{{ t('integration.delivery.hour6') }}</el-radio-button>
          <el-radio-button :value="24">{{ t('integration.delivery.hour24') }}</el-radio-button>
          <el-radio-button :value="168">{{ t('integration.delivery.day7') }}</el-radio-button>
        </el-radio-group>
        <el-button @click="reload">
          <el-icon><Refresh /></el-icon>
          {{ t('common.action.refresh') }}
        </el-button>
        <span class="muted">{{ t('integration.delivery.totals', totals) }}</span>
      </div>
    </div>
    <div class="delivery">
      <div class="vh-card delivery__chart">
        <h3 class="vh-card__title">{{ t('integration.delivery.perMinute') }}</h3>
        <EChart :option="option" :loading="statsLoading" />
      </div>
      <div class="vh-card delivery__failures">
        <h3 class="vh-card__title">{{ t('integration.delivery.recentFailures') }}</h3>
        <el-scrollbar>
          <el-empty
            v-if="!failures.length"
            :description="t('integration.delivery.noFailures')"
            :image-size="48"
          />
          <div v-for="(f, i) in failures" :key="i" class="failure">
            <div class="muted">{{ formatTime(f.time, 'MM-DD HH:mm:ss') }} · {{ f.subject }}</div>
            <div class="text-danger">{{ f.message }}</div>
          </div>
        </el-scrollbar>
      </div>
    </div>
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <div class="vh-toolbar__left">
          <b>{{ t('integration.delivery.deadLetters') }}</b>
          <el-date-picker
            v-model="deadRange"
            type="datetimerange"
            :shortcuts="rangeShortcuts"
            :start-placeholder="t('integration.delivery.deadStart')"
            :end-placeholder="t('integration.delivery.deadEnd')"
            style="width: 340px"
            @change="dead.search()"
          />
        </div>
        <el-button v-if="can('push:manage')" @click="redeliverRange">
          {{ t('integration.delivery.redeliverRange') }}
        </el-button>
      </div>
      <el-table v-loading="dead.loading" :data="dead.rows" row-key="id">
        <el-table-column prop="eventType" :label="t('integration.delivery.event')" width="130" />
        <el-table-column :label="t('integration.delivery.terminal')" width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.delivery.occurredAt')" width="165">
          <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
        </el-table-column>
        <el-table-column prop="attempts" :label="t('integration.delivery.attempts')" width="90" />
        <el-table-column
          prop="lastError"
          :label="t('integration.delivery.lastError')"
          min-width="220"
          show-overflow-tooltip
        />
        <el-table-column :label="t('integration.delivery.deadAt')" width="165">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="150" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="payload = row as DeadLetter">
              {{ t('integration.delivery.payloadBtn') }}
            </el-button>
            <el-button v-if="can('push:manage')" link type="primary" @click="redeliver(row as DeadLetter)">
              {{ t('integration.delivery.redeliver') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="dead" />
    </div>
    <el-dialog
      :model-value="!!payload"
      :title="t('integration.delivery.payloadTitle')"
      width="640px"
      @close="payload = undefined"
    >
      <JsonBlock v-if="payload" :value="payload.payload" max-height="60vh" />
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.delivery {
  display: grid;
  grid-template-columns: 2fr 1fr;
  gap: 12px;
  height: 300px;

  > .vh-card {
    display: flex;
    flex-direction: column;
    min-height: 0;

    > :last-child {
      flex: 1;
      min-height: 0;
    }
  }
}

.failure {
  padding: 6px 0;
  font-size: 12.5px;
  border-bottom: 1px dashed var(--vh-border);
}
</style>
