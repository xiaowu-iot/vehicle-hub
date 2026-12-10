<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { videoApi } from '@/api/video'
import { ApiError } from '@/api/http'
import { usePermission } from '@/composables/usePermission'
import { useTalk } from '@/composables/useTalk'
import { channelRange, videoChannelsOf } from '@/composables/useVideoChannels'
import type { Id } from '@/types/common'
import type { VideoChannel } from '@/types/ledger'
import type { CellSource, Recording } from '@/types/video'
import type { VideoMode } from '@/types/screen'
import VideoCell from '@/components/video/VideoCell.vue'
import { formatBytes } from '@/utils/format'

/**
 * 大屏上的车辆视频窗：实时（单路 / 四宫格）、回放（按时段查终端录像再点播）、双向对讲。
 * 关窗或换车时停掉所有流和对讲；流的开关、码流切换都由 VideoCell 负责。
 * autoTalk：打开时直接发起对讲（车辆卡片上点「对讲」）。
 */
const props = defineProps<{ vehicleId: Id; plateNo: string; mode: VideoMode; autoTalk?: boolean }>()
const emit = defineEmits<{ close: []; 'update:mode': [mode: VideoMode] }>()

const { t } = useI18n()
const { can } = usePermission()
const talk = useTalk()

const RANGES = [30, 60, 180, 720]
const channels = shallowRef<VideoChannel[]>(channelRange(4))
const layout = ref<1 | 4>(4)
const current = ref(1)
const rangeMinutes = ref(60)
const recordings = shallowRef<Recording[]>([])
const querying = ref(false)
const queryError = ref('')
const playing = shallowRef<Recording>()
const playbackSource = ref<CellSource | null>(null)

const tab = computed({ get: () => props.mode, set: (m: VideoMode) => emit('update:mode', m) })

/** 实时格子：四宫格放前 4 路（按通道列表，可能跳号），单路放当前通道 */
const liveCells = computed<CellSource[]>(() => {
  const nos = layout.value === 1 ? [current.value] : channels.value.slice(0, 4).map((c) => c.no)
  return nos.map((ch) => ({
    key: `${props.vehicleId}-${ch}`,
    title: t('video.channelTitle', { plate: props.plateNo, n: ch }),
    vehicleId: props.vehicleId,
    channel: ch,
    mode: 'live',
  }))
})

async function queryRecordings() {
  querying.value = true
  queryError.value = ''
  playbackSource.value = null
  playing.value = undefined
  try {
    const end = dayjs()
    recordings.value = (
      await videoApi.recordings({
        vehicleId: props.vehicleId,
        channel: 0,
        start: end.subtract(rangeMinutes.value, 'minute').toISOString(),
        end: end.toISOString(),
      })
    ).sort((a, b) => Date.parse(b.start) - Date.parse(a.start) || a.channel - b.channel)
  } catch (e) {
    recordings.value = []
    queryError.value = e instanceof ApiError ? e.message : String(e)
  } finally {
    querying.value = false
  }
}

async function play(r: Recording) {
  const view = await videoApi.playback({
    vehicleId: props.vehicleId,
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
  playbackSource.value = {
    key: view.streamId + Date.now(),
    title: t('screen.video.playbackTitle', {
      plate: props.plateNo,
      channel: r.channel,
      time: dayjs(r.start).format('HH:mm:ss'),
    }),
    vehicleId: props.vehicleId,
    channel: r.channel,
    mode: 'playback',
    playView: view,
  }
}

async function toggleTalk() {
  if (talk.active.value) {
    await talk.stop()
    return
  }
  await talk
    .start({ vehicleId: props.vehicleId })
    .catch(() => ElMessage.error(talk.error.value || t('video.live.talkFailed')))
}

function close() {
  void talk.stop()
  emit('close')
}

watch(
  () => props.vehicleId,
  async (id) => {
    void talk.stop()
    recordings.value = []
    playbackSource.value = null
    channels.value = await videoChannelsOf(id)
    current.value = channels.value[0]?.no ?? 1
    if (props.mode === 'playback') void queryRecordings()
    if (props.autoTalk && can('video:talk')) void toggleTalk()
  },
  { immediate: true },
)

watch(tab, (m) => {
  if (m === 'playback' && !recordings.value.length && !querying.value) void queryRecordings()
})

onBeforeUnmount(() => void talk.stop())
</script>

<template>
  <div class="vw">
    <header class="vw__head">
      <span class="vw__dot" />
      <b>{{ plateNo }}</b>
      <div class="vw__tabs">
        <button type="button" :class="{ on: tab === 'live' }" @click="tab = 'live'">
          {{ t('screen.video.live') }}
        </button>
        <button type="button" :class="{ on: tab === 'playback' }" @click="tab = 'playback'">
          {{ t('screen.video.playback') }}
        </button>
      </div>
      <button
        v-if="can('video:talk')"
        type="button"
        class="vw__talk"
        :class="{ on: talk.active.value }"
        :disabled="talk.connecting.value"
        @click="toggleTalk"
      >
        <el-icon :class="{ 'is-loading': talk.connecting.value }">
          <Loading v-if="talk.connecting.value" />
          <Microphone v-else />
        </el-icon>
        {{ talk.active.value ? t('screen.video.stopTalk') : t('screen.video.talk') }}
        <span v-if="talk.active.value" class="vw__wave">
          <i />
          <i />
          <i />
        </span>
      </button>
      <button type="button" class="vw__close" :title="t('common.action.close')" @click="close">
        <el-icon><Close /></el-icon>
      </button>
    </header>

    <!-- 实时 -->
    <div v-if="tab === 'live'" class="vw__body">
      <div class="vw__bar">
        <div class="vw__channels">
          <button
            v-for="ch in channels"
            :key="ch.no"
            type="button"
            :class="{ on: layout === 1 && current === ch.no }"
            @click="((current = ch.no), (layout = 1))"
          >
            CH{{ ch.no }}
          </button>
        </div>
        <button type="button" class="vw__grid" :class="{ on: layout === 4 }" @click="layout = 4">
          <el-icon><Grid /></el-icon>
          {{ t('screen.video.quad') }}
        </button>
      </div>
      <div v-if="!channels.length" class="vw__empty">{{ t('video.live.noChannels') }}</div>
      <div v-else class="vw__cells" :class="`vw__cells--${layout}`">
        <VideoCell v-for="c in liveCells" :key="c.key" :source="c" />
      </div>
    </div>

    <!-- 回放 -->
    <div v-else class="vw__body vw__body--playback">
      <div class="vw__bar">
        <div class="vw__channels">
          <button
            v-for="m in RANGES"
            :key="m"
            type="button"
            :class="{ on: rangeMinutes === m }"
            @click="((rangeMinutes = m), queryRecordings())"
          >
            {{ m >= 60 ? t('screen.video.hours', { n: m / 60 }) : t('screen.video.minutes', { n: m }) }}
          </button>
        </div>
        <button type="button" class="vw__grid" :disabled="querying" @click="queryRecordings">
          <el-icon :class="{ 'is-loading': querying }"><Refresh /></el-icon>
          {{ t('screen.video.query') }}
        </button>
      </div>
      <div class="vw__split">
        <div class="vw__player">
          <VideoCell v-if="playbackSource" :source="playbackSource" @close="playbackSource = null" />
          <div v-else class="vw__empty">{{ t('screen.video.pickRecording') }}</div>
        </div>
        <ul class="vw__list">
          <li v-if="querying" class="vw__hint">
            <el-icon class="is-loading"><Loading /></el-icon>
            {{ t('screen.video.querying') }}
          </li>
          <li v-else-if="queryError" class="vw__hint vw__hint--err">{{ queryError }}</li>
          <li v-else-if="!recordings.length" class="vw__hint">{{ t('screen.video.noRecordings') }}</li>
          <li
            v-for="r in recordings"
            :key="`${r.channel}-${r.start}`"
            :class="{ on: playing === r }"
            @click="play(r)"
          >
            <span class="ch">CH{{ r.channel }}</span>
            <span>{{ dayjs(r.start).format('HH:mm:ss') }} – {{ dayjs(r.end).format('HH:mm:ss') }}</span>
            <em>{{ formatBytes(r.size) }}</em>
          </li>
        </ul>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
$line: rgba(64, 140, 230, 0.35);

.vw {
  display: flex;
  flex-direction: column;
  background: rgba(5, 16, 34, 0.94);
  border: 1px solid $line;
  box-shadow:
    0 10px 40px rgba(0, 0, 0, 0.55),
    0 0 24px rgba(30, 110, 220, 0.25);

  &__head {
    display: flex;
    gap: 10px;
    align-items: center;
    height: 40px;
    padding: 0 10px 0 14px;
    background: linear-gradient(90deg, rgba(36, 104, 200, 0.45), rgba(36, 104, 200, 0.05));
    border-bottom: 1px solid $line;

    b {
      font-size: 16px;
      color: #fff;
    }
  }

  &__dot {
    width: 8px;
    height: 8px;
    background: #ef4444;
    border-radius: 50%;
    box-shadow: 0 0 8px #ef4444;
    animation: vw-blink 1.2s infinite;
  }

  &__tabs,
  &__channels {
    display: flex;

    button {
      height: 24px;
      padding: 0 10px;
      font-size: 12px;
      color: #8fb0d3;
      cursor: pointer;
      background: transparent;
      border: 1px solid rgba(64, 140, 230, 0.3);

      & + button {
        border-left: 0;
      }

      &.on {
        color: #fff;
        background: rgba(47, 134, 246, 0.5);
        border-color: rgba(79, 179, 255, 0.7);
      }
    }
  }

  &__talk {
    display: inline-flex;
    gap: 4px;
    align-items: center;
    height: 26px;
    padding: 0 10px;
    margin-left: auto;
    font-size: 12px;
    color: #c4f1d4;
    cursor: pointer;
    background: rgba(34, 197, 94, 0.14);
    border: 1px solid rgba(34, 197, 94, 0.5);

    &.on {
      color: #fff;
      background: linear-gradient(180deg, #dc2626, #991b1b);
      border-color: #f87171;
      box-shadow: 0 0 10px rgba(239, 68, 68, 0.5);
    }

    &:disabled {
      opacity: 0.6;
    }
  }

  &__wave {
    display: inline-flex;
    gap: 2px;
    align-items: flex-end;
    height: 10px;

    i {
      width: 2px;
      height: 3px;
      background: #fff;
      animation: vw-wave 0.8s ease-in-out infinite;

      &:nth-child(2) {
        animation-delay: 0.15s;
      }

      &:nth-child(3) {
        animation-delay: 0.3s;
      }
    }
  }

  &__close {
    display: inline-flex;
    padding: 4px;
    font-size: 16px;
    color: #8fb0d3;
    cursor: pointer;
    background: none;
    border: 0;

    &:hover {
      color: #fff;
    }
  }

  &__body {
    display: flex;
    flex: 1;
    flex-direction: column;
    gap: 8px;
    min-height: 0;
    padding: 8px;
  }

  &__bar {
    display: flex;
    gap: 8px;
    align-items: center;
    justify-content: space-between;
  }

  &__grid {
    display: inline-flex;
    gap: 4px;
    align-items: center;
    height: 24px;
    padding: 0 10px;
    font-size: 12px;
    color: #8fb0d3;
    cursor: pointer;
    background: transparent;
    border: 1px solid rgba(64, 140, 230, 0.3);

    &.on {
      color: #fff;
      background: rgba(47, 134, 246, 0.5);
    }
  }

  &__cells {
    display: grid;
    flex: 1;
    gap: 4px;
    min-height: 0;

    &--1 {
      grid-template: 1fr / 1fr;
    }

    &--4 {
      grid-template: 1fr 1fr / 1fr 1fr;
    }
  }

  &__split {
    display: grid;
    flex: 1;
    grid-template-columns: 1fr 220px;
    gap: 8px;
    min-height: 0;
  }

  &__player {
    position: relative;
    display: grid;
    min-height: 0;
    background: #000;
  }

  &__list {
    padding: 0;
    margin: 0;
    overflow: auto;
    list-style: none;
    border: 1px solid rgba(64, 140, 230, 0.2);
    scrollbar-width: thin;

    li {
      display: flex;
      gap: 6px;
      align-items: center;
      padding: 7px 8px;
      font-size: 12px;
      color: #bcd4ee;
      cursor: pointer;
      border-bottom: 1px dashed rgba(64, 140, 230, 0.15);

      &:hover,
      &.on {
        background: rgba(47, 134, 246, 0.2);
      }

      .ch {
        padding: 0 4px;
        color: #7dd3fc;
        border: 1px solid rgba(125, 211, 252, 0.4);
      }

      em {
        margin-left: auto;
        font-style: normal;
        color: #6f93bb;
      }
    }
  }

  &__hint {
    justify-content: center;
    color: #6f93bb !important;
    cursor: default !important;

    &--err {
      color: #fca5a5 !important;
    }
  }

  &__empty {
    display: flex;
    flex: 1;
    align-items: center;
    justify-content: center;
    font-size: 13px;
    color: #56779c;
  }
}

@keyframes vw-blink {
  50% {
    opacity: 0.3;
  }
}

@keyframes vw-wave {
  0%,
  100% {
    height: 3px;
  }

  50% {
    height: 10px;
  }
}
</style>
