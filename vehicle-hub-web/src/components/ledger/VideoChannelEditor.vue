<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { commandApi } from '@/api/command'
import { usePermission } from '@/composables/usePermission'
import type { VideoChannel } from '@/types/ledger'
import type { ChannelList } from '@/types/terminalOps'
import { isRawBytes, parseParamReply } from '@/utils/terminalParams'

/**
 * 视频通道勾选：勾上要显示的逻辑通道号（可以跳号，如 1、2、3、5），给接了云台的通道再勾「云台」。
 * 传了 terminalId 时可以从终端读 0x0076 音视频通道列表自动填（音频通道不算，带云台标记的自动勾上）。
 */
const model = defineModel<VideoChannel[]>({ required: true })
const props = defineProps<{ terminalId?: string }>()

const { t } = useI18n()
const { can } = usePermission()
const CHANNELS_PARAM = 0x0076
const BASE = 8
const MAX_NO = 255

const extra = ref<number | null>(null)
const reading = ref(false)

const byNo = computed(() => new Map(model.value.map((c) => [c.no, c])))
/** 显示 1~8，勾了更大的号也一起显示 */
const shown = computed(() => {
  const nos = new Set(Array.from({ length: BASE }, (_, i) => i + 1))
  model.value.forEach((c) => nos.add(c.no))
  return [...nos].sort((a, b) => a - b)
})
const summary = computed(() =>
  model.value.length
    ? t('ledger.channels.summary', {
        n: model.value.length,
        list: model.value.map((c) => (c.ptz ? t('ledger.channels.withPtz', { n: c.no }) : c.no)).join(', '),
      })
    : t('ledger.channels.none'),
)

function sorted(list: VideoChannel[]) {
  return [...list].sort((a, b) => a.no - b.no)
}

function toggle(no: number) {
  model.value = byNo.value.has(no)
    ? model.value.filter((c) => c.no !== no)
    : sorted([...model.value, { no, ptz: false }])
}

function togglePtz(no: number) {
  model.value = model.value.map((c) => (c.no === no ? { ...c, ptz: !c.ptz } : c))
}

function add() {
  const no = extra.value
  if (no == null || no < 1 || no > MAX_NO) return
  if (!byNo.value.has(no)) model.value = sorted([...model.value, { no, ptz: false }])
  extra.value = null
}

async function readFromTerminal() {
  if (!props.terminalId) return
  reading.value = true
  try {
    const record = await commandApi.send({
      terminalId: props.terminalId,
      command: { type: 'QUERY_PARAMETERS', ids: [CHANNELS_PARAM] },
    })
    if (record.status !== 'SUCCESS') {
      ElMessage.warning(t('ledger.channels.readFailed', { status: t(`terminalOps.status.${record.status}`) }))
      return
    }
    const value = parseParamReply(record.replyBody)[CHANNELS_PARAM]
    if (!value || isRawBytes(value) || typeof value !== 'object' || !('channels' in value)) {
      ElMessage.info(t('ledger.channels.notSupported'))
      return
    }
    const video = (value as ChannelList).channels.filter((c) => c.type !== 1)
    const merged = new Map<number, VideoChannel>()
    video.forEach((c) => {
      if (c.logical >= 1 && c.logical <= MAX_NO)
        merged.set(c.logical, { no: c.logical, ptz: (merged.get(c.logical)?.ptz ?? false) || c.ptz })
    })
    if (!merged.size) {
      ElMessage.info(t('ledger.channels.emptyReply'))
      return
    }
    model.value = sorted([...merged.values()])
    ElMessage.success(t('ledger.channels.readDone', { n: merged.size }))
  } catch {
    // 请求层已提示
  } finally {
    reading.value = false
  }
}
</script>

<template>
  <div class="vce">
    <div class="vce__grid">
      <div v-for="no in shown" :key="no" class="vce__item" :class="{ on: byNo.has(no) }">
        <el-checkbox :model-value="byNo.has(no)" size="small" @change="toggle(no)">
          {{ t('ledger.channels.ch', { n: no }) }}
        </el-checkbox>
        <el-checkbox
          :model-value="byNo.get(no)?.ptz ?? false"
          :disabled="!byNo.has(no)"
          size="small"
          class="vce__ptz"
          @change="togglePtz(no)"
        >
          {{ t('ledger.channels.ptz') }}
        </el-checkbox>
      </div>
    </div>
    <div class="vce__tools">
      <el-input-number
        v-model="extra"
        :min="1"
        :max="MAX_NO"
        :value-on-clear="null"
        :placeholder="t('ledger.channels.otherNo')"
        size="small"
        controls-position="right"
        class="vce__extra"
        @keyup.enter="add"
      />
      <el-button size="small" :disabled="extra == null" @click="add">
        {{ t('ledger.channels.add') }}
      </el-button>
      <el-button
        v-if="terminalId && can('command:send')"
        size="small"
        :loading="reading"
        @click="readFromTerminal"
      >
        <el-icon><Download /></el-icon>
        {{ t('ledger.channels.readFromTerminal') }}
      </el-button>
    </div>
    <div class="vce__summary">{{ summary }}</div>
  </div>
</template>

<style scoped lang="scss">
.vce {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;

  &__grid {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 4px;
  }

  &__item {
    display: flex;
    flex-direction: column;
    padding: 2px 8px;
    background: var(--el-fill-color-lighter);
    border: 1px solid var(--vh-border);
    border-radius: 4px;

    &.on {
      border-color: var(--el-color-primary-light-5);
    }

    .el-checkbox {
      height: 22px;
      margin-right: 0;
    }
  }

  &__ptz :deep(.el-checkbox__label) {
    font-size: 12px;
    color: var(--el-text-color-secondary);
  }

  &__tools {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    align-items: center;
  }

  &__extra {
    width: 130px;
  }

  &__summary {
    font-size: 12px;
    line-height: 1.5;
    color: var(--el-text-color-secondary);
  }
}
</style>
