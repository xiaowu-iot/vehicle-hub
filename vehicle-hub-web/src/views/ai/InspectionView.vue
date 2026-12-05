<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { aiApi } from '@/api/ai'
import { useTable } from '@/composables/useTable'
import { usePermission } from '@/composables/usePermission'
import type { ActionStatus, ActionView, AiDailyReport, PatrolView, ReviewVerdict } from '@/types/ai'
import { formatTime } from '@/utils/format'
import AiDisabledAlert from '@/components/ai/AiDisabledAlert.vue'
import MarkdownText from '@/components/ai/MarkdownText.vue'
import ActionCard from '@/components/ai/ActionCard.vue'
import JsonBlock from '@/components/common/JsonBlock.vue'
import TablePager from '@/components/common/TablePager.vue'

/**
 * 巡检结果：运维值守 Agent 的定时巡检、主动安全报警的 AI 复核、安全日报、待确认的动作。
 * 巡检发现的问题只生成「建议动作」，要人在这里确认才执行。
 */
type Tab = 'patrols' | 'reviews' | 'reports' | 'actions'
const { t } = useI18n()
const { can } = usePermission()
const tab = ref<Tab>(can('agent:manage') ? 'patrols' : can('alarm:view') ? 'reviews' : 'actions')
const loaded = new Set<Tab>()

/** 标签颜色；文字在 ai.inspection.severity.<级别> / verdict.<结论> */
const SEVERITY: Record<string, 'success' | 'info' | 'warning' | 'danger'> = {
  OK: 'success',
  INFO: 'info',
  WARN: 'warning',
  CRITICAL: 'danger',
}
const VERDICT: Record<ReviewVerdict, 'danger' | 'success' | 'info'> = {
  REAL: 'danger',
  FALSE_ALARM: 'success',
  UNCERTAIN: 'info',
}
const ACTION_STATUSES = ['PENDING', 'SUCCEEDED', 'FAILED', 'REJECTED', 'EXPIRED'] as const

const patrols = useTable((q) => aiApi.patrols(q), { onlyProblems: false }, { immediate: false })
const reviews = useTable(
  (q) => aiApi.reviews(q),
  { verdict: undefined as ReviewVerdict | undefined, autoMarked: undefined as boolean | undefined },
  { immediate: false },
)
const reports = useTable((q) => aiApi.dailyReports(q), {}, { immediate: false })
const actions = useTable(
  (q) => aiApi.actions(q),
  { status: 'PENDING' as ActionStatus | undefined },
  { immediate: false },
)

const patrol = ref<PatrolView>()
const report = ref<AiDailyReport>()
const running = ref(false)
const gen = reactive({ day: dayjs().subtract(1, 'day').format('YYYY-MM-DD'), loading: false })

function loadTab(name: Tab) {
  if (loaded.has(name)) return
  loaded.add(name)
  void { patrols, reviews, reports, actions }[name].load()
}
watch(tab, loadTab, { immediate: true })

async function runPatrol() {
  running.value = true
  try {
    patrol.value = await aiApi.runPatrol()
    void patrols.search()
  } finally {
    running.value = false
  }
}

async function generate() {
  gen.loading = true
  try {
    report.value = await aiApi.generateDailyReport(gen.day)
    void reports.load()
  } finally {
    gen.loading = false
  }
}

async function rerun(alarmKey: string) {
  await aiApi.rerunReview(alarmKey)
  ElMessage.success(t('ai.inspection.rerunDone'))
  void reviews.load()
}

function onActionUpdated(updated: ActionView) {
  actions.rows = actions.rows.map((a) => (a.id === updated.id ? updated : a))
}
</script>

<template>
  <div class="vh-page">
    <AiDisabledAlert />
    <el-tabs v-model="tab" class="vh-card">
      <el-tab-pane v-if="can('agent:manage')" :label="t('ai.inspection.patrolsTab')" name="patrols">
        <div class="vh-toolbar">
          <el-checkbox v-model="patrols.query.onlyProblems" @change="patrols.search()">
            {{ t('ai.inspection.onlyProblems') }}
          </el-checkbox>
          <el-button type="primary" :loading="running" @click="runPatrol">
            <el-icon><Aim /></el-icon>
            {{ t('ai.inspection.runNow') }}
          </el-button>
        </div>
        <el-table
          v-loading="patrols.loading"
          :data="patrols.rows"
          row-key="id"
          @row-click="(r: PatrolView) => (patrol = r)"
        >
          <el-table-column :label="t('common.label.time')" width="170">
            <template #default="{ row }">{{ formatTime(row.startedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('ai.inspection.conclusion')" width="90">
            <template #default="{ row }">
              <el-tag :type="SEVERITY[row.severity] ?? 'info'" size="small">
                {{ SEVERITY[row.severity] ? t(`ai.inspection.severity.${row.severity}`) : row.severity }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="findingCount" :label="t('ai.inspection.findings')" width="70" />
          <el-table-column :label="t('ai.inspection.analysis')" min-width="300">
            <template #default="{ row }">
              <span class="ellipsis">{{ row.analysis ?? '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('ai.inspection.suggestedActions')" width="90">
            <template #default="{ row }">{{ row.actionIds.length || '—' }}</template>
          </el-table-column>
        </el-table>
        <TablePager :table="patrols" />
      </el-tab-pane>

      <el-tab-pane v-if="can('alarm:view')" :label="t('ai.inspection.reviewsTab')" name="reviews">
        <div class="vh-query">
          <el-select
            v-model="reviews.query.verdict"
            :placeholder="t('ai.inspection.conclusion')"
            clearable
            @change="reviews.search()"
          >
            <el-option
              v-for="(_, k) in VERDICT"
              :key="k"
              :label="t(`ai.inspection.verdict.${k}`)"
              :value="k"
            />
          </el-select>
          <el-select
            v-model="reviews.query.autoMarked"
            :placeholder="t('ai.inspection.autoMarked')"
            clearable
            @change="reviews.search()"
          >
            <el-option :label="t('ai.inspection.autoMarkedYes')" :value="true" />
            <el-option :label="t('ai.inspection.autoMarkedNo')" :value="false" />
          </el-select>
        </div>
        <el-table v-loading="reviews.loading" :data="reviews.rows" row-key="id" style="margin-top: 10px">
          <el-table-column :label="t('ai.inspection.alarmTime')" width="165">
            <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('ai.inspection.vehicle')" width="120">
            <template #default="{ row }">{{ row.plateNo ?? row.terminalId }}</template>
          </el-table-column>
          <el-table-column prop="typeName" :label="t('common.label.type')" min-width="130" />
          <el-table-column prop="imageCount" :label="t('ai.inspection.images')" width="60" />
          <el-table-column :label="t('ai.inspection.conclusion')" width="100">
            <template #default="{ row }">
              <el-tag v-if="row.verdict" :type="VERDICT[row.verdict as ReviewVerdict]" size="small">
                {{ t(`ai.inspection.verdict.${row.verdict}`) }}
              </el-tag>
              <el-tag v-else type="info" size="small">
                {{ row.status === 'SKIPPED' ? t('ai.inspection.skipped') : t('ai.inspection.failed') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('ai.inspection.confidence')" width="80">
            <template #default="{ row }">
              {{ row.confidence != null ? `${Math.round(row.confidence * 100)}%` : '—' }}
            </template>
          </el-table-column>
          <el-table-column :label="t('ai.inspection.reason')" min-width="240" show-overflow-tooltip>
            <template #default="{ row }">{{ row.reason ?? row.error }}</template>
          </el-table-column>
          <el-table-column :label="t('ai.inspection.archived')" width="70">
            <template #default="{ row }">{{ row.autoMarked ? t('ai.inspection.auto') : '—' }}</template>
          </el-table-column>
          <el-table-column label="" width="90" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="rerun(row.alarmKey)">
                {{ t('ai.inspection.rerun') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <TablePager :table="reviews" />
      </el-tab-pane>

      <el-tab-pane v-if="can('report:view')" :label="t('ai.inspection.reportsTab')" name="reports">
        <div class="vh-toolbar">
          <span class="muted">{{ t('ai.inspection.reportHint') }}</span>
          <div v-if="can('ai:manage')" class="vh-toolbar__right">
            <el-date-picker v-model="gen.day" type="date" value-format="YYYY-MM-DD" :clearable="false" />
            <el-button type="primary" :loading="gen.loading" @click="generate">
              {{ t('ai.inspection.generate') }}
            </el-button>
          </div>
        </div>
        <el-table
          v-loading="reports.loading"
          :data="reports.rows"
          row-key="day"
          @row-click="(r: AiDailyReport) => (report = r)"
        >
          <el-table-column prop="day" :label="t('ai.inspection.date')" width="120" />
          <el-table-column :label="t('ai.inspection.vehiclesOnline')" width="120">
            <template #default="{ row }">
              {{ row.facts.vehicleTotal }} / {{ row.facts.terminalsOnlineDay }}
            </template>
          </el-table-column>
          <el-table-column :label="t('ai.inspection.safetyAlarms')" width="120">
            <template #default="{ row }">{{ row.facts.safetyAlarmTotal }}</template>
          </el-table-column>
          <el-table-column :label="t('ai.inspection.platformAlarms')" width="150">
            <template #default="{ row }">
              {{ row.facts.platformAlarmTotal }} ({{ row.facts.platformAlarmHandled }})
            </template>
          </el-table-column>
          <el-table-column :label="t('ai.inspection.summary')" min-width="260">
            <template #default="{ row }">
              <span class="ellipsis">{{ row.content }}</span>
            </template>
          </el-table-column>
        </el-table>
        <TablePager :table="reports" />
      </el-tab-pane>

      <el-tab-pane :label="t('ai.inspection.actionsTab')" name="actions">
        <div class="vh-query">
          <el-select
            v-model="actions.query.status"
            :placeholder="t('common.label.status')"
            clearable
            @change="actions.search()"
          >
            <el-option v-for="s in ACTION_STATUSES" :key="s" :label="t(`ai.action.status.${s}`)" :value="s" />
          </el-select>
          <span class="muted">{{ t('ai.inspection.actionsHint') }}</span>
        </div>
        <div v-loading="actions.loading" class="actions">
          <div v-for="a in actions.rows" :key="a.id" class="actions__item">
            <div class="muted actions__meta">
              {{ formatTime(a.createdAt) }} · {{ a.source }} · {{ a.username ?? '' }}
            </div>
            <ActionCard :action="a" @updated="onActionUpdated" />
          </div>
          <el-empty
            v-if="!actions.rows.length && !actions.loading"
            :description="t('ai.inspection.noActions')"
            :image-size="56"
          />
        </div>
        <TablePager :table="actions" />
      </el-tab-pane>
    </el-tabs>

    <el-drawer
      :model-value="!!patrol"
      :title="t('ai.inspection.patrolTitle', { time: formatTime(patrol?.startedAt) })"
      size="680px"
      @close="patrol = undefined"
    >
      <template v-if="patrol">
        <div v-for="f in patrol.findings ?? []" :key="f.code" class="finding">
          <div class="finding__title">
            <el-tag :type="SEVERITY[f.severity] ?? 'info'" size="small">
              {{ t(`ai.inspection.severity.${f.severity}`) }}
            </el-tag>
            {{ f.title }}
          </div>
          <div class="muted">{{ f.detail }}</div>
          <div v-for="s in f.suggestions" :key="s.title" class="finding__suggest">
            {{ t('ai.diagnose.suggestion', { text: s.title }) }}
          </div>
        </div>
        <template v-if="patrol.analysis">
          <h4>{{ t('ai.inspection.analysis') }}</h4>
          <MarkdownText :text="patrol.analysis" />
        </template>
        <h4>{{ t('ai.inspection.metrics') }}</h4>
        <JsonBlock :value="patrol.metrics" />
        <p v-if="patrol.actionIds.length" class="muted">
          {{ t('ai.inspection.generatedActions', { n: patrol.actionIds.length }) }}
        </p>
      </template>
    </el-drawer>

    <el-drawer
      :model-value="!!report"
      :title="t('ai.inspection.reportTitle', { day: report?.day ?? '' })"
      size="680px"
      @close="report = undefined"
    >
      <template v-if="report">
        <MarkdownText :text="report.content" />
        <h4>{{ t('ai.inspection.facts') }}</h4>
        <JsonBlock :value="report.facts" max-height="400px" />
        <div class="muted">{{ report.model }} · {{ formatTime(report.generatedAt) }}</div>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped lang="scss">
h4 {
  margin: 16px 0 8px;
}

.actions {
  min-height: 120px;
  margin-top: 10px;

  &__meta {
    font-size: 12px;
  }

  &__item {
    max-width: 760px;
    margin-bottom: 10px;
  }
}

.finding {
  padding: 8px 10px;
  margin-bottom: 8px;
  font-size: 13px;
  background: var(--el-fill-color-lighter);
  border-radius: 4px;

  &__title {
    display: flex;
    gap: 6px;
    align-items: center;
    font-weight: 600;
  }

  &__suggest {
    margin-top: 4px;
    color: var(--el-color-primary);
  }
}
</style>
