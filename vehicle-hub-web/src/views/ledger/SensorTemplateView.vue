<script setup lang="ts">
import { reactive, ref } from 'vue'
import { t } from '@/locales'
import { ElMessage } from 'element-plus'
import { sensorTemplateApi } from '@/api/ledger'
import { ApiError } from '@/api/http'
import { useList } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import type {
  SensorField,
  SensorSource,
  SensorTemplateForm,
  SensorTemplateView,
  SensorType,
} from '@/types/ledger'
import JsonBlock from '@/components/common/JsonBlock.vue'

const TYPES: SensorType[] = ['U8', 'I8', 'U16', 'I16', 'U32', 'I32', 'FLOAT', 'BIT', 'BCD', 'ASCII', 'HEX']
/** 定长类型不用填长度 */
const VARIABLE: SensorType[] = ['BCD', 'ASCII', 'HEX']
const SOURCES: { value: SensorSource; label: string }[] = [
  {
    value: 'EXTRA',
    get label() {
      return t('ledger.sensor.sourceExtra')
    },
  },
  {
    value: 'PASS_THROUGH',
    get label() {
      return t('ledger.sensor.sourcePassThrough')
    },
  },
]

const list = useList(() => sensorTemplateApi.list())
const dialog = useFormDialog<SensorTemplateForm>({ name: '', fields: [], remark: '' })
const preview = reactive({
  source: 'EXTRA' as SensorSource,
  selector: 0xe1,
  hex: '',
  result: null as unknown,
  error: '',
})
const previewing = ref(false)

function newField(): SensorField {
  return {
    key: '',
    name: '',
    source: 'EXTRA',
    selector: 0xe1,
    offset: 0,
    length: 0,
    type: 'U16',
    scale: null,
    addend: null,
    unit: '',
    bit: null,
  }
}

function edit(row: SensorTemplateView) {
  dialog.open(row.id, { name: row.name, fields: row.fields, remark: row.remark ?? '' })
}

function create() {
  dialog.open(null, { name: '', fields: [newField()], remark: '' })
}

function validate(): string | null {
  if (!dialog.form.name.trim()) return t('ledger.sensor.nameRequired')
  if (!dialog.form.fields.length) return t('ledger.sensor.fieldsRequired')
  for (const [i, f] of dialog.form.fields.entries()) {
    if (!/^[A-Za-z][A-Za-z0-9_]*$/.test(f.key)) return t('ledger.sensor.keyInvalid', { n: i + 1 })
    if (!f.name.trim()) return t('ledger.sensor.fieldNameRequired', { n: i + 1 })
    if (VARIABLE.includes(f.type) && !f.length) return t('ledger.sensor.lengthRequired', { n: i + 1 })
  }
  return null
}

async function save() {
  const error = validate()
  if (error) {
    ElMessage.warning(error)
    return
  }
  if (await dialog.submit((f, id) => (id ? sensorTemplateApi.update(id, f) : sensorTemplateApi.create(f))))
    void list.load()
}

async function runPreview() {
  previewing.value = true
  preview.error = ''
  try {
    preview.result = await sensorTemplateApi.preview(
      dialog.form.fields,
      preview.source,
      preview.selector,
      preview.hex,
    )
  } catch (e) {
    preview.result = null
    preview.error = e instanceof ApiError ? e.message : String(e)
  } finally {
    previewing.value = false
  }
}

async function remove(row: SensorTemplateView) {
  if (
    await confirmAction(
      t('ledger.sensor.confirmRemove', { name: row.name }),
      () => sensorTemplateApi.remove(row.id),
      { danger: true },
    )
  )
    void list.load()
}
</script>

<template>
  <div class="vh-page">
    <el-alert type="info" :closable="false" show-icon>
      <template #title>
        {{ t('ledger.sensor.alert') }}
      </template>
    </el-alert>
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <div class="vh-toolbar__left">
          <el-button v-permission="'device:manage'" type="primary" @click="create">
            <el-icon><Plus /></el-icon>
            {{ t('ledger.sensor.add') }}
          </el-button>
        </div>
      </div>
      <el-table v-loading="list.loading" :data="list.rows" row-key="id">
        <el-table-column prop="name" :label="t('common.label.name')" min-width="140" />
        <el-table-column :label="t('ledger.sensor.fields')">
          <template #default="{ row }">
            <el-tag v-for="f in row.fields" :key="f.key" size="small" class="field-tag">
              {{ f.name }} ({{ f.key }})
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          prop="remark"
          :label="t('common.label.remark')"
          min-width="140"
          show-overflow-tooltip
        />
        <el-table-column :label="t('common.label.actions')" width="120" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="edit(row as SensorTemplateView)">
              {{ t('common.action.edit') }}
            </el-button>
            <el-button
              v-permission="'device:manage'"
              link
              type="danger"
              @click="remove(row as SensorTemplateView)"
            >
              {{ t('common.action.delete') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('ledger.sensor.editTitle') : t('ledger.sensor.addTitle')"
      width="1100px"
      top="5vh"
    >
      <el-form label-width="90px">
        <el-form-item :label="t('common.label.name')">
          <el-input v-model="dialog.form.name" maxlength="64" style="width: 320px" />
        </el-form-item>
      </el-form>
      <el-table :data="dialog.form.fields" size="small" border class="fields">
        <el-table-column :label="t('ledger.sensor.key')" width="120">
          <template #default="{ row }">
            <el-input v-model="row.key" size="small" placeholder="fuel" />
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.name')" width="110">
          <template #default="{ row }">
            <el-input v-model="row.name" size="small" :placeholder="t('ledger.sensor.nameExample')" />
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.sensor.source')" width="150">
          <template #default="{ row }">
            <el-select v-model="row.source" size="small">
              <el-option v-for="s in SOURCES" :key="s.value" :label="s.label" :value="s.value" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.sensor.selector')" width="110">
          <template #default="{ row }">
            <el-input-number
              v-model="row.selector"
              size="small"
              :min="0"
              :max="255"
              controls-position="right"
            />
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.sensor.offset')" width="90">
          <template #default="{ row }">
            <el-input-number
              v-model="row.offset"
              size="small"
              :min="0"
              :max="4096"
              controls-position="right"
            />
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.type')" width="100">
          <template #default="{ row }">
            <el-select v-model="row.type" size="small">
              <el-option v-for="ty in TYPES" :key="ty" :label="ty" :value="ty" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.sensor.lengthBit')" width="90">
          <template #default="{ row }">
            <el-input-number
              v-if="row.type === 'BIT'"
              v-model="row.bit"
              size="small"
              :min="0"
              :max="7"
              controls-position="right"
            />
            <el-input-number
              v-else
              v-model="row.length"
              size="small"
              :min="0"
              :max="256"
              :disabled="!VARIABLE.includes(row.type)"
              controls-position="right"
            />
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.sensor.scale')" width="90">
          <template #default="{ row }">
            <el-input-number v-model="row.scale" size="small" :step="0.1" controls-position="right" />
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.sensor.addend')" width="90">
          <template #default="{ row }">
            <el-input-number v-model="row.addend" size="small" controls-position="right" />
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.sensor.unit')" width="70">
          <template #default="{ row }"><el-input v-model="row.unit" size="small" /></template>
        </el-table-column>
        <el-table-column width="50">
          <template #default="{ $index }">
            <el-button link type="danger" @click="dialog.form.fields.splice($index, 1)">
              <el-icon><Delete /></el-icon>
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-button text type="primary" @click="dialog.form.fields.push(newField())">
        <el-icon><Plus /></el-icon>
        {{ t('ledger.sensor.addField') }}
      </el-button>

      <div class="preview">
        <div class="preview__title">{{ t('ledger.sensor.preview') }}</div>
        <div class="vh-query">
          <el-select v-model="preview.source" style="width: 160px">
            <el-option v-for="s in SOURCES" :key="s.value" :label="s.label" :value="s.value" />
          </el-select>
          <el-input-number v-model="preview.selector" :min="0" :max="255" controls-position="right" />
          <el-input
            v-model="preview.hex"
            :placeholder="t('ledger.sensor.sample')"
            class="mono"
            style="width: 420px"
          />
          <el-button :loading="previewing" @click="runPreview">{{ t('ledger.sensor.parse') }}</el-button>
        </div>
        <el-alert v-if="preview.error" :title="preview.error" type="error" :closable="false" />
        <JsonBlock v-else-if="preview.result" :value="preview.result" max-height="160px" />
      </div>

      <el-form label-width="90px">
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="dialog.form.remark" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button v-permission="'device:manage'" type="primary" :loading="dialog.saving" @click="save">
          {{ t('common.action.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.field-tag {
  margin: 2px 4px 2px 0;
}

.fields :deep(.el-input-number) {
  width: 100%;
}

.preview {
  padding: 12px;
  margin: 12px 0;
  background: var(--el-fill-color-lighter);
  border-radius: 4px;
}

.preview__title {
  margin-bottom: 8px;
  font-weight: 600;
}
</style>
