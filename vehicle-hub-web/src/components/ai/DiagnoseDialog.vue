<script setup lang="ts">
import { ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { aiApi } from '@/api/ai'
import { ApiError } from '@/api/http'
import type { Id } from '@/types/common'
import type { DiagnosisKind, DiagnosisResult } from '@/types/ai'
import { formatTime } from '@/utils/format'
import MarkdownText from './MarkdownText.vue'

/**
 * 接入诊断：平台先按规则查原始报文、会话事件、最后位置得出结论（不依赖模型），
 * 配了模型时再让模型把发现写成处理建议。
 */
const props = defineProps<{ vehicleId?: Id | null; terminalId?: string | null; title?: string }>()
const { t } = useI18n()
const visible = defineModel<boolean>({ default: false })
const KINDS: DiagnosisKind[] = ['AUTO', 'OFFLINE', 'AUTH', 'DRIFT']
const kind = ref<DiagnosisKind>('AUTO')
const result = shallowRef<DiagnosisResult>()
const loading = ref(false)
const error = ref('')

async function run() {
  loading.value = true
  error.value = ''
  try {
    result.value = await aiApi.diagnose(
      {
        vehicleId: props.vehicleId ?? undefined,
        terminalId: props.vehicleId ? undefined : (props.terminalId ?? undefined),
      },
      kind.value,
    )
  } catch (e) {
    result.value = undefined
    error.value = e instanceof ApiError ? e.message : String(e)
  } finally {
    loading.value = false
  }
}

watch(visible, (v) => {
  if (v) {
    result.value = undefined
    void run()
  }
})
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="t('ai.diagnose.title', { target: title ?? terminalId ?? '' })"
    width="680px"
    append-to-body
  >
    <div class="vh-query">
      <el-radio-group v-model="kind" size="small" @change="run">
        <el-radio-button v-for="k in KINDS" :key="k" :value="k">
          {{ t(`ai.diagnose.kind.${k}`) }}
        </el-radio-button>
      </el-radio-group>
    </div>
    <div v-loading="loading" class="diagnose">
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <template v-else-if="result">
        <el-alert :title="result.conclusion" type="info" :closable="false" show-icon />
        <div v-for="f in result.findings" :key="f.code" class="finding" :class="f.severity.toLowerCase()">
          <div class="finding__title">
            <el-tag
              :type="f.severity === 'ERROR' ? 'danger' : f.severity === 'WARN' ? 'warning' : 'info'"
              size="small"
            >
              {{ t(`ai.diagnose.severity.${f.severity}`) }}
            </el-tag>
            {{ f.title }}
          </div>
          <div v-if="f.evidence" class="muted">{{ t('ai.diagnose.evidence', { text: f.evidence }) }}</div>
          <div v-if="f.suggestion">{{ t('ai.diagnose.suggestion', { text: f.suggestion }) }}</div>
        </div>
        <template v-if="result.explanation">
          <h4>{{ t('ai.diagnose.explanation') }}</h4>
          <MarkdownText :text="result.explanation" />
        </template>
        <el-alert
          v-else-if="result.modelError"
          :title="t('ai.diagnose.modelError', { error: result.modelError })"
          type="warning"
          :closable="false"
        />
        <div class="muted time">{{ formatTime(result.diagnosedAt) }}</div>
      </template>
    </div>
  </el-dialog>
</template>

<style scoped lang="scss">
.diagnose {
  min-height: 160px;
  margin-top: 10px;

  h4 {
    margin: 14px 0 6px;
  }
}

.finding {
  padding: 8px 10px;
  margin-top: 8px;
  font-size: 13px;
  line-height: 1.6;
  border-left: 3px solid var(--el-color-info);
  background: var(--el-fill-color-lighter);

  &.error {
    border-left-color: var(--el-color-danger);
  }

  &.warn {
    border-left-color: var(--el-color-warning);
  }

  &__title {
    display: flex;
    gap: 6px;
    align-items: center;
    font-weight: 600;
  }
}

.time {
  margin-top: 10px;
  font-size: 12px;
  text-align: right;
}
</style>
