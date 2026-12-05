<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ParamValue } from '@/types/terminalOps'
import {
  bitsToMask,
  dwordToTimeRange,
  maskToBits,
  timeRangeToDword,
  type ParamDef,
  type ParamUnit,
} from '@/utils/terminalParams'
import ServerAddressInput from './ServerAddressInput.vue'

/** 一个终端参数的输入控件：按定义换算单位、拆位、拆地址，对外始终是协议里的原始值 */
const props = defineProps<{ def: ParamDef; disabled?: boolean }>()
const model = defineModel<ParamValue | undefined>()
const { t } = useI18n()

const placeholder = computed(() => t('terminalOps.params.notRead'))
const num = computed(() => (typeof model.value === 'number' ? model.value : undefined))

const round = (v: number, precision = 0) => Number(v.toFixed(precision))

/** 数字：显示值 = 原始值 × scale */
const scaled = computed({
  get: () => {
    if (props.def.kind !== 'number' || num.value == null) return undefined
    return round(num.value * (props.def.scale ?? 1), props.def.precision)
  },
  set: (v: number | undefined) => {
    if (props.def.kind !== 'number') return
    model.value = v == null ? undefined : Math.round(v / (props.def.scale ?? 1))
  },
})

const bitList = computed({
  get: () => maskToBits(num.value),
  set: (list: number[]) => (model.value = bitsToMask(list)),
})

const timeRange = computed({
  get: () => dwordToTimeRange(num.value),
  set: (v: [string, string] | null | undefined) => (model.value = v ? timeRangeToDword(v) : 0),
})

/** WORD 拆成低字节、高字节 */
const pairPart = (part: 'low' | 'high') =>
  computed({
    get: () => {
      if (props.def.kind !== 'bytePair' || num.value == null) return undefined
      const raw = part === 'low' ? num.value & 0xff : (num.value >>> 8) & 0xff
      const p = props.def[part]
      return round(raw * (p.scale ?? 1), p.precision)
    },
    set: (v: number | undefined) => {
      if (props.def.kind !== 'bytePair') return
      const raw = Math.min(0xff, Math.max(0, Math.round((v ?? 0) / (props.def[part].scale ?? 1))))
      const cur = num.value ?? 0
      model.value = part === 'low' ? (cur & 0xff00) | raw : (raw << 8) | (cur & 0xff)
    },
  })
const low = pairPart('low')
const high = pairPart('high')

const unitLabel = (unit?: ParamUnit) => (unit ? t(`terminalOps.unit.${unit}`) : '')

/** 秒数超过一分钟时给个换算，比如 14400 秒 ≈ 4 小时 */
const durationHint = computed(() => {
  if (props.def.kind !== 'number' || props.def.unit !== 's' || num.value == null || num.value < 60) return ''
  const s = num.value
  const parts: string[] = []
  const d = Math.floor(s / 86400)
  const h = Math.floor((s % 86400) / 3600)
  const m = Math.floor((s % 3600) / 60)
  if (d) parts.push(t('terminalOps.duration.d', { n: d }))
  if (h) parts.push(t('terminalOps.duration.h', { n: h }))
  if (m) parts.push(t('terminalOps.duration.m', { n: m }))
  if (s % 60) parts.push(t('terminalOps.duration.s', { n: s % 60 }))
  return `≈ ${parts.join(' ')}`
})
</script>

<template>
  <div class="param-field">
    <template v-if="def.kind === 'number'">
      <el-input-number
        v-model="scaled"
        :min="(def.min ?? 0) * (def.scale ?? 1)"
        :max="(def.max ?? 0xffffffff) * (def.scale ?? 1)"
        :precision="def.precision ?? 0"
        :step="def.scale && def.scale < 1 ? def.scale : 1"
        :disabled="disabled"
        :placeholder="placeholder"
        controls-position="right"
        class="param-field__number"
      />
      <span v-if="def.unit" class="param-field__unit">{{ unitLabel(def.unit) }}</span>
      <span v-if="durationHint" class="param-field__hint">{{ durationHint }}</span>
    </template>

    <el-input
      v-else-if="def.kind === 'text'"
      :model-value="typeof model === 'string' ? model : undefined"
      :maxlength="def.maxLength"
      :show-password="def.secret"
      :disabled="disabled"
      :placeholder="placeholder"
      @update:model-value="(v: string) => (model = v)"
    />

    <el-select
      v-else-if="def.kind === 'select'"
      :model-value="num"
      :disabled="disabled"
      :placeholder="placeholder"
      @update:model-value="(v: number) => (model = v)"
    >
      <el-option v-for="o in def.options()" :key="o.value" :label="o.label" :value="o.value" />
    </el-select>

    <el-select
      v-else-if="def.kind === 'bits'"
      v-model="bitList"
      multiple
      collapse-tags
      collapse-tags-tooltip
      :max-collapse-tags="3"
      filterable
      clearable
      :disabled="disabled"
      :placeholder="model == null ? placeholder : t('terminalOps.params.noneSelected')"
    >
      <el-option v-for="b in def.bits()" :key="b.bit" :label="b.label()" :value="b.bit">
        <span>{{ b.label() }}</span>
        <span class="param-field__bit">bit{{ b.bit }}</span>
      </el-option>
    </el-select>

    <ServerAddressInput
      v-else-if="def.kind === 'servers'"
      :model-value="typeof model === 'string' ? model : undefined"
      :disabled="disabled"
      @update:model-value="(v) => (model = v)"
    />

    <el-time-picker
      v-else-if="def.kind === 'timeRange'"
      v-model="timeRange"
      is-range
      format="HH:mm"
      value-format="HH:mm"
      :disabled="disabled"
      :start-placeholder="placeholder"
      :end-placeholder="placeholder"
    />

    <div v-else-if="def.kind === 'bytePair'" class="param-field__pair">
      <label>
        <span class="muted">{{ t(`terminalOps.param.${def.low.key}`) }}</span>
        <el-input-number
          v-model="low"
          :min="0"
          :max="255 * (def.low.scale ?? 1)"
          :step="def.low.scale ?? 1"
          :precision="def.low.precision ?? 0"
          :disabled="disabled"
          :placeholder="placeholder"
          controls-position="right"
        />
        <span class="param-field__unit">{{ unitLabel(def.low.unit) }}</span>
      </label>
      <label>
        <span class="muted">{{ t(`terminalOps.param.${def.high.key}`) }}</span>
        <el-input-number
          v-model="high"
          :min="0"
          :max="255 * (def.high.scale ?? 1)"
          :step="def.high.scale ?? 1"
          :precision="def.high.precision ?? 0"
          :disabled="disabled"
          :placeholder="placeholder"
          controls-position="right"
        />
        <span class="param-field__unit">{{ unitLabel(def.high.unit) }}</span>
      </label>
    </div>
  </div>
</template>

<style scoped lang="scss">
.param-field {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
  align-items: center;
  width: 100%;

  > .el-input,
  > .el-select {
    flex: 1;
    min-width: 0;
  }

  &__number {
    width: 180px;
  }

  &__unit {
    color: var(--el-text-color-regular);
    font-size: 13px;
  }

  &__hint {
    color: var(--el-text-color-secondary);
    font-size: 12px;
  }

  &__bit {
    float: right;
    margin-left: 12px;
    color: var(--el-text-color-secondary);
    font-family: var(--vh-mono);
    font-size: 12px;
  }

  &__pair {
    display: flex;
    flex-direction: column;
    gap: 6px;

    label {
      display: flex;
      gap: 8px;
      align-items: center;

      > .muted {
        min-width: 84px;
        font-size: 13px;
      }
    }
  }
}
</style>
