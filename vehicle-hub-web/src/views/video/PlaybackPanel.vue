<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { videoApi } from '@/api/video'
import type { Id } from '@/types/common'
import type { CellSource, PlaybackAction, Recording } from '@/types/video'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import VideoCell from '@/components/video/VideoCell.vue'
import { formatBytes, formatDuration, formatTime } from '@/utils/format'
import { alarmBitNames } from '@/utils/jt808'
import { rangeShortcuts, todayRange } from '@/utils/dates'

/** 录像回放：查终端里的录像（0x9205）→ 选一段回放（0x9201）→ 暂停、快进、拖动（0x9202） */
const { t } = useI18n()
const vehicleId = ref<Id>()
const plate = ref('')
const channel = ref(0)
const range = ref<[Date, Date]>(todayRange())
const loading = ref(false)
const recordings = shallowRef<Recording[]>([])
const source = ref<CellSource | null>(null)
const playing = shallowRef<Recording>()
const paused = ref(false)
const seekValue = ref(0)
const starting = ref(false)

const streamId = computed(() => source.value?.playView?.streamId)
const span = computed(() =>
  playing.value ? (Date.parse(playing.value.end) - Date.parse(playing.value.start)) / 1000 : 0,
)

async function query() {
  if (!vehicleId.value) {
    ElMessage.warning(t('video.playback.pickVehicle'))
    return
  }
  loading.value = true
  try {
    recordings.value = await videoApi.recordings({
      vehicleId: vehicleId.value,
      channel: channel.value,
      start: dayjs(range.value[0]).toISOString(),
      end: dayjs(range.value[1]).toISOString(),
    })
    if (!recordings.value.length) ElMessage.info(t('video.playback.noRecordings'))
  } finally {
    loading.value = false
  }
}

async function play(r: Recording) {
  starting.value = true
  try {
    const view = await videoApi.playback({
      vehicleId: vehicleId.value,
      channel: r.channel,
      start: r.start,
      end: r.end,
      mediaType: 0,
      streamType: 0,
      storageType: 0,
      playMode: 0,
      speed: 0,
    })
    playing.value = r
    paused.value = false
    seekValue.value = 0
    source.value = {
      key: view.streamId + Date.now(),
      title: `${t('video.channelTitle', { plate: plate.value, n: r.channel })} · ${formatTime(r.start, 'MM-DD HH:mm:ss')}`,
      vehicleId: vehicleId.value,
      channel: r.channel,
      mode: 'playback',
      playView: view,
    }
  } finally {
    starting.value = false
  }
}

async function control(action: PlaybackAction, speed?: number) {
  if (!streamId.value) return
  await videoApi.control(streamId.value, {
    action,
    speed,
    seekTime:
      action === 'SEEK' && playing.value
        ? dayjs(playing.value.start).add(seekValue.value, 'second').toISOString()
        : undefined,
  })
  if (action === 'PAUSE') paused.value = true
  if (action === 'START') paused.value = false
  if (action === 'STOP') source.value = null
}
</script>

<template>
  <div class="playback">
    <div class="vh-card">
      <div class="vh-query">
        <VehicleSelect v-model="vehicleId" style="width: 180px" @change="(v) => (plate = v?.plateNo ?? '')" />
        <el-select v-model="channel" style="width: 120px">
          <el-option :label="t('video.playback.allChannels')" :value="0" />
          <el-option v-for="c in 16" :key="c" :label="t('video.live.channel', { n: c })" :value="c" />
        </el-select>
        <el-date-picker
          v-model="range"
          type="datetimerange"
          :shortcuts="rangeShortcuts"
          :clearable="false"
          style="width: 360px"
        />
        <el-button type="primary" :loading="loading" @click="query">
          <el-icon><Search /></el-icon>
          {{ t('video.playback.query') }}
        </el-button>
      </div>
    </div>
    <div class="playback__body">
      <div class="vh-card playback__list">
        <el-table v-loading="loading" :data="recordings" height="100%" size="small">
          <el-table-column prop="channel" :label="t('video.playback.channel')" width="80" />
          <el-table-column :label="t('video.playback.start')" width="150">
            <template #default="{ row }">{{ formatTime(row.start, 'MM-DD HH:mm:ss') }}</template>
          </el-table-column>
          <el-table-column :label="t('video.playback.duration')" width="100">
            <template #default="{ row }">
              {{ formatDuration((Date.parse(row.end) - Date.parse(row.start)) / 1000) }}
            </template>
          </el-table-column>
          <el-table-column :label="t('video.playback.size')" width="90">
            <template #default="{ row }">{{ formatBytes(row.size) }}</template>
          </el-table-column>
          <el-table-column :label="t('video.playback.alarm')">
            <template #default="{ row }">
              <span class="ellipsis">
                {{ alarmBitNames(row.alarmFlags).join(t('video.playback.alarmSep')) || '—' }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="" width="80" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" :loading="starting" @click="play(row as Recording)">
                {{ t('video.playback.play') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
      <div class="playback__player">
        <VideoCell :source="source" class="playback__video" @close="source = null" />
        <div class="vh-card playback__controls">
          <el-button-group>
            <el-button :disabled="!streamId" @click="control(paused ? 'START' : 'PAUSE')">
              <el-icon>
                <VideoPlay v-if="paused" />
                <VideoPause v-else />
              </el-icon>
              {{ paused ? t('video.playback.resume') : t('video.playback.pause') }}
            </el-button>
            <el-button :disabled="!streamId" @click="control('REWIND', 2)">
              {{ t('video.playback.rewind') }}
            </el-button>
            <el-button :disabled="!streamId" @click="control('FAST_FORWARD', 2)">
              {{ t('video.playback.x2') }}
            </el-button>
            <el-button :disabled="!streamId" @click="control('FAST_FORWARD', 3)">
              {{ t('video.playback.x4') }}
            </el-button>
            <el-button :disabled="!streamId" @click="control('START')">
              {{ t('video.playback.normal') }}
            </el-button>
            <el-button :disabled="!streamId" type="danger" plain @click="control('STOP')">
              {{ t('video.playback.stop') }}
            </el-button>
          </el-button-group>
          <el-slider
            v-model="seekValue"
            :max="Math.max(1, span)"
            :disabled="!streamId"
            :format-tooltip="
              (v: number) =>
                playing ? formatTime(dayjs(playing.start).add(v, 'second').toDate(), 'HH:mm:ss') : ''
            "
            class="playback__seek"
            @change="control('SEEK')"
          />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.playback {
  display: flex;
  flex-direction: column;
  gap: 10px;
  height: 100%;

  &__body {
    display: flex;
    flex: 1;
    gap: 10px;
    min-height: 0;
  }

  &__list {
    flex: 0 0 520px;
    padding: 8px;
  }

  &__player {
    display: flex;
    flex: 1;
    flex-direction: column;
    gap: 8px;
    min-width: 0;
  }

  &__video {
    flex: 1;
  }

  &__controls {
    display: flex;
    gap: 16px;
    align-items: center;
    padding: 8px 12px;
  }

  &__seek {
    flex: 1;
  }
}
</style>
