<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { fenceApi, ruleApi } from '@/api/alarm'
import { useList, useTable } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { useOrgStore } from '@/stores/org'
import type { Id } from '@/types/common'
import type {
  AlarmRuleForm,
  AlarmRuleView,
  FenceView,
  RuleParams,
  RuleType,
  RuleTypeInfo,
} from '@/types/alarm'
import { ALARM_LEVELS } from '@/utils/alarm'
import { deepClone } from '@/utils/clone'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import TablePager from '@/components/common/TablePager.vue'
import ScheduleEditor from '@/components/alarm/ScheduleEditor.vue'

/** 每种规则的默认参数，切换类型时用 */
const DEFAULTS: { [K in RuleType]: Extract<RuleParams, { type: K }> } = {
  OVERSPEED: { type: 'OVERSPEED', speedLimit: 80, useVehicleLimit: true, durationSeconds: 10 },
  FATIGUE: { type: 'FATIGUE', maxDrivingMinutes: 240, minRestMinutes: 20, movingSpeed: 5 },
  OFFLINE_TIMEOUT: { type: 'OFFLINE_TIMEOUT', timeoutMinutes: 30 },
  PARKING_TIMEOUT: { type: 'PARKING_TIMEOUT', maxMinutes: 60, accOnOnly: false },
  FENCE_IN_OUT: { type: 'FENCE_IN_OUT', fenceIds: [], alarmOnEnter: true, alarmOnExit: true },
  FENCE_OVERSPEED: { type: 'FENCE_OVERSPEED', fenceIds: [], speedLimit: null, durationSeconds: 10 },
  FENCE_STAY: { type: 'FENCE_STAY', fenceIds: [], maxMinutes: 30 },
  ROUTE_DEVIATION: { type: 'ROUTE_DEVIATION', fenceIds: [], durationSeconds: 30 },
}
const RULE_TYPES = Object.keys(DEFAULTS) as RuleType[]

const { t } = useI18n()
const typeNames = computed(
  () => Object.fromEntries(RULE_TYPES.map((k) => [k, t(`alarm.rule.type.${k}`)])) as Record<RuleType, string>,
)
const org = useOrgStore()
const tab = ref('rules')
const ruleTypes = shallowRef<RuleTypeInfo[]>([])
const fences = shallowRef<FenceView[]>([])
const table = useTable((q) => ruleApi.page(q), {
  keyword: '',
  ruleType: undefined as RuleType | undefined,
  enabled: undefined as boolean | undefined,
})
const limits = useList(() => ruleApi.speedLimits(), { immediate: false })
const dialog = useFormDialog<AlarmRuleForm>({
  name: '',
  params: { ...DEFAULTS.OVERSPEED },
  orgIds: [],
  vehicleIds: [],
  schedule: null,
  level: 0,
  enabled: true,
  remark: '',
})
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('alarm.rule.nameRequired') }],
}))
const limitForm = reactive({ vehicleId: undefined as Id | undefined, speedLimit: 80 })

const typeInfo = computed(() => ruleTypes.value.find((r) => r.type === dialog.form.params.type))
const needsFence = computed(() => 'fenceIds' in dialog.form.params)
const routeOnly = computed(() => dialog.form.params.type === 'ROUTE_DEVIATION')
const fenceOptions = computed(() =>
  fences.value.filter((f) => (routeOnly.value ? f.shape === 'ROUTE' : true)),
)

function changeType(type: RuleType) {
  dialog.form.params = deepClone(DEFAULTS[type])
}

function summary(p: RuleParams): string {
  switch (p.type) {
    case 'OVERSPEED':
      return (
        t('alarm.rule.sum.OVERSPEED', { limit: p.speedLimit, seconds: p.durationSeconds }) +
        (p.useVehicleLimit ? t('alarm.rule.sum.vehicleLimitFirst') : '')
      )
    case 'FATIGUE':
      return t('alarm.rule.sum.FATIGUE', { max: p.maxDrivingMinutes, rest: p.minRestMinutes })
    case 'OFFLINE_TIMEOUT':
      return t('alarm.rule.sum.OFFLINE_TIMEOUT', { n: p.timeoutMinutes })
    case 'PARKING_TIMEOUT':
      return (
        t('alarm.rule.sum.PARKING_TIMEOUT', { n: p.maxMinutes }) +
        (p.accOnOnly ? t('alarm.rule.sum.accOnOnly') : '')
      )
    case 'FENCE_IN_OUT':
      return t('alarm.rule.sum.FENCE_IN_OUT', {
        events: [p.alarmOnEnter && t('alarm.rule.sum.enter'), p.alarmOnExit && t('alarm.rule.sum.exit')]
          .filter(Boolean)
          .join(' / '),
        fences: fenceText(p.fenceIds),
      })
    case 'FENCE_OVERSPEED':
      return t('alarm.rule.sum.FENCE_OVERSPEED', {
        limit: p.speedLimit ?? t('alarm.rule.sum.fenceLimit'),
        fences: fenceText(p.fenceIds),
      })
    case 'FENCE_STAY':
      return t('alarm.rule.sum.FENCE_STAY', { n: p.maxMinutes, fences: fenceText(p.fenceIds) })
    case 'ROUTE_DEVIATION':
      return t('alarm.rule.sum.ROUTE_DEVIATION', { n: p.durationSeconds, fences: fenceText(p.fenceIds) })
  }
}

function fenceText(ids: Id[]) {
  return ids.length
    ? ids.map((id) => fences.value.find((f) => f.id === id)?.name ?? id).join(t('alarm.rule.fenceSep'))
    : t('alarm.rule.allBoundFences')
}

function scopeText(row: AlarmRuleView) {
  if (!row.orgIds.length && !row.vehicleIds.length) return t('alarm.rule.allVehicles')
  const parts: string[] = []
  if (row.orgIds.length) parts.push(row.orgIds.map((id) => org.nameOf(id)).join(t('alarm.rule.fenceSep')))
  if (row.vehicleIds.length) parts.push(t('alarm.rule.vehicleCount', { n: row.vehicleIds.length }))
  return parts.join(' + ')
}

function edit(row: AlarmRuleView) {
  dialog.open(row.id, {
    name: row.name,
    params: row.params,
    orgIds: row.orgIds,
    vehicleIds: row.vehicleIds,
    schedule: row.schedule?.slots.length ? row.schedule : null,
    level: row.level,
    enabled: row.enabled,
    remark: row.remark ?? '',
  })
}

async function save() {
  if (await dialog.submit((f, id) => (id ? ruleApi.update(id, f) : ruleApi.create(f)))) void table.load()
}

async function toggle(row: AlarmRuleView) {
  await ruleApi.setEnabled(row.id, !row.enabled)
  ElMessage.success(row.enabled ? t('alarm.rule.disabled') : t('alarm.rule.enabledMsg'))
  void table.load()
}

async function remove(row: AlarmRuleView) {
  if (
    await confirmAction(t('alarm.rule.confirmDelete', { name: row.name }), () => ruleApi.remove(row.id), {
      danger: true,
    })
  ) {
    void table.load()
  }
}

async function saveLimit(vehicleId: Id | undefined, speedLimit: number) {
  if (!vehicleId) {
    ElMessage.warning(t('alarm.rule.pickVehicle'))
    return
  }
  await ruleApi.setSpeedLimit(vehicleId, speedLimit)
  ElMessage.success(speedLimit ? t('alarm.rule.limitSet') : t('alarm.rule.limitCancelled'))
  void limits.load()
}

onMounted(async () => {
  void org.load()
  ;[ruleTypes.value, fences.value] = await Promise.all([
    ruleApi.types().catch(() => []),
    fenceApi
      .page({ page: 1, size: 500 })
      .then((p) => p.items)
      .catch(() => []),
  ])
})
</script>

<template>
  <div class="vh-page">
    <el-tabs
      v-model="tab"
      class="vh-card"
      @tab-change="(name: string | number) => name === 'limits' && limits.load()"
    >
      <el-tab-pane :label="t('alarm.rule.tabRules')" name="rules">
        <div class="vh-toolbar">
          <el-form class="vh-query" @submit.prevent="table.search()">
            <el-form-item>
              <el-input v-model="table.query.keyword" :placeholder="t('alarm.rule.namePh')" clearable />
            </el-form-item>
            <el-form-item>
              <el-select v-model="table.query.ruleType" :placeholder="t('alarm.rule.typePh')" clearable>
                <el-option v-for="(n, k) in typeNames" :key="k" :label="n" :value="k" />
              </el-select>
            </el-form-item>
            <el-button type="primary" native-type="submit">
              <el-icon><Search /></el-icon>
              {{ t('common.action.search') }}
            </el-button>
          </el-form>
          <el-button type="primary" @click="dialog.open()">
            <el-icon><Plus /></el-icon>
            {{ t('alarm.rule.add') }}
          </el-button>
        </div>
        <el-table v-loading="table.loading" :data="table.rows" row-key="id">
          <el-table-column prop="name" :label="t('common.label.name')" min-width="140" />
          <el-table-column :label="t('common.label.type')" width="120">
            <template #default="{ row }">{{ typeNames[row.ruleType as RuleType] ?? row.ruleType }}</template>
          </el-table-column>
          <el-table-column :label="t('alarm.rule.colCondition')" min-width="240">
            <template #default="{ row }">{{ summary(row.params) }}</template>
          </el-table-column>
          <el-table-column :label="t('alarm.rule.colScope')" min-width="150">
            <template #default="{ row }">{{ scopeText(row as AlarmRuleView) }}</template>
          </el-table-column>
          <el-table-column :label="t('alarm.col.level')" width="80">
            <template #default="{ row }">
              {{ row.level ? ALARM_LEVELS[row.level as 1 | 2 | 3 | 4].label : t('alarm.rule.levelDefault') }}
            </template>
          </el-table-column>
          <el-table-column :label="t('alarm.rule.colSchedule')" width="90">
            <template #default="{ row }">
              {{
                row.schedule?.slots.length
                  ? t('alarm.rule.slotCount', { n: row.schedule.slots.length })
                  : t('alarm.rule.allDay')
              }}
            </template>
          </el-table-column>
          <el-table-column :label="t('common.label.enabled')" width="70">
            <template #default="{ row }">
              <el-switch :model-value="row.enabled" size="small" @change="toggle(row as AlarmRuleView)" />
            </template>
          </el-table-column>
          <el-table-column :label="t('common.label.actions')" width="120" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="edit(row as AlarmRuleView)">
                {{ t('common.action.edit') }}
              </el-button>
              <el-button link type="danger" @click="remove(row as AlarmRuleView)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <TablePager :table="table" />
      </el-tab-pane>

      <el-tab-pane :label="t('alarm.rule.tabLimits')" name="limits">
        <el-alert type="info" :closable="false" show-icon class="limits-hint">
          <template #title>
            {{ t('alarm.rule.limitHint') }}
          </template>
        </el-alert>
        <div class="vh-query">
          <VehicleSelect v-model="limitForm.vehicleId" />
          <el-input-number v-model="limitForm.speedLimit" :min="1" :max="300" />
          <span class="muted">km/h</span>
          <el-button type="primary" @click="saveLimit(limitForm.vehicleId, limitForm.speedLimit)">
            {{ t('alarm.rule.setLimit') }}
          </el-button>
        </div>
        <el-table v-loading="limits.loading" :data="limits.rows" row-key="vehicleId" style="margin-top: 10px">
          <el-table-column prop="plateNo" :label="t('alarm.rule.colPlate')" width="160" />
          <el-table-column :label="t('alarm.rule.colLimit')" width="120">
            <template #default="{ row }">{{ row.speedLimit }} km/h</template>
          </el-table-column>
          <el-table-column :label="t('common.label.actions')">
            <template #default="{ row }">
              <el-button link type="danger" @click="saveLimit(row.vehicleId, 0)">
                {{ t('alarm.rule.cancelLimit') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('alarm.rule.edit') : t('alarm.rule.add')"
      width="680px"
      top="6vh"
    >
      <el-form :ref="dialog.bindForm" :model="dialog.form" :rules="rules" label-width="110px">
        <el-form-item :label="t('common.label.name')" prop="name">
          <el-input v-model="dialog.form.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('alarm.rule.f.type')">
          <el-select :model-value="dialog.form.params.type" @change="changeType">
            <el-option v-for="(n, k) in typeNames" :key="k" :label="n" :value="k" />
          </el-select>
          <div v-if="typeInfo" class="muted hint">{{ typeInfo.params }}</div>
        </el-form-item>

        <template v-if="dialog.form.params.type === 'OVERSPEED'">
          <el-form-item :label="t('alarm.rule.f.speedLimit')">
            <el-input-number v-model="dialog.form.params.speedLimit" :min="1" :max="300" />
          </el-form-item>
          <el-form-item :label="t('alarm.rule.f.duration')">
            <el-input-number v-model="dialog.form.params.durationSeconds" :min="0" :max="3600" />
          </el-form-item>
          <el-form-item label=" ">
            <el-checkbox v-model="dialog.form.params.useVehicleLimit">
              {{ t('alarm.rule.f.useVehicleLimit') }}
            </el-checkbox>
          </el-form-item>
        </template>
        <template v-else-if="dialog.form.params.type === 'FATIGUE'">
          <el-form-item :label="t('alarm.rule.f.maxDriving')">
            <el-input-number v-model="dialog.form.params.maxDrivingMinutes" :min="1" :max="1440" />
          </el-form-item>
          <el-form-item :label="t('alarm.rule.f.minRest')">
            <el-input-number v-model="dialog.form.params.minRestMinutes" :min="1" :max="600" />
          </el-form-item>
          <el-form-item :label="t('alarm.rule.f.movingSpeed')">
            <el-input-number v-model="dialog.form.params.movingSpeed" :min="1" :max="60" />
            <span class="muted ml-6">{{ t('alarm.rule.f.movingSpeedHint') }}</span>
          </el-form-item>
        </template>
        <el-form-item
          v-else-if="dialog.form.params.type === 'OFFLINE_TIMEOUT'"
          :label="t('alarm.rule.f.offlineOver')"
        >
          <el-input-number v-model="dialog.form.params.timeoutMinutes" :min="1" :max="10080" />
        </el-form-item>
        <template v-else-if="dialog.form.params.type === 'PARKING_TIMEOUT'">
          <el-form-item :label="t('alarm.rule.f.parkOver')">
            <el-input-number v-model="dialog.form.params.maxMinutes" :min="1" :max="10080" />
          </el-form-item>
          <el-form-item label=" ">
            <el-checkbox v-model="dialog.form.params.accOnOnly">
              {{ t('alarm.rule.f.accOnOnly') }}
            </el-checkbox>
          </el-form-item>
        </template>
        <template v-else-if="dialog.form.params.type === 'FENCE_IN_OUT'">
          <el-form-item :label="t('alarm.rule.f.alarmWhen')">
            <el-checkbox v-model="dialog.form.params.alarmOnEnter">
              {{ t('alarm.rule.sum.enter') }}
            </el-checkbox>
            <el-checkbox v-model="dialog.form.params.alarmOnExit">{{ t('alarm.rule.sum.exit') }}</el-checkbox>
          </el-form-item>
        </template>
        <template v-else-if="dialog.form.params.type === 'FENCE_OVERSPEED'">
          <el-form-item :label="t('alarm.rule.f.speedLimit')">
            <el-input-number
              v-model="dialog.form.params.speedLimit"
              :min="1"
              :max="300"
              :value-on-clear="null"
            />
            <span class="muted ml-6">{{ t('alarm.rule.f.fenceLimitHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('alarm.rule.f.duration')">
            <el-input-number v-model="dialog.form.params.durationSeconds" :min="0" :max="3600" />
          </el-form-item>
        </template>
        <el-form-item
          v-else-if="dialog.form.params.type === 'FENCE_STAY'"
          :label="t('alarm.rule.f.stayOver')"
        >
          <el-input-number v-model="dialog.form.params.maxMinutes" :min="1" :max="10080" />
        </el-form-item>
        <el-form-item
          v-else-if="dialog.form.params.type === 'ROUTE_DEVIATION'"
          :label="t('alarm.rule.f.deviationDuration')"
        >
          <el-input-number v-model="dialog.form.params.durationSeconds" :min="0" :max="3600" />
        </el-form-item>
        <el-form-item
          v-if="needsFence && 'fenceIds' in dialog.form.params"
          :label="routeOnly ? t('alarm.rule.f.route') : t('alarm.rule.f.fence')"
        >
          <el-select
            v-model="dialog.form.params.fenceIds"
            multiple
            filterable
            :placeholder="routeOnly ? t('alarm.rule.allBoundRoutes') : t('alarm.rule.allBoundFencesPh')"
            style="width: 100%"
          >
            <el-option v-for="f in fenceOptions" :key="f.id" :label="f.name" :value="f.id" />
          </el-select>
        </el-form-item>

        <el-divider content-position="left">{{ t('alarm.rule.scope') }}</el-divider>
        <el-form-item :label="t('alarm.rule.f.orgs')">
          <el-tree-select
            v-model="dialog.form.orgIds"
            :data="org.tree"
            :props="{ label: 'name', children: 'children' }"
            node-key="id"
            multiple
            check-strictly
            show-checkbox
            default-expand-all
            :placeholder="t('alarm.rule.f.orgsPh')"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item :label="t('alarm.rule.f.vehicles')">
          <VehicleSelect v-model="dialog.form.vehicleIds" multiple style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('alarm.rule.f.schedule')">
          <ScheduleEditor v-model="dialog.form.schedule" />
        </el-form-item>
        <el-form-item :label="t('alarm.rule.f.level')">
          <el-select v-model="dialog.form.level">
            <el-option :label="t('alarm.rule.f.levelDefault')" :value="0" />
            <el-option v-for="(l, k) in ALARM_LEVELS" :key="k" :label="l.label" :value="Number(k)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('common.label.enabled')">
          <el-switch v-model="dialog.form.enabled" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="dialog.form.remark" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="save">
          {{ t('common.action.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.hint {
  width: 100%;
  font-size: 12px;
  line-height: 1.5;
}

.limits-hint {
  margin-bottom: 10px;
}
</style>
