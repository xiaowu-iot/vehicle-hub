<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { alarmApi } from '@/api/alarm'
import { useTable } from '@/composables/useTable'
import { usePermission } from '@/composables/usePermission'
import { useRealtimeStore } from '@/stores/realtime'
import type { Id } from '@/types/common'
import type {
  AlarmHandleForm,
  AlarmLevel,
  AlarmQuery,
  AlarmRecord,
  AlarmSource,
  AlarmStats,
  AlarmTypeInfo,
  HandleStatus,
} from '@/types/alarm'
import { ALARM_LEVELS, ALARM_SOURCES, HANDLE_STATUS, levelOf } from '@/utils/alarm'
import { rangeParams, rangeShortcuts } from '@/utils/dates'
import { formatDuration, formatTime } from '@/utils/format'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import TablePager from '@/components/common/TablePager.vue'
import AlarmDetailDrawer from '@/components/alarm/AlarmDetailDrawer.vue'

const { t } = useI18n()
const { can } = usePermission()
const realtime = useRealtimeStore()
const range = ref<[Date, Date] | null>(null)
const typeCodes = ref<string[]>([])
const types = shallowRef<AlarmTypeInfo[]>([])
const stats = shallowRef<AlarmStats>()
const selected = shallowRef<AlarmRecord[]>([])
const fresh = ref(0)

/** 列表、统计、导出共用的查询条件：类型多选和时间范围不在 table.query 里 */
function withExtras<Q extends AlarmQuery>(q: Q): Q {
  return { ...q, types: typeCodes.value.join(',') || undefined, ...rangeParams(range.value) }
}

const table = useTable(
  async (q) => {
    const params = withExtras(q)
    const [page, s] = await Promise.all([
      alarmApi.page(params),
      alarmApi.stats(params).catch(() => undefined),
    ])
    stats.value = s
    fresh.value = 0
    return page
  },
  {
    keyword: '',
    vehicleId: undefined as Id | undefined,
    source: undefined as AlarmSource | undefined,
    minLevel: undefined as AlarmLevel | undefined,
    active: undefined as boolean | undefined,
    handleStatus: undefined as HandleStatus | undefined,
  } satisfies AlarmQuery,
)

const detail = reactive({ visible: false, id: null as Id | null })
const batch = reactive({
  visible: false,
  saving: false,
  form: { result: 'RESOLVED', remark: '', confirmToTerminal: false } as AlarmHandleForm,
})

function open(row: AlarmRecord) {
  detail.id = row.id
  detail.visible = true
}

async function doBatch() {
  batch.saving = true
  try {
    const results = await alarmApi.handleBatch(
      selected.value.map((r) => r.id),
      batch.form,
    )
    const failed = results.filter((r) => !r.success)
    if (failed.length)
      ElMessage.warning(
        t('alarm.list.batchPartial', {
          ok: results.length - failed.length,
          fail: failed.length,
          error: failed[0]?.error ?? '',
        }),
      )
    else ElMessage.success(t('alarm.list.handledCount', { n: results.length }))
    batch.visible = false
    void table.load()
  } finally {
    batch.saving = false
  }
}

function reset() {
  range.value = null
  typeCodes.value = []
  void table.reset()
}

let off: (() => void) | undefined
onMounted(async () => {
  types.value = await alarmApi.types().catch(() => [])
  // 有新报警时提示刷新，不自动刷新打断正在看的列表
  off = realtime.on('alarm.raised', () => fresh.value++)
})
onBeforeUnmount(() => off?.())
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item>
          <el-input v-model="table.query.keyword" :placeholder="t('alarm.list.keywordPh')" clearable />
        </el-form-item>
        <el-form-item><VehicleSelect v-model="table.query.vehicleId" /></el-form-item>
        <el-form-item>
          <el-select v-model="table.query.source" :placeholder="t('alarm.list.source')" clearable>
            <el-option v-for="(label, k) in ALARM_SOURCES" :key="k" :label="label" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select
            v-model="typeCodes"
            :placeholder="t('alarm.list.type')"
            multiple
            collapse-tags
            collapse-tags-tooltip
            filterable
            clearable
            style="width: 220px"
          >
            <el-option v-for="ty in types" :key="ty.code" :label="ty.name" :value="ty.code" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.minLevel" :placeholder="t('alarm.list.minLevel')" clearable>
            <el-option
              v-for="(l, k) in ALARM_LEVELS"
              :key="k"
              :label="t('alarm.list.levelAndAbove', { level: l.label })"
              :value="Number(k)"
            />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.handleStatus" :placeholder="t('alarm.list.handleStatus')" clearable>
            <el-option v-for="(s, k) in HANDLE_STATUS" :key="k" :label="s.label" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.active" :placeholder="t('alarm.list.activeFilter')" clearable>
            <el-option :label="t('alarm.list.active')" :value="true" />
            <el-option :label="t('alarm.list.ended')" :value="false" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-date-picker
            v-model="range"
            type="datetimerange"
            :shortcuts="rangeShortcuts"
            :start-placeholder="t('alarm.list.rangeStart')"
            :end-placeholder="t('alarm.list.rangeEnd')"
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
      <div class="vh-toolbar">
        <div class="vh-toolbar__left">
          <el-button
            v-if="can('alarm:handle')"
            type="primary"
            :disabled="!selected.length"
            @click="batch.visible = true"
          >
            {{ t('alarm.list.batchHandle', { n: selected.length }) }}
          </el-button>
          <el-button @click="alarmApi.export(withExtras(table.query))">
            <el-icon><Download /></el-icon>
            {{ t('common.action.export') }}
          </el-button>
          <el-button v-if="fresh" type="warning" plain @click="table.load()">
            {{ t('alarm.list.fresh', { n: fresh }) }}
          </el-button>
        </div>
        <div v-if="stats" class="vh-toolbar__right stats">
          <span>
            {{ t('alarm.list.total') }}
            <b>{{ stats.total }}</b>
          </span>
          <span>
            {{ t('alarm.list.active') }}
            <b class="text-danger">{{ stats.active }}</b>
          </span>
          <span>
            {{ t('alarm.list.unhandled') }}
            <b class="text-danger">{{ stats.unhandled }}</b>
          </span>
        </div>
      </div>
      <el-table
        v-loading="table.loading"
        :data="table.rows"
        row-key="id"
        @selection-change="(rows: AlarmRecord[]) => (selected = rows)"
        @row-dblclick="open"
      >
        <el-table-column v-if="can('alarm:handle')" type="selection" width="40" />
        <el-table-column :label="t('alarm.col.level')" width="70">
          <template #default="{ row }">
            <el-tag :type="levelOf(row.level).type" size="small" effect="dark">
              {{ row.levelName || levelOf(row.level).label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="typeName" :label="t('alarm.col.type')" min-width="140" />
        <el-table-column :label="t('alarm.col.vehicle')" width="120">
          <template #default="{ row }">{{ row.plateNo ?? row.terminalId }}</template>
        </el-table-column>
        <el-table-column :label="t('alarm.col.source')" width="100">
          <template #default="{ row }">{{ ALARM_SOURCES[row.source as AlarmSource] }}</template>
        </el-table-column>
        <el-table-column :label="t('alarm.col.startedAt')" width="165">
          <template #default="{ row }">{{ formatTime(row.startedAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('alarm.col.duration')" width="110">
          <template #default="{ row }">
            <el-tag v-if="row.active" type="danger" size="small">{{ t('alarm.list.active') }}</el-tag>
            <span v-else>{{ formatDuration(row.durationSeconds) }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('alarm.col.speed')" width="90">
          <template #default="{ row }">{{ row.maxSpeed ?? row.startSpeed ?? '—' }}</template>
        </el-table-column>
        <el-table-column prop="detail" :label="t('alarm.col.detail')" min-width="160" show-overflow-tooltip />
        <el-table-column :label="t('alarm.col.handle')" width="110">
          <template #default="{ row }">
            <el-tag :type="HANDLE_STATUS[row.handleStatus as HandleStatus].type" size="small">
              {{ HANDLE_STATUS[row.handleStatus as HandleStatus].label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="120" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="open(row as AlarmRecord)">
              {{ t('common.action.detail') }}
            </el-button>
            <router-link
              v-if="row.vehicleId && can('monitor:view')"
              :to="{ name: 'monitor', query: { vehicleId: row.vehicleId } }"
              class="vh-op-link"
            >
              {{ t('alarm.list.locate') }}
            </router-link>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>

    <AlarmDetailDrawer v-model="detail.visible" :alarm-id="detail.id" @handled="table.load()" />

    <el-dialog
      v-model="batch.visible"
      :title="t('alarm.list.batchTitle', { n: selected.length })"
      width="480px"
    >
      <el-form label-width="80px">
        <el-form-item :label="t('alarm.result.label')">
          <el-radio-group v-model="batch.form.result">
            <el-radio value="RESOLVED">{{ t('alarm.result.RESOLVED') }}</el-radio>
            <el-radio value="CONFIRMED">{{ t('alarm.result.CONFIRMED') }}</el-radio>
            <el-radio value="FALSE_ALARM">{{ t('alarm.result.FALSE_ALARM') }}</el-radio>
            <el-radio value="IGNORED">{{ t('alarm.result.IGNORED') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('alarm.handle.remark')">
          <el-input v-model="batch.form.remark" type="textarea" maxlength="500" />
        </el-form-item>
        <el-form-item label=" ">
          <el-checkbox v-model="batch.form.confirmToTerminal">
            {{ t('alarm.handle.confirmToTerminal') }}
          </el-checkbox>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="batch.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="batch.saving" @click="doBatch">
          {{ t('alarm.handle.submit') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.stats {
  gap: 16px;
  font-size: 13px;
}
</style>
