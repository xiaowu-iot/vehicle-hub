<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { videoApi } from '@/api/video'
import { gbVideoApi } from '@/api/gb28181'
import { useFlvPlayer } from '@/composables/useFlvPlayer'
import type { CellSource, GbCellSource, PlayView, StreamType } from '@/types/video'
import { wsUrl } from '@/utils/url'

/**
 * 一个视频格子：负责一路流的完整生命周期——请求拉流（终端第一次被看时平台下发 0x9101）、
 * 播放、切码流、关流。关闭和卸载时都会通知后端，最后一个人走了后端就下发 0x9102 关流。
 * 国标通道直接播 ZLMediaKit 的地址：打开时 ZLMediaKit 回调平台发 INVITE，关掉播放器后它通知平台，宽限期后 BYE。
 */
const props = defineProps<{ source: CellSource | null; active?: boolean }>()
const emit = defineEmits<{ close: []; select: [] }>()

const { t } = useI18n()
const video = ref<HTMLVideoElement>()
const player = useFlvPlayer(video)
const view = ref<PlayView>()
const streamType = ref<StreamType>('SUB')
const requesting = ref(false)

async function start(source: CellSource) {
  await release()
  if (source.mode === 'playback') {
    if (!source.playView) return
    view.value = source.playView
    player.play(liveUrl(source.playView), source.playView.audioUrl)
    return
  }
  if (source.gb) {
    await startGb(source, source.gb)
    return
  }
  requesting.value = true
  try {
    const v = await videoApi.live({
      vehicleId: source.vehicleId,
      terminalId: source.vehicleId ? undefined : source.terminalId,
      channel: source.channel,
      streamType: streamType.value,
      audio: true,
    })
    // 等待期间已经换了别的车或关掉了
    if (props.source?.key !== source.key) {
      void videoApi.stop(v.streamId)
      return
    }
    view.value = v
    player.play(liveUrl(v), v.audioUrl)
  } catch {
    player.state.value = 'error'
    player.error.value = t('video.cell.pullFailed')
  } finally {
    requesting.value = false
  }
}

/** 有 WS-FLV 就用它：多画面时 HTTP-FLV 会被浏览器的每主机连接上限卡住排队 */
function liveUrl(v: PlayView): string {
  return v.wsUrl ? wsUrl(v.wsUrl) : v.url
}

async function startGb(source: CellSource, gb: GbCellSource) {
  requesting.value = true
  try {
    const v = await gbVideoApi.play(gb.deviceId, gb.channelId)
    if (props.source?.key !== source.key) return
    player.play(v.url)
  } catch {
    player.state.value = 'error'
    player.error.value = t('video.cell.pullFailed')
  } finally {
    requesting.value = false
  }
}

async function release() {
  player.stop()
  const v = view.value
  view.value = undefined
  if (v) await videoApi.stop(v.streamId).catch(() => undefined)
}

async function switchStream() {
  if (!props.source || props.source.mode !== 'live' || props.source.gb) return
  streamType.value = streamType.value === 'SUB' ? 'MAIN' : 'SUB'
  ElMessage.info(
    t('video.cell.switched', {
      type: streamType.value === 'MAIN' ? t('video.cell.main') : t('video.cell.sub'),
    }),
  )
  await start(props.source)
}

function fullscreen() {
  void video.value?.parentElement?.requestFullscreen()
}

function snapshot() {
  const v = video.value
  if (!v || !v.videoWidth) return
  const canvas = document.createElement('canvas')
  canvas.width = v.videoWidth
  canvas.height = v.videoHeight
  canvas.getContext('2d')!.drawImage(v, 0, 0)
  const a = document.createElement('a')
  a.href = canvas.toDataURL('image/jpeg', 0.92)
  a.download = `${props.source?.title ?? 'snapshot'}-${Date.now()}.jpg`
  a.click()
}

async function close() {
  await release()
  emit('close')
}

watch(
  () => props.source?.key,
  () => {
    if (props.source) void start(props.source)
    else void release()
  },
  { immediate: true },
)

onBeforeUnmount(() => void release())
defineExpose({ view, release })
</script>

<template>
  <div class="cell" :class="{ active }" @click="emit('select')">
    <video ref="video" class="cell__video" muted playsinline />
    <div v-if="!source" class="cell__empty">
      <el-icon :size="28"><VideoCamera /></el-icon>
      <span>{{ t('video.cell.empty') }}</span>
    </div>
    <template v-else>
      <div class="cell__head">
        <span class="ellipsis">{{ source.title }}</span>
        <el-tag v-if="source.mode === 'playback'" size="small" type="warning" effect="dark">
          {{ t('video.cell.playback') }}
        </el-tag>
        <el-tag v-else-if="source.gb" size="small" type="warning" effect="dark" class="cell__stream">
          {{ t('video.cell.gb28181') }}
        </el-tag>
        <el-tooltip v-else :content="t('video.cell.switchStreamTip')" placement="bottom">
          <el-tag
            size="small"
            effect="dark"
            :type="streamType === 'MAIN' ? 'success' : 'primary'"
            class="cell__stream"
            @click.stop="switchStream"
          >
            {{ streamType === 'MAIN' ? t('video.cell.mainStream') : t('video.cell.subStream') }}
            <el-icon class="cell__stream-icon"><Switch /></el-icon>
          </el-tag>
        </el-tooltip>
      </div>
      <div v-if="requesting || player.state.value === 'loading'" class="cell__status">
        <el-icon class="is-loading"><Loading /></el-icon>
        <span>{{ requesting ? t('video.cell.requesting') : t('video.cell.waiting') }}</span>
      </div>
      <div v-else-if="player.state.value === 'error'" class="cell__status error">
        <span>{{ player.error.value }}</span>
        <el-button size="small" @click.stop="start(source)">{{ t('video.cell.retry') }}</el-button>
      </div>
      <div class="cell__bar" @click.stop>
        <el-button
          text
          size="small"
          :title="player.muted.value ? t('video.cell.unmute') : t('video.cell.mute')"
          @click="player.setMuted(!player.muted.value)"
        >
          <el-icon>
            <Mute v-if="player.muted.value" />
            <Microphone v-else />
          </el-icon>
        </el-button>
        <el-button
          v-if="source.mode === 'live' && !source.gb"
          text
          size="small"
          :title="t('video.cell.switchStream')"
          @click="switchStream"
        >
          <el-icon><Switch /></el-icon>
        </el-button>
        <el-button text size="small" :title="t('video.cell.snapshot')" @click="snapshot">
          <el-icon><Camera /></el-icon>
        </el-button>
        <el-button text size="small" :title="t('video.cell.fullscreen')" @click="fullscreen">
          <el-icon><FullScreen /></el-icon>
        </el-button>
        <el-button text size="small" :title="t('video.cell.close')" @click="close">
          <el-icon><Close /></el-icon>
        </el-button>
      </div>
    </template>
  </div>
</template>

<style scoped lang="scss">
.cell {
  position: relative;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  color: #e5e7eb;
  background: #0b0d10;
  border: 2px solid transparent;
  border-radius: 4px;

  &.active {
    border-color: var(--el-color-primary);
  }

  &__video {
    width: 100%;
    height: 100%;
    object-fit: contain;
    background: #000;
  }

  &__empty,
  &__status {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    gap: 8px;
    align-items: center;
    justify-content: center;
    font-size: 13px;
    color: #9ca3af;
  }

  &__status.error {
    color: #fca5a5;
  }

  &__head {
    position: absolute;
    top: 0;
    right: 0;
    left: 0;
    display: flex;
    gap: 6px;
    align-items: center;
    padding: 4px 8px;
    font-size: 12.5px;
    background: linear-gradient(rgba(0, 0, 0, 0.6), transparent);
  }

  &__bar {
    position: absolute;
    right: 0;
    bottom: 0;
    left: 0;
    display: flex;
    justify-content: flex-end;
    padding: 2px 4px;
    background: linear-gradient(transparent, rgba(0, 0, 0, 0.6));
    opacity: 0;
    transition: opacity 0.15s;

    .el-button {
      margin: 0;
      color: #e5e7eb;
    }
  }

  &:hover &__bar {
    opacity: 1;
  }

  &__stream {
    flex: none;
    cursor: pointer;
  }

  &__stream-icon {
    margin-left: 2px;
    vertical-align: -2px;
  }
}
</style>
