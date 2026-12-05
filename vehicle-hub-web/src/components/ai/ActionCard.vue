<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { aiApi } from '@/api/ai'
import type { ActionView } from '@/types/ai'
import { formatTime } from '@/utils/format'
import JsonBlock from '@/components/common/JsonBlock.vue'

/**
 * 待确认动作卡片：Agent 的任何写操作都只生成卡片，人看清楚参数后点确认才执行。
 * 允许修改的字段（editableFields）可以在确认前改。
 */
const props = defineProps<{ action: ActionView }>()
const emit = defineEmits<{ updated: [action: ActionView] }>()
const { t, te } = useI18n()
const busy = ref(false)
const overrides = reactive<Record<string, string>>(
  Object.fromEntries(
    props.action.editableFields.map((f) => [f, String((props.action.payload ?? {})[f] ?? '')]),
  ),
)

/** 状态标签的颜色；文字在 ai.action.status.<状态> */
/** 字段名称：有翻译用翻译，没有就显示字段名 */
function fieldLabel(f: string) {
  const key = `ai.action.field.${f}`
  return te(key) ? t(key) : f
}

/** 布尔参数用开关，不让人手填 true / false */
function isBool(f: string) {
  return typeof (props.action.payload ?? {})[f] === 'boolean' || ['monitor', 'tts', 'emergency'].includes(f)
}

const STATUS_TYPES: Record<string, 'warning' | 'success' | 'danger' | 'info' | 'primary'> = {
  PENDING: 'warning',
  EXECUTING: 'primary',
  SUCCEEDED: 'success',
  FAILED: 'danger',
  REJECTED: 'info',
  EXPIRED: 'info',
}

async function confirm() {
  busy.value = true
  try {
    const changed = Object.fromEntries(
      Object.entries(overrides).filter(([k, v]) => v !== String((props.action.payload ?? {})[k] ?? '')),
    )
    const result = await aiApi.confirmAction(
      props.action.id,
      Object.keys(changed).length ? changed : undefined,
    )
    ElMessage[result.success === false ? 'error' : 'success'](
      t(result.success === false ? 'ai.action.status.FAILED' : 'ai.action.status.SUCCEEDED'),
    )
    emit('updated', result)
  } finally {
    busy.value = false
  }
}

async function reject() {
  busy.value = true
  try {
    emit('updated', await aiApi.rejectAction(props.action.id))
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="action" :class="action.status.toLowerCase()">
    <div class="action__head">
      <el-icon><Warning /></el-icon>
      <b class="flex-1">{{ action.title }}</b>
      <el-tag :type="STATUS_TYPES[action.status] ?? 'info'" size="small">
        {{ STATUS_TYPES[action.status] ? t(`ai.action.status.${action.status}`) : action.status }}
      </el-tag>
    </div>
    <div v-if="action.detail" class="action__detail">{{ action.detail }}</div>
    <el-collapse class="action__payload">
      <el-collapse-item :title="t('ai.action.payload')">
        <JsonBlock :value="action.payload" max-height="180px" />
      </el-collapse-item>
    </el-collapse>
    <template v-if="action.status === 'PENDING'">
      <el-form v-if="action.editableFields.length" label-width="120px" size="small" class="action__edit">
        <el-form-item v-for="f in action.editableFields" :key="f" :label="fieldLabel(f)">
          <el-switch v-if="isBool(f)" v-model="overrides[f]" active-value="true" inactive-value="false" />
          <el-input v-else v-model="overrides[f]" />
        </el-form-item>
      </el-form>
      <div class="action__ops">
        <span class="muted">
          {{
            action.expiresAt ? t('ai.action.validUntil', { time: formatTime(action.expiresAt, 'HH:mm') }) : ''
          }}
        </span>
        <el-button size="small" :disabled="busy" @click="reject">{{ t('ai.action.reject') }}</el-button>
        <el-button size="small" type="primary" :loading="busy" @click="confirm">
          {{ t('ai.action.confirm') }}
        </el-button>
      </div>
    </template>
    <div v-else-if="action.result" class="action__result">
      <JsonBlock :value="action.result" max-height="140px" />
    </div>
  </div>
</template>

<style scoped lang="scss">
.action {
  padding: 10px 12px;
  margin: 6px 0;
  background: var(--el-color-warning-light-9);
  border: 1px solid var(--el-color-warning-light-5);
  border-radius: 6px;

  &.succeeded {
    background: var(--el-color-success-light-9);
    border-color: var(--el-color-success-light-5);
  }

  &.failed {
    background: var(--el-color-danger-light-9);
    border-color: var(--el-color-danger-light-5);
  }

  &.rejected,
  &.expired {
    background: var(--el-fill-color-light);
    border-color: var(--vh-border);
  }

  &__head {
    display: flex;
    gap: 6px;
    align-items: center;
  }

  &__detail {
    margin-top: 6px;
    font-size: 13px;
  }

  &__payload {
    margin-top: 6px;
    --el-collapse-header-height: 30px;
    --el-collapse-header-bg-color: transparent;
    --el-collapse-content-bg-color: transparent;
  }

  &__edit {
    margin-top: 8px;
  }

  &__ops {
    display: flex;
    gap: 6px;
    align-items: center;
    justify-content: flex-end;
    margin-top: 8px;

    .muted {
      margin-right: auto;
      font-size: 12px;
    }
  }

  &__result {
    margin-top: 6px;
  }
}
</style>
