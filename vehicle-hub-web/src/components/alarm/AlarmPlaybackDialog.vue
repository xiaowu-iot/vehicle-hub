<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { videoApi } from '@/api/video'
import { ApiError } from '@/api/http'
import type { AlarmRecord } from '@/types/alarm'
import type { CellSource, Recording } from '@/types/video'
import VideoCell from '@/components/video/VideoCell.vue'
import { formatBytes, formatDuration, formatTime } from '@/utils/format'

/**
 * 报警时段录像回放：附件没传上来或丢了时，直接从终端存储里调这段时间的录像看。
 * 查询范围 = 报警开始前 N 秒 ~ 结束后 N 秒，全部通道一起查（0x9205）；自动播放覆盖报警开始时刻的那段，
 * 每段只回放落在查询范围里的部分（0x9201），不把整段几十分钟的录像都拉下来。
 */
const props = defineProps<{ alarm: AlarmRecord | null }>()
const visible = defineModel<boolean>({ default: false })
const { t } = useI18n()

const MARGINS = [30, 60, 180, 300]
const margin = ref(60)
const loading = ref(false)
const error = ref('')
const recordings = shallowRef<Recording[]>([])
const playing = shallowRef<Recording>()
const source = ref<CellSource | null>(null)
const starting = ref(false)

/** 报警结束时间：进行中的报警取最后一次上报时间，都没有就按开始时间 */
const span = computed(() => {
  const a = props.alarm
  if (!a) return null
  const end = a.endedAt ?? a.lastAt ?? a.startedAt
  return {
    start: dayjs(a.startedAt).subtract(margin.value, 'second'),
    end: dayjs(end).add(margin.value, 'second'),
  }
})

/** 报警结束不到 15 分钟：终端多半还在写这段录像，查不到时提示稍后再查 */
const recent = computed(() => {
  const a = props.alarm
  return !!a && Date.now() - Date.parse(a.endedAt ?? a.lastAt ?? a.startedAt) < 15 * 60_000
})

const target = computed(() =>
  props.alarm?.vehicleId ? { vehicleId: props.alarm.vehicleId } : { terminalId: props.alarm?.terminalId },
)

async function query() {
  const w = span.value
  if (!w) return
  loading.value = true
  error.value = ''
  stop()
  try {
    recordings.value = (
      await videoApi.recordings({
        ...target.value,
        channel: 0,
        start: w.start.toISOString(),
        end: w.end.toISOString(),
      })
    ).sort((a, b) => a.channel - b.channel || Date.parse(a.start) - Date.parse(b.start))
    const startedAt = Date.parse(props.alarm!.startedAt)
    const first =
      recordings.value.find((r) => Date.parse(r.start) <= startedAt && Date.parse(r.end) >= startedAt) ??
      recordings.value[0]
    if (first) await play(first)
  } catch (e) {
    recordings.value = []
    error.value = e instanceof ApiError ? e.message : String(e)
  } finally {
    loading.value = false
  }
}

async function play(r: Recording) {
  const w = span.value
  if (!w) return
  starting.value = true
  try {
    // 只回放报警时段内的部分
    const start = dayjs(r.start).isAfter(w.start) ? dayjs(r.start) : w.start
    const end = dayjs(r.end).isBefore(w.end) ? dayjs(r.end) : w.end
    const view = await videoApi.playback({
      ...target.value,
      channel: r.channel,
      start: start.toISOString(),
      end: end.toISOString(),
      mediaType: 0,
      streamType: 0,
      storageType: 0,
      playMode: 0,
      speed: 0,
    })
    playing.value = r
    source.value = {
      key: view.streamId + Date.now(),
      title: t('alarmPlayback.cellTitle', {
        plate: props.alarm?.plateNo ?? props.alarm?.terminalId ?? '',
        channel: r.channel,
        time: formatTime(start.toISOString(), 'MM-DD HH:mm:ss'),
      }),
      ...target.value,
      channel: r.channel,
      mode: 'playback',
      playView: view,
    }
  } finally {
    starting.value = false
  }
}

function stop() {
  source.value = null
  playing.value = undefined
}

watch(visible, (open) => {
  if (open) void query()
  else {
    stop()
    recordings.value = []
  }
})
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="t('alarmPlayback.title')"
    width="960px"
    top="5vh"
    destroy-on-close
    append-to-body
  >
    <div v-if="alarm && span" class="playback">
      <div class="playback__bar">
        <span class="playback__range">
          {{ alarm.plateNo ?? alarm.terminalId }} · {{ alarm.typeName }} ·
          {{ formatTime(span.start.toISOString()) }} ~ {{ formatTime(span.end.toISOString(), 'HH:mm:ss') }}
        </span>
        <div class="flex-1" />
        <span class="muted">{{ t('alarmPlayback.margin') }}</span>
        <el-select v-model="margin" style="width: 110px" @change="query">
          <el-option
            v-for="m in MARGINS"
            :key="m"
            :label="m < 60 ? t('alarmPlayback.seconds', { n: m }) : t('alarmPlayback.minutes', { n: m / 60 })"
            :value="m"
          />
        </el-select>
        <el-button :loading="loading" @click="query">
          <el-icon><Refresh /></el-icon>
          {{ t('alarmPlayback.requery') }}
        </el-button>
      </div>

      <div class="playback__body">
        <div class="playback__player">
          <VideoCell v-if="source" :source="source" active @close="stop" />
          <el-empty
            v-else
            :image-size="70"
            :description="loading || starting ? t('alarmPlayback.loading') : t('alarmPlayback.pick')"
          />
        </div>
        <div class="playback__list">
          <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
          <el-empty
            v-else-if="!loading && !recordings.length"
            :image-size="60"
            :description="recent ? t('alarmPlayback.stillRecording') : t('alarmPlayback.noRecording')"
          />
          <el-table
            v-else
            v-loading="loading"
            :data="recordings"
            size="small"
            max-height="420"
            highlight-current-row
            :row-class-name="({ row }) => (row === playing ? 'is-playing' : '')"
            @row-click="(r: Recording) => play(r)"
          >
            <el-table-column :label="t('alarmPlayback.channel')" width="64">
              <template #default="{ row }">CH{{ row.channel }}</template>
            </el-table-column>
            <el-table-column :label="t('alarmPlayback.segment')" min-width="150">
              <template #default="{ row }">
                {{ formatTime(row.start, 'HH:mm:ss') }} ~ {{ formatTime(row.end, 'HH:mm:ss') }}
              </template>
            </el-table-column>
            <el-table-column :label="t('alarmPlayback.duration')" width="80">
              <template #default="{ row }">
                {{ formatDuration((Date.parse(row.end) - Date.parse(row.start)) / 1000) }}
              </template>
            </el-table-column>
            <el-table-column :label="t('alarmPlayback.size')" width="76">
              <template #default="{ row }">{{ formatBytes(row.size) }}</template>
            </el-table-column>
          </el-table>
          <div class="muted hint">{{ t('alarmPlayback.hint') }}</div>
        </div>
      </div>
    </div>
  </el-dialog>
</template>

<style scoped lang="scss">
.playback {
  display: flex;
  flex-direction: column;
  gap: 12px;

  &__bar {
    display: flex;
    gap: 8px;
    align-items: center;
  }

  &__range {
    font-weight: 600;
  }

  &__body {
    display: grid;
    grid-template-columns: 1fr 340px;
    gap: 12px;
    min-height: 360px;
  }

  &__player {
    display: flex;
    align-items: center;
    justify-content: center;
    min-height: 360px;
    overflow: hidden;
    background: #000;
    border-radius: 6px;

    :deep(.el-empty__description p) {
      color: #9ca3af;
    }
  }

  &__list {
    display: flex;
    flex-direction: column;
    gap: 8px;

    :deep(.is-playing td) {
      background: var(--el-color-primary-light-9) !important;
    }

    :deep(.el-table__row) {
      cursor: pointer;
    }
  }
}

.hint {
  font-size: 12px;
  line-height: 1.5;
}
</style>
