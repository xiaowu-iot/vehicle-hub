<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { screenApi } from '@/api/screen'
import { usePermission } from '@/composables/usePermission'
import type { AlarmAdvice } from '@/types/screen'
import { levelOf } from '@/utils/alarm'
import { canConfirmToTerminal, executeAdvice, type ScreenAlarm } from './screenAlarm'

/**
 * AI 处置：拿到建议（AI 值守已经算过的直接用），值班员可以改处置结果、记录和语音提醒，点「执行处置」才真正执行。
 */
const props = defineProps<{ alarm: ScreenAlarm | null; advice?: AlarmAdvice | null }>()
const visible = defineModel<boolean>({ default: false })
const emit = defineEmits<{ done: [alarmId: ScreenAlarm['id'], advice: AlarmAdvice] }>()

const { t } = useI18n()
const { can } = usePermission()
const loading = ref(false)
const executing = ref(false)
const current = ref<AlarmAdvice | null>(null)
const form = reactive({
  result: 'CONFIRMED' as AlarmAdvice['result'],
  remark: '',
  sendVoice: false,
  driverMessage: '',
  confirmToTerminal: false,
})

const RESULTS: AlarmAdvice['result'][] = ['CONFIRMED', 'RESOLVED', 'FALSE_ALARM', 'IGNORED']
const canVoice = computed(() => can('command:send'))
const handled = computed(() => props.alarm?.handleStatus !== 'UNHANDLED')

function apply(a: AlarmAdvice) {
  current.value = a
  Object.assign(form, {
    result: a.result,
    remark: a.remark,
    driverMessage: a.driverMessage ?? '',
    sendVoice: !!a.driverMessage && can('command:send'),
    confirmToTerminal: !!props.alarm && canConfirmToTerminal(props.alarm) && a.result === 'CONFIRMED',
  })
}

async function load(force = false) {
  if (!props.alarm) return
  if (props.advice && !force) {
    apply(props.advice)
    return
  }
  loading.value = true
  current.value = null
  try {
    apply(await screenApi.advice(props.alarm.id))
  } finally {
    loading.value = false
  }
}

async function execute() {
  if (!props.alarm || !current.value) return
  executing.value = true
  try {
    const r = await executeAdvice(props.alarm, {
      result: form.result,
      remark: form.remark,
      driverMessage: form.sendVoice ? form.driverMessage : null,
      confirmToTerminal: form.confirmToTerminal,
    })
    if (!r.handled) {
      ElMessage.error(r.error ?? t('screen.advice.failed'))
      return
    }
    ElMessage.success(r.voiceSent ? t('screen.advice.doneWithVoice') : t('screen.advice.done'))
    emit('done', props.alarm.id, { ...current.value, result: form.result })
    visible.value = false
  } finally {
    executing.value = false
  }
}

watch(
  () => [visible.value, props.alarm?.id] as const,
  ([open]) => {
    if (open) void load()
  },
)
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="t('screen.advice.title')"
    width="600px"
    class="advice-dialog"
    append-to-body
    destroy-on-close
  >
    <template v-if="alarm">
      <div class="advice__alarm">
        <el-tag :type="levelOf(alarm.level).type" effect="dark" size="small">
          {{ levelOf(alarm.level).label }}
        </el-tag>
        <b>{{ alarm.plateNo ?? alarm.terminalId }}</b>
        <span>{{ alarm.typeName }}</span>
        <span class="muted">{{ dayjs(alarm.startedAt).format('MM-DD HH:mm:ss') }}</span>
        <el-tag v-if="handled" size="small" type="info" class="advice__handled">
          {{ t('screen.alarms.handled') }}
        </el-tag>
      </div>

      <div v-if="loading" class="advice__loading">
        <el-icon class="is-loading"><Loading /></el-icon>
        <span>{{ t('screen.advice.thinking') }}</span>
      </div>

      <template v-else-if="current">
        <div class="advice__verdict">
          <span class="advice__risk" :class="`advice__risk--${current.risk.toLowerCase()}`">
            {{ t(`screen.advice.risk.${current.risk}`) }}
          </span>
          <p>{{ current.summary }}</p>
          <el-tag size="small" :type="current.ai ? 'primary' : 'info'" effect="plain" class="advice__source">
            {{
              current.ai
                ? t('screen.advice.byAi', { model: current.model ?? 'AI' })
                : t('screen.advice.byRule')
            }}
          </el-tag>
        </div>
        <ol v-if="current.steps.length" class="advice__steps">
          <li v-for="(s, i) in current.steps" :key="i">{{ s }}</li>
        </ol>

        <el-form label-width="100px" class="advice__form" :disabled="handled">
          <el-form-item :label="t('screen.advice.result')">
            <el-radio-group v-model="form.result">
              <el-radio-button v-for="r in RESULTS" :key="r" :value="r">
                {{ t(`screen.advice.results.${r}`) }}
              </el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item :label="t('screen.advice.remark')">
            <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="500" show-word-limit />
          </el-form-item>
          <el-form-item v-if="canVoice" :label="t('screen.advice.voice')">
            <div class="advice__voice">
              <el-switch v-model="form.sendVoice" />
              <el-input
                v-model="form.driverMessage"
                :disabled="!form.sendVoice"
                maxlength="60"
                :placeholder="t('screen.advice.voicePlaceholder')"
              />
            </div>
          </el-form-item>
          <el-form-item v-if="canConfirmToTerminal(alarm)" :label="t('screen.advice.terminalConfirm')">
            <el-switch v-model="form.confirmToTerminal" />
          </el-form-item>
        </el-form>
      </template>
    </template>
    <template #footer>
      <el-button :disabled="loading" @click="load(true)">
        <el-icon><Refresh /></el-icon>
        {{ t('screen.advice.regenerate') }}
      </el-button>
      <el-button @click="visible = false">{{ t('common.action.cancel') }}</el-button>
      <el-button
        v-if="can('alarm:handle')"
        type="primary"
        :loading="executing"
        :disabled="!current || handled || !form.remark.trim()"
        @click="execute"
      >
        {{ t('screen.advice.execute') }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped lang="scss">
.advice {
  &__alarm {
    display: flex;
    gap: 10px;
    align-items: center;
    padding: 10px 12px;
    font-size: 14px;
    background: var(--el-fill-color-light);
    border-radius: 4px;
  }

  &__handled {
    margin-left: auto;
  }

  &__loading {
    display: flex;
    gap: 8px;
    align-items: center;
    justify-content: center;
    padding: 48px 0;
    color: var(--el-text-color-secondary);
  }

  &__verdict {
    display: flex;
    gap: 12px;
    align-items: flex-start;
    margin: 16px 0 8px;

    p {
      flex: 1;
      margin: 0;
      line-height: 1.7;
    }
  }

  &__risk {
    flex: none;
    padding: 2px 10px;
    font-size: 13px;
    font-weight: 600;
    border-radius: 3px;

    &--low {
      color: #22c55e;
      background: rgba(34, 197, 94, 0.14);
    }

    &--medium {
      color: #f59e0b;
      background: rgba(245, 158, 11, 0.14);
    }

    &--high {
      color: #ef4444;
      background: rgba(239, 68, 68, 0.16);
    }
  }

  &__source {
    flex: none;
  }

  &__steps {
    padding-left: 20px;
    margin: 0 0 16px;
    line-height: 1.9;
    color: var(--el-text-color-regular);
  }

  &__voice {
    display: flex;
    gap: 10px;
    align-items: center;
    width: 100%;
  }
}
</style>
