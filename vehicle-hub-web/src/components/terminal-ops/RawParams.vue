<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import type { ParamValue, ParamValues } from '@/types/terminalOps'
import {
  displayValue,
  hexId,
  isRawBytes,
  numberToHex,
  paramLabel,
  parseId,
  VIDEO_PARAMS,
} from '@/utils/terminalParams'
import { useTerminalOps } from './context'

/** 高级：按参数 ID 读写任意参数（厂家自定义参数 0xF000 ~ 0xFFFF 等） */
const props = defineProps<{ loaded: ParamValues; edits: ParamValues }>()
const emit = defineEmits<{ read: [ids: number[]]; set: [id: number, value: ParamValue] }>()
const { t } = useI18n()
const ops = useTerminalOps()

type RawType = 'DWORD' | 'WORD' | 'BYTE' | 'STRING' | 'HEX'
const RAW_TYPES: RawType[] = ['DWORD', 'WORD', 'BYTE', 'STRING', 'HEX']

const queryIds = ref('')
const form = reactive({ id: '', type: 'DWORD' as RawType, value: '' })

interface Row {
  id: number
  value: ParamValue | undefined
  changed: boolean
}

const rows = computed<Row[]>(() => {
  const ids = new Set([...Object.keys(props.loaded), ...Object.keys(props.edits)].map(Number))
  return [...ids]
    .sort((a, b) => a - b)
    .map((id) => ({
      id,
      value: id in props.edits ? props.edits[id] : props.loaded[id],
      changed: id in props.edits,
    }))
})

function typeOf(value: ParamValue | undefined): string {
  if (typeof value === 'number') return t('terminalOps.raw.typeNumber')
  if (typeof value === 'string') return t('terminalOps.raw.typeString')
  if (isRawBytes(value)) return t('terminalOps.raw.typeBytes')
  return value == null ? '—' : t('terminalOps.raw.typeStructured')
}

function query() {
  const ids = queryIds.value
    .split(/[,;\s]+/)
    .filter(Boolean)
    .map(parseId)
  if (ids.some((id) => Number.isNaN(id))) {
    ElMessage.warning(t('terminalOps.raw.invalidId'))
    return
  }
  emit('read', ids)
}

function edit(row: Row) {
  if (VIDEO_PARAMS[row.id] && typeof row.value === 'object' && !isRawBytes(row.value)) {
    ElMessage.info(t('terminalOps.raw.editInVideo'))
    return
  }
  form.id = hexId(row.id)
  if (typeof row.value === 'string') Object.assign(form, { type: 'STRING', value: row.value })
  else if (isRawBytes(row.value)) Object.assign(form, { type: 'HEX', value: row.value.hex })
  else Object.assign(form, { type: 'DWORD', value: row.value == null ? '' : String(row.value) })
}

/** 数字类型按字节宽度编成定长字节下发，保证终端收到的长度和选的类型一致 */
function add() {
  const id = parseId(form.id)
  if (Number.isNaN(id) || id > 0xffffffff) {
    ElMessage.warning(t('terminalOps.raw.invalidId'))
    return
  }
  const v = form.value.trim()
  let value: ParamValue
  if (form.type === 'STRING') {
    value = form.value
  } else if (form.type === 'HEX') {
    const hex = v.replace(/\s+/g, '').toUpperCase()
    if (hex.length % 2 || /[^0-9A-F]/.test(hex) || hex.length > 510) {
      ElMessage.warning(t('terminalOps.raw.invalidHex'))
      return
    }
    value = { hex }
  } else {
    const bytes = form.type === 'BYTE' ? 1 : form.type === 'WORD' ? 2 : 4
    const n = /^0x[0-9a-f]+$/i.test(v) ? parseInt(v, 16) : Number(v)
    if (v === '' || !Number.isInteger(n) || n < 0 || n >= 2 ** (bytes * 8)) {
      ElMessage.warning(t('terminalOps.raw.invalidNumber', { type: form.type }))
      return
    }
    value = { hex: numberToHex(n, bytes) }
  }
  emit('set', id, value)
  ElMessage.success(t('terminalOps.raw.added', { id: hexId(id) }))
}
</script>

<template>
  <div class="raw-params">
    <el-alert type="info" :closable="false" show-icon :title="t('terminalOps.raw.tip')" />

    <div class="raw-params__query">
      <el-input
        v-model="queryIds"
        clearable
        :placeholder="t('terminalOps.raw.queryPlaceholder')"
        @keyup.enter="query"
      />
      <el-button :disabled="!ops.online.value" :loading="ops.sending.value" @click="query">
        <el-icon><Download /></el-icon>
        {{ t('terminalOps.raw.query') }}
      </el-button>
    </div>

    <el-table :data="rows" size="small" max-height="320" :empty-text="t('terminalOps.params.empty')">
      <el-table-column :label="t('terminalOps.raw.id')" width="90">
        <template #default="{ row }">
          <span class="mono">{{ hexId(row.id) }}</span>
        </template>
      </el-table-column>
      <el-table-column :label="t('terminalOps.raw.name')" min-width="150" show-overflow-tooltip>
        <template #default="{ row }">{{ paramLabel(row.id, ops.version.value) }}</template>
      </el-table-column>
      <el-table-column :label="t('terminalOps.raw.value')" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <el-tag v-if="row.changed" size="small" type="warning" class="raw-params__tag">
            {{ t('terminalOps.params.pending') }}
          </el-tag>
          <span :class="{ mono: typeof row.value !== 'string' }">
            {{ displayValue(row.id, row.value, ops.version.value) }}
          </span>
        </template>
      </el-table-column>
      <el-table-column :label="t('terminalOps.raw.type')" width="90">
        <template #default="{ row }">{{ typeOf(row.value) }}</template>
      </el-table-column>
      <el-table-column width="70" align="center">
        <template #default="{ row }">
          <el-button link type="primary" @click="edit(row as Row)">{{ t('common.action.edit') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="raw-params__editor">
      <h4>{{ t('terminalOps.raw.editTitle') }}</h4>
      <div class="raw-params__row">
        <el-input
          v-model="form.id"
          :placeholder="t('terminalOps.raw.idPlaceholder')"
          class="raw-params__id mono"
        />
        <el-select v-model="form.type" class="raw-params__type">
          <el-option
            v-for="ty in RAW_TYPES"
            :key="ty"
            :label="t(`terminalOps.raw.types.${ty}`)"
            :value="ty"
          />
        </el-select>
        <el-input
          v-model="form.value"
          :placeholder="t(`terminalOps.raw.valuePlaceholder.${form.type}`)"
          :class="{ mono: form.type !== 'STRING' }"
          @keyup.enter="add"
        />
        <el-button type="primary" plain @click="add">{{ t('terminalOps.raw.add') }}</el-button>
      </div>
      <p class="muted raw-params__hint">{{ t('terminalOps.raw.addHint') }}</p>
    </div>
  </div>
</template>

<style scoped lang="scss">
.raw-params {
  display: flex;
  flex-direction: column;
  gap: 12px;

  &__query,
  &__row {
    display: flex;
    gap: 8px;
  }

  &__tag {
    margin-right: 6px;
  }

  &__editor h4 {
    margin: 4px 0 8px;
    font-size: 14px;
  }

  &__id {
    width: 130px;
    flex: none;
  }

  &__type {
    width: 150px;
    flex: none;
  }

  &__hint {
    margin: 6px 0 0;
    font-size: 12px;
  }
}
</style>
