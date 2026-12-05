<script setup lang="ts">
import { computed, onActivated, onMounted, ref, shallowRef } from 'vue'
import { useRoute } from 'vue-router'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { pushApi } from '@/api/integration'
import { ApiError } from '@/api/http'
import { useList } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { usePermission } from '@/composables/usePermission'
import { useOrgStore } from '@/stores/org'
import type { Id } from '@/types/common'
import type {
  CoordinateSystem,
  CoordinateUnit,
  EventTypeInfo,
  FieldMapping,
  FilterCondition,
  FilterOperator,
  Naming,
  PreviewResult,
  PushFormat,
  PushTargetView,
  PushTemplate,
  SubscriptionForm,
  SubscriptionView,
  TimeFormat,
} from '@/types/integration'
import { allScope, scopeText } from '@/utils/integration'
import JsonBlock from '@/components/common/JsonBlock.vue'
import VehicleScopeEditor from '@/components/integration/VehicleScopeEditor.vue'

/** 推送订阅：事件类型 × 车辆范围 × 过滤条件 → 推送目标，可选字段模板；编辑时用样例数据实时预览推出去的报文 */
const OPERATOR_DEFS: { value: FilterOperator; noValue?: boolean; list?: boolean }[] = [
  { value: 'EQ' },
  { value: 'NE' },
  { value: 'GT' },
  { value: 'GE' },
  { value: 'LT' },
  { value: 'LE' },
  { value: 'IN', list: true },
  { value: 'NOT_IN', list: true },
  { value: 'CONTAINS' },
  { value: 'EXISTS', noValue: true },
  { value: 'NOT_EXISTS', noValue: true },
]
const COORDINATE_VALUES: CoordinateSystem[] = ['WGS84', 'GCJ02', 'BD09']
const COORDINATE_UNIT_VALUES: CoordinateUnit[] = ['DEGREE', 'MICRO_DEGREE']
const TIME_FORMAT_VALUES: TimeFormat[] = [
  'ISO_UTC',
  'ISO_OFFSET',
  'DATETIME',
  'EPOCH_MILLIS',
  'EPOCH_SECONDS',
]
const NAMING_VALUES: Naming[] = ['CAMEL', 'SNAKE', 'PASCAL']
const TIME_ZONES = ['Asia/Shanghai', 'Asia/Ho_Chi_Minh', 'Asia/Hong_Kong', 'Asia/Singapore', 'UTC']

const standardFormat = (): PushFormat => ({
  coordinate: 'WGS84',
  coordinateUnit: 'DEGREE',
  coordinateScale: null,
  numberScale: null,
  timeFormat: 'ISO_UTC',
  timeZone: null,
  naming: 'CAMEL',
})
const isStandardFormat = (f?: PushFormat | null) =>
  !f ||
  ((f.coordinate ?? 'WGS84') === 'WGS84' &&
    (f.coordinateUnit ?? 'DEGREE') === 'DEGREE' &&
    f.coordinateScale == null &&
    f.numberScale == null &&
    (f.timeFormat ?? 'ISO_UTC') === 'ISO_UTC' &&
    (f.naming ?? 'CAMEL') === 'CAMEL')

/** 列表里的模板摘要：坐标系 + 是否改了字段 */
function templateText(tpl: PushTemplate | null): string {
  if (!tpl) return t('integration.sub.tplStandard')
  const parts: string[] = []
  if (tpl.format?.coordinate === 'GCJ02') parts.push(t('integration.sub.tplGcj'))
  if (tpl.format?.coordinate === 'BD09') parts.push(t('integration.sub.tplBd'))
  if (tpl.fields.length) parts.push(t('integration.sub.tplFields'))
  else if (!isStandardFormat(tpl.format) && !parts.length) parts.push(t('integration.sub.tplFormat'))
  return parts.join(t('integration.sub.tplSep')) || t('integration.sub.tplStandard')
}

const DEVICE_FIELDS = [
  'device.terminalId',
  'device.vehicleId',
  'device.plateNo',
  'device.plateColor',
  'device.vin',
  'device.orgId',
]

const { t } = useI18n()
const operators = computed(() =>
  OPERATOR_DEFS.map((o) => ({ ...o, label: t(`integration.sub.op.${o.value}`) })),
)
const coordinates = computed(() =>
  COORDINATE_VALUES.map((value) => ({ value, label: t(`integration.sub.coord.${value}`) })),
)
const coordinateUnits = computed(() =>
  COORDINATE_UNIT_VALUES.map((value) => ({ value, label: t(`integration.sub.unit.${value}`) })),
)
const timeFormats = computed(() =>
  TIME_FORMAT_VALUES.map((value) => ({ value, label: t(`integration.sub.timeFmt.${value}`) })),
)
const namings = computed(() =>
  NAMING_VALUES.map((value) => ({ value, label: t(`integration.sub.naming.${value}`) })),
)
const route = useRoute()
const org = useOrgStore()
const { can } = usePermission()
const targets = shallowRef<PushTargetView[]>([])
const eventTypes = shallowRef<EventTypeInfo[]>([])
const targetFilter = ref<Id>()
const list = useList(() => pushApi.subscriptions(targetFilter.value))
const dialog = useFormDialog<SubscriptionForm>({
  name: '',
  targetId: '',
  eventTypes: ['location'],
  scope: allScope(),
  filters: [],
  template: null,
  enabled: true,
  remark: '',
})
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('integration.sub.rules.name') }],
  targetId: [{ required: true, message: t('integration.sub.rules.target') }],
  eventTypes: [{ type: 'array', required: true, min: 1, message: t('integration.sub.rules.events') }],
}))

/** 过滤条件在表单里的形态：值统一用文本编辑，提交时按比较方式转换 */
interface FilterRow {
  field: string
  op: FilterOperator
  text: string
}
const filterRows = ref<FilterRow[]>([])
/** 推送报文：false 原样推标准报文（默认），true 自定义字段、坐标系等 */
const customize = ref(false)
const useTemplate = ref(false)
/** 字段映射在表单里的形态：mode 区分取标准报文字段还是固定值 */
interface MappingRow {
  mode: 'field' | 'const'
  source: string
  value: string
  target: string
  scale: number | undefined
}
const mappingRows = ref<MappingRow[]>([])
const format = ref<PushFormat>(standardFormat())
const previewType = ref('location')
const preview = shallowRef<PreviewResult>()
const previewError = ref('')
const previewing = ref(false)

const eventLabel = (code: string) => eventTypes.value.find((e) => e.code === code)?.label ?? code
const targetName = (id: Id) => targets.value.find((x) => x.id === id)?.name ?? id

/** 样例数据里的全部字段路径，过滤条件和字段模板的下拉建议 */
const fieldOptions = computed(() => {
  const paths = new Set<string>(['id', 'type', 'occurredAt', ...DEVICE_FIELDS])
  const walk = (obj: unknown, prefix: string) => {
    if (obj && typeof obj === 'object' && !Array.isArray(obj)) {
      for (const [k, v] of Object.entries(obj)) {
        const p = `${prefix}.${k}`
        paths.add(p)
        walk(v, p)
      }
    }
  }
  for (const code of dialog.form.eventTypes)
    walk(eventTypes.value.find((e) => e.code === code)?.sampleData, 'data')
  return [...paths]
})

function toCondition(r: FilterRow): FilterCondition {
  const op = OPERATOR_DEFS.find((o) => o.value === r.op)
  if (op?.noValue) return { field: r.field, op: r.op }
  if (op?.list)
    return {
      field: r.field,
      op: r.op,
      value: r.text
        .split(/[,，]/) // i18n-ignore
        .map((s) => s.trim())
        .filter(Boolean),
    }
  const n = Number(r.text)
  return { field: r.field, op: r.op, value: r.text.trim() !== '' && Number.isFinite(n) ? n : r.text }
}

function fromCondition(c: FilterCondition): FilterRow {
  return {
    field: c.field,
    op: c.op,
    text: Array.isArray(c.value) ? c.value.join(',') : c.value == null ? '' : String(c.value),
  }
}

function toMapping(r: MappingRow): FieldMapping {
  const scale = r.scale ?? null
  return r.mode === 'const'
    ? { source: null, target: r.target.trim(), value: r.value, scale }
    : { source: r.source.trim(), target: r.target.trim() || null, scale }
}

function fromMapping(m: FieldMapping): MappingRow {
  const constant = !m.source && m.value != null
  return {
    mode: constant ? 'const' : 'field',
    source: m.source ?? '',
    value: constant ? String(m.value) : '',
    target: m.target ?? '',
    scale: m.scale ?? undefined,
  }
}

function collect(): Pick<SubscriptionForm, 'filters' | 'template'> {
  if (!customize.value) {
    return { filters: filterRows.value.filter((r) => r.field.trim()).map(toCondition), template: null }
  }
  const fields = useTemplate.value
    ? mappingRows.value.filter((r) => (r.mode === 'field' ? r.source.trim() : r.target.trim())).map(toMapping)
    : []
  const f = format.value
  const customFormat = !isStandardFormat(f)
  return {
    filters: filterRows.value.filter((r) => r.field.trim()).map(toCondition),
    template:
      fields.length || customFormat
        ? { fields, format: customFormat ? { ...f, timeZone: f.timeZone || null } : null }
        : null,
  }
}

function create() {
  dialog.open(null, { targetId: targetFilter.value ?? '' })
  filterRows.value = []
  customize.value = false
  useTemplate.value = false
  mappingRows.value = []
  format.value = standardFormat()
  preview.value = undefined
  previewType.value = 'location'
}

function edit(row: SubscriptionView) {
  dialog.open(row.id, {
    name: row.name,
    targetId: row.targetId,
    eventTypes: row.eventTypes,
    scope: row.scope,
    filters: row.filters,
    template: row.template,
    enabled: row.enabled,
    remark: row.remark ?? '',
  })
  filterRows.value = row.filters.map(fromCondition)
  mappingRows.value = (row.template?.fields ?? []).map(fromMapping)
  useTemplate.value = mappingRows.value.length > 0
  format.value = { ...standardFormat(), ...(row.template?.format ?? {}) }
  customize.value = useTemplate.value || !isStandardFormat(row.template?.format)
  previewType.value = row.eventTypes[0] ?? 'location'
  preview.value = undefined
}

function toggleTemplate(on: boolean) {
  useTemplate.value = on
  if (on && !mappingRows.value.length) {
    mappingRows.value = [
      { mode: 'field', source: 'device.plateNo', value: '', target: 'plate', scale: undefined },
      { mode: 'field', source: 'data.lng', value: '', target: 'lng', scale: undefined },
      { mode: 'field', source: 'data.lat', value: '', target: 'lat', scale: undefined },
    ]
  }
}

function addMapping(mode: MappingRow['mode']) {
  mappingRows.value.push({ mode, source: '', value: '', target: '', scale: undefined })
}

async function runPreview() {
  previewing.value = true
  previewError.value = ''
  try {
    const { filters, template } = collect()
    preview.value = await pushApi.preview(previewType.value, filters, template)
  } catch (e) {
    preview.value = undefined
    previewError.value = e instanceof ApiError ? e.message : String(e)
  } finally {
    previewing.value = false
  }
}

async function save() {
  const ok = await dialog.submit((f, id) => {
    const form = { ...f, ...collect() }
    return id ? pushApi.updateSubscription(id, form) : pushApi.createSubscription(form)
  })
  if (ok) void list.load()
}

async function toggle(row: SubscriptionView) {
  await pushApi.setSubscriptionEnabled(row.id, !row.enabled)
  ElMessage.success(row.enabled ? t('integration.sub.disabledMsg') : t('integration.sub.enabledMsg'))
  void list.load()
}

async function remove(row: SubscriptionView) {
  if (
    await confirmAction(
      t('integration.sub.confirmRemove', { name: row.name }),
      () => pushApi.removeSubscription(row.id),
      {
        danger: true,
      },
    )
  )
    void list.load()
}

function applyQuery() {
  const id = route.query.targetId
  if (typeof id === 'string' && id !== targetFilter.value) {
    targetFilter.value = id
    void list.load()
  }
}

onMounted(async () => {
  void org.load()
  ;[targets.value, eventTypes.value] = await Promise.all([
    pushApi.targets().catch(() => []),
    pushApi.eventTypes().catch(() => []),
  ])
  applyQuery()
})
onActivated(applyQuery)
</script>

<template>
  <div class="vh-page">
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <div class="vh-toolbar__left">
          <el-select
            v-model="targetFilter"
            :placeholder="t('integration.sub.allTargets')"
            clearable
            style="width: 200px"
            @change="list.load()"
          >
            <el-option v-for="tg in targets" :key="tg.id" :label="tg.name" :value="tg.id" />
          </el-select>
          <el-button v-if="can('push:manage')" type="primary" :disabled="!targets.length" @click="create">
            <el-icon><Plus /></el-icon>
            {{ t('integration.sub.add') }}
          </el-button>
          <span v-if="!targets.length" class="muted">{{ t('integration.sub.addTargetFirst') }}</span>
        </div>
      </div>
      <el-table v-loading="list.loading" :data="list.rows" row-key="id">
        <el-table-column prop="name" :label="t('common.label.name')" min-width="140" />
        <el-table-column :label="t('integration.sub.target')" width="140">
          <template #default="{ row }">{{ row.targetName || targetName(row.targetId) }}</template>
        </el-table-column>
        <el-table-column :label="t('integration.sub.event')" min-width="200">
          <template #default="{ row }">
            <el-tag v-for="e in row.eventTypes" :key="e" size="small" class="tag">{{ eventLabel(e) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.sub.scope')" min-width="140">
          <template #default="{ row }">{{ scopeText(row.scope, org.nameOf) }}</template>
        </el-table-column>
        <el-table-column :label="t('integration.sub.filter')" width="80">
          <template #default="{ row }">{{ row.filters.length || '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('integration.sub.payload')" width="170">
          <template #default="{ row }">{{ templateText(row.template) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.enabled')" width="80">
          <template #default="{ row }">
            <el-switch
              :model-value="row.enabled"
              size="small"
              :disabled="!can('push:manage')"
              @change="toggle(row as SubscriptionView)"
            />
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="130" fixed="right">
          <template #default="{ row }">
            <template v-if="can('push:manage')">
              <el-button link type="primary" @click="edit(row as SubscriptionView)">
                {{ t('common.action.edit') }}
              </el-button>
              <el-button link type="danger" @click="remove(row as SubscriptionView)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('integration.sub.edit') : t('integration.sub.add')"
      width="1080px"
      top="4vh"
    >
      <div class="sub">
        <el-form
          :ref="dialog.bindForm"
          :model="dialog.form"
          :rules="rules"
          label-width="120px"
          class="sub__form"
        >
          <el-form-item :label="t('common.label.name')" prop="name">
            <el-input v-model="dialog.form.name" maxlength="64" />
          </el-form-item>
          <el-form-item :label="t('integration.sub.pushTarget')" prop="targetId">
            <el-select v-model="dialog.form.targetId" style="width: 100%">
              <el-option v-for="tg in targets" :key="tg.id" :label="tg.name" :value="tg.id" />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('integration.sub.eventTypes')" prop="eventTypes">
            <el-checkbox-group v-model="dialog.form.eventTypes" class="sub__events">
              <el-checkbox v-for="e in eventTypes" :key="e.code" :value="e.code">{{ e.label }}</el-checkbox>
            </el-checkbox-group>
          </el-form-item>
          <el-form-item :label="t('integration.sub.scope')">
            <VehicleScopeEditor v-model="dialog.form.scope" />
          </el-form-item>
          <el-form-item :label="t('integration.sub.filters')">
            <div class="sub__rows">
              <div v-for="(r, i) in filterRows" :key="i" class="sub__row">
                <el-select
                  v-model="r.field"
                  filterable
                  allow-create
                  :placeholder="t('integration.sub.field')"
                  style="width: 190px"
                >
                  <el-option v-for="p in fieldOptions" :key="p" :label="p" :value="p" />
                </el-select>
                <el-select v-model="r.op" style="width: 130px">
                  <el-option v-for="o in operators" :key="o.value" :label="o.label" :value="o.value" />
                </el-select>
                <el-input
                  v-if="!operators.find((o) => o.value === r.op)?.noValue"
                  v-model="r.text"
                  :placeholder="
                    operators.find((o) => o.value === r.op)?.list
                      ? t('integration.sub.listHint')
                      : t('integration.sub.value')
                  "
                />
                <el-button link type="danger" @click="filterRows.splice(i, 1)">
                  <el-icon><Delete /></el-icon>
                </el-button>
              </div>
              <el-button
                text
                type="primary"
                size="small"
                @click="filterRows.push({ field: 'data.speed', op: 'GT', text: '80' })"
              >
                <el-icon><Plus /></el-icon>
                {{ t('integration.sub.addCondition') }}
              </el-button>
            </div>
          </el-form-item>
          <el-form-item :label="t('integration.sub.pushPayload')">
            <div class="sub__rows">
              <el-radio-group v-model="customize">
                <el-radio :value="false">{{ t('integration.sub.standardPayload') }}</el-radio>
                <el-radio :value="true">{{ t('integration.sub.custom') }}</el-radio>
              </el-radio-group>
              <span class="muted hint">
                {{ customize ? t('integration.sub.customHint') : t('integration.sub.standardHint') }}
              </span>
            </div>
          </el-form-item>
          <el-form-item v-if="customize" :label="t('integration.sub.payloadFormat')">
            <div class="sub__format">
              <label>{{ t('integration.sub.coordSystem') }}</label>
              <el-select v-model="format.coordinate">
                <el-option v-for="o in coordinates" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <label>{{ t('integration.sub.coordUnit') }}</label>
              <el-select v-model="format.coordinateUnit">
                <el-option v-for="o in coordinateUnits" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <label>{{ t('integration.sub.coordScale') }}</label>
              <el-input-number
                v-model="format.coordinateScale"
                :min="0"
                :max="8"
                :value-on-clear="null"
                :disabled="format.coordinateUnit === 'MICRO_DEGREE'"
                :placeholder="t('integration.sub.noProcess')"
                controls-position="right"
              />
              <label>{{ t('integration.sub.numScale') }}</label>
              <el-input-number
                v-model="format.numberScale"
                :min="0"
                :max="6"
                :value-on-clear="null"
                :placeholder="t('integration.sub.noProcess')"
                controls-position="right"
              />
              <label>{{ t('integration.sub.timeFormat') }}</label>
              <el-select v-model="format.timeFormat">
                <el-option v-for="o in timeFormats" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <label>{{ t('integration.sub.timeZone') }}</label>
              <el-select
                v-model="format.timeZone"
                filterable
                allow-create
                clearable
                :placeholder="t('integration.sub.tzPlaceholder')"
                :disabled="format.timeFormat === 'ISO_UTC' || format.timeFormat?.startsWith('EPOCH')"
              >
                <el-option v-for="z in TIME_ZONES" :key="z" :label="z" :value="z" />
              </el-select>
              <label>{{ t('integration.sub.naming1') }}</label>
              <el-select v-model="format.naming">
                <el-option v-for="o in namings" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <span class="muted hint">{{ t('integration.sub.formatHint') }}</span>
            </div>
          </el-form-item>
          <el-form-item v-if="customize" :label="t('integration.sub.mapping')">
            <div class="sub__rows">
              <el-switch
                :model-value="useTemplate"
                :active-text="t('integration.sub.onlySelected')"
                :inactive-text="t('integration.sub.keepAll')"
                @change="(v: string | number | boolean) => toggleTemplate(!!v)"
              />
              <template v-if="useTemplate">
                <div v-for="(m, i) in mappingRows" :key="i" class="sub__row">
                  <el-select v-model="m.mode" style="width: 84px; flex: none">
                    <el-option :label="t('integration.sub.modeField')" value="field" />
                    <el-option :label="t('integration.sub.modeConst')" value="const" />
                  </el-select>
                  <el-select
                    v-if="m.mode === 'field'"
                    v-model="m.source"
                    filterable
                    allow-create
                    :placeholder="t('integration.sub.sourcePlaceholder')"
                    style="width: 200px; flex: none"
                  >
                    <el-option v-for="p in fieldOptions" :key="p" :label="p" :value="p" />
                  </el-select>
                  <el-input
                    v-else
                    v-model="m.value"
                    :placeholder="t('integration.sub.constPlaceholder')"
                    style="width: 200px; flex: none"
                  />
                  <el-icon><Right /></el-icon>
                  <el-input
                    v-model="m.target"
                    :placeholder="
                      m.mode === 'field'
                        ? t('integration.sub.targetPlaceholderField')
                        : t('integration.sub.targetPlaceholder')
                    "
                  />
                  <el-input-number
                    v-if="m.mode === 'field'"
                    v-model="m.scale"
                    :min="0"
                    :max="8"
                    :placeholder="t('integration.sub.decimals')"
                    controls-position="right"
                    style="width: 108px; flex: none"
                  />
                  <el-button link type="danger" @click="mappingRows.splice(i, 1)">
                    <el-icon><Delete /></el-icon>
                  </el-button>
                </div>
                <div>
                  <el-button text type="primary" size="small" @click="addMapping('field')">
                    <el-icon><Plus /></el-icon>
                    {{ t('integration.sub.addField') }}
                  </el-button>
                  <el-button text type="primary" size="small" @click="addMapping('const')">
                    <el-icon><Plus /></el-icon>
                    {{ t('integration.sub.addConst') }}
                  </el-button>
                </div>
                <div class="muted hint">{{ t('integration.sub.mappingHint') }}</div>
              </template>
            </div>
          </el-form-item>
          <el-form-item :label="t('common.label.enabled')">
            <el-switch v-model="dialog.form.enabled" />
          </el-form-item>
          <el-form-item :label="t('common.label.remark')">
            <el-input v-model="dialog.form.remark" maxlength="255" />
          </el-form-item>
        </el-form>
        <div class="sub__preview">
          <div class="sub__preview-bar">
            <b>{{ t('integration.sub.preview') }}</b>
            <el-select v-model="previewType" size="small" style="width: 150px">
              <el-option
                v-for="code in dialog.form.eventTypes"
                :key="code"
                :label="eventLabel(code)"
                :value="code"
              />
            </el-select>
            <el-button size="small" type="primary" plain :loading="previewing" @click="runPreview">
              {{ t('integration.sub.previewRun') }}
            </el-button>
          </div>
          <el-alert v-if="previewError" :title="previewError" type="error" :closable="false" />
          <template v-else-if="preview">
            <el-alert
              :type="preview.matched ? 'success' : 'warning'"
              :closable="false"
              :title="preview.matched ? t('integration.sub.matched') : t('integration.sub.notMatched')"
            />
            <div class="sub__label">{{ t('integration.sub.rendered') }}</div>
            <JsonBlock :value="preview.rendered" max-height="260px" />
            <div class="sub__label">{{ t('integration.sub.standard') }}</div>
            <JsonBlock :value="preview.standard" max-height="220px" />
          </template>
          <el-empty v-else :description="t('integration.sub.previewEmpty')" :image-size="60" />
        </div>
      </div>
      <template #footer>
        <el-button @click="dialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="save">
          {{ t('integration.sub.saveNow') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.tag {
  margin: 2px 4px 2px 0;
}

.sub {
  display: grid;
  grid-template-columns: 1fr 400px;
  gap: 16px;

  &__events {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
  }

  &__rows {
    display: flex;
    flex-direction: column;
    gap: 6px;
    width: 100%;
  }

  &__row {
    display: flex;
    gap: 6px;
    align-items: center;
  }

  &__format {
    display: grid;
    grid-template-columns: 84px 1fr 96px 1fr;
    gap: 8px 10px;
    align-items: center;
    width: 100%;

    > label {
      font-size: 13px;
      color: var(--el-text-color-regular);
      text-align: right;
    }

    .el-input-number {
      width: 100%;
    }

    .hint {
      grid-column: 1 / -1;
      line-height: 1.5;
    }
  }

  &__preview {
    padding: 12px;
    background: var(--el-fill-color-lighter);
    border-radius: 6px;
  }

  &__preview-bar {
    display: flex;
    gap: 8px;
    align-items: center;
    margin-bottom: 10px;
  }

  &__label {
    margin: 10px 0 4px;
    font-size: 12.5px;
    color: var(--el-text-color-secondary);
  }
}

.hint {
  font-size: 12px;
}
</style>
