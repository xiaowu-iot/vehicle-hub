<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { monitorApi } from '@/api/monitor'
import { alarmApi } from '@/api/alarm'
import { reportApi } from '@/api/report'
import { useInterval } from '@/composables/useInterval'
import { useRealtimeStore } from '@/stores/realtime'
import type { DashboardSummary } from '@/types/monitor'
import type { ChartOption } from '@/components/chart/echarts'
import EChart from '@/components/chart/EChart.vue'
import StatCard from '@/components/common/StatCard.vue'
import { formatNumber, formatTime } from '@/utils/format'
import { levelOf } from '@/utils/alarm'

interface FeedItem {
  key: string
  time: string
  plate: string
  name: string
  level: number
}

const { t } = useI18n()
const summary = ref<DashboardSummary>()
const todayKm = ref<number | null>(null)
const feed = shallowRef<FeedItem[]>([])
const trend = shallowRef<{ days: string[]; km: number[]; alarms: number[] }>({ days: [], km: [], alarms: [] })
const realtime = useRealtimeStore()

const v = computed(() => summary.value?.vehicles)
const onlineRate = computed(() =>
  v.value && v.value.total
    ? t('dashboard.onlineRate', { rate: ((v.value.online / v.value.total) * 100).toFixed(1) })
    : undefined,
)

async function loadSummary() {
  summary.value = await monitorApi.dashboard().catch(() => summary.value)
}

/** 趋势来自日统计（每天凌晨算前一天），今天的里程从实时统计里取不到时显示「—」 */
async function loadTrend() {
  const points = await reportApi.trends(7).catch(() => [])
  trend.value = {
    days: points.map((p) => p.date),
    km: points.map((p) => p.mileageKm),
    alarms: points.map((p) => p.alarms),
  }
  const today = dayjs().format('YYYY-MM-DD')
  todayKm.value = points.find((p) => p.date === today)?.mileageKm ?? null
}

async function loadFeed() {
  // 没有报警查看权限时最新报警为空
  const page = await alarmApi.page({ page: 1, size: 12 }, { silent: true }).catch(() => null)
  feed.value =
    page?.items.map((a) => ({
      key: a.id,
      time: a.startedAt,
      plate: a.plateNo ?? a.terminalId,
      name: a.typeName,
      level: a.level,
    })) ?? []
}

const trendOption = computed<ChartOption>(() => ({
  tooltip: { trigger: 'axis' },
  legend: { data: [t('dashboard.mileageKm'), t('dashboard.alarmCount')], top: 0, right: 0 },
  grid: { left: 48, right: 44, top: 32, bottom: 28 },
  xAxis: { type: 'category', data: trend.value.days.map((d) => d.slice(5)) },
  yAxis: [
    { type: 'value', name: 'km' },
    { type: 'value', name: t('dashboard.alarmAxis'), splitLine: { show: false } },
  ],
  series: [
    { name: t('dashboard.mileageKm'), type: 'bar', data: trend.value.km, barMaxWidth: 28 },
    { name: t('dashboard.alarmCount'), type: 'line', yAxisIndex: 1, data: trend.value.alarms, smooth: true },
  ],
}))

const statusOption = computed<ChartOption>(() => {
  const s = v.value
  return {
    tooltip: { trigger: 'item' },
    legend: { bottom: 0, icon: 'circle' },
    series: [
      {
        type: 'pie',
        radius: ['48%', '72%'],
        center: ['50%', '44%'],
        label: { formatter: '{b}\n{c}' },
        data: s
          ? [
              { name: t('dashboard.driving'), value: s.driving, itemStyle: { color: '#16a34a' } },
              { name: t('dashboard.parked'), value: s.parked, itemStyle: { color: '#2563eb' } },
              {
                name: t('dashboard.offline'),
                value: s.offline - s.neverOnline,
                itemStyle: { color: '#9ca3af' },
              },
              { name: t('dashboard.neverOnline'), value: s.neverOnline, itemStyle: { color: '#cbd5e1' } },
            ]
          : [],
      },
    ],
  }
})

// 实时报警直接插到最新报警顶部
const offs: (() => void)[] = []
onMounted(() => {
  void loadTrend()
  void loadFeed()
  offs.push(
    realtime.on('alarm.raised', (m) => {
      const a = m.data.alarm
      feed.value = [
        {
          key: String(a.alarmId),
          time: a.startedAt,
          plate: a.device.plateNo ?? a.device.terminalId,
          name: a.typeName,
          level: a.level,
        },
        ...feed.value,
      ].slice(0, 12)
    }),
  )
})
onBeforeUnmount(() => offs.forEach((off) => off()))
useInterval(() => void loadSummary(), 30_000, { immediate: true })
</script>

<template>
  <div class="vh-page dashboard">
    <div class="dashboard__stats">
      <StatCard :label="t('dashboard.totalVehicles')" :value="v?.total" icon="Van" />
      <StatCard
        :label="t('dashboard.online')"
        :value="v?.online"
        icon="Connection"
        color="#16a34a"
        :sub="onlineRate"
      />
      <StatCard :label="t('dashboard.drivingNow')" :value="v?.driving" icon="Odometer" color="#0891b2" />
      <StatCard :label="t('dashboard.alarming')" :value="v?.alarming" icon="Bell" color="#dc2626" />
      <StatCard
        :label="t('dashboard.todayMileage')"
        :value="todayKm == null ? '—' : formatNumber(todayKm, 1)"
        icon="Guide"
        color="#7c3aed"
      />
      <StatCard
        :label="t('dashboard.todaySafety')"
        :value="summary?.safetyAlarmsToday"
        icon="Warning"
        color="#f59e0b"
      />
      <StatCard
        :label="t('dashboard.todayMedia')"
        :value="summary?.mediaToday"
        icon="Picture"
        color="#db2777"
      />
      <StatCard
        :label="t('dashboard.totalTerminals')"
        :value="summary?.terminals"
        icon="Cpu"
        color="#65a30d"
      />
    </div>
    <div class="dashboard__row">
      <div class="vh-card dashboard__trend">
        <h3 class="vh-card__title">{{ t('dashboard.trend7d') }}</h3>
        <EChart :option="trendOption" />
      </div>
      <div class="vh-card dashboard__status">
        <h3 class="vh-card__title">{{ t('dashboard.vehicleStatus') }}</h3>
        <EChart :option="statusOption" />
      </div>
      <div class="vh-card dashboard__feed">
        <h3 class="vh-card__title">
          {{ t('dashboard.latestAlarms') }}
          <router-link v-permission="'alarm:view'" to="/alarms" class="dashboard__more">
            {{ t('dashboard.all') }}
          </router-link>
        </h3>
        <el-scrollbar>
          <el-empty v-if="!feed.length" :description="t('dashboard.noAlarms')" :image-size="64" />
          <div v-for="item in feed" :key="item.key" class="feed-item">
            <el-tag :type="levelOf(item.level).type" size="small" effect="dark">
              {{ levelOf(item.level).label }}
            </el-tag>
            <span class="feed-item__plate">{{ item.plate }}</span>
            <span class="feed-item__name ellipsis">{{ item.name }}</span>
            <span class="feed-item__time muted">{{ formatTime(item.time, 'MM-DD HH:mm:ss') }}</span>
          </div>
        </el-scrollbar>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.dashboard {
  &__stats {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 12px;
  }

  &__row {
    display: grid;
    flex: 1;
    grid-template-columns: 2fr 1.2fr 1.6fr;
    gap: 12px;
    min-height: 340px;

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

  &__more {
    font-size: 13px;
    font-weight: normal;
  }
}

.feed-item {
  display: flex;
  gap: 8px;
  align-items: center;
  padding: 8px 2px;
  font-size: 13px;
  border-bottom: 1px dashed var(--vh-border);

  &__plate {
    flex: none;
    font-weight: 600;
  }

  &__name {
    flex: 1;
  }

  &__time {
    flex: none;
    font-size: 12px;
  }
}

@media (max-width: 1280px) {
  .dashboard__row {
    grid-template-columns: 1fr 1fr;
  }
}
</style>
