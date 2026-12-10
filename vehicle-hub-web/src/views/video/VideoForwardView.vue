<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { videoForwardApi } from '@/api/videoForward'
import { usePermission } from '@/composables/usePermission'
import { useInterval } from '@/composables/useInterval'
import { useFlvPlayer } from '@/composables/useFlvPlayer'
import { channelRange, videoChannelsOf } from '@/composables/useVideoChannels'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import VideoForwardSettings from '@/components/video/VideoForwardSettings.vue'
import type { Id } from '@/types/common'
import type { VideoChannel } from '@/types/ledger'
import type { ForwardPlay, ForwardSession } from '@/types/videoForward'
import { formatBytes, formatTime } from '@/utils/format'

/**
 * 视频转发（ZLMediaKit）：给第三方的播放地址（可以直接预览 FLV / HLS）、正在转发的流、转发设置（见 VideoForwardSettings）。
 */
const { t } = useI18n()
const { can } = usePermission()
const canView = can('video:live')
const canManage = can('setting:manage')
const tab = ref(canView ? 'urls' : 'settings')

// ======================= 播放地址 =======================

const vehicleId = ref<Id>()
const channel = ref(1)
/** 车辆的视频通道（可能跳号，如 1、2、3、5） */
const channels = shallowRef<VideoChannel[]>(channelRange(4))
const issuing = ref(false)
const play = shallowRef<ForwardPlay>()
const video = ref<HTMLVideoElement>()
const flv = useFlvPlayer(video)
const playing = ref<'flv' | 'hls' | null>(null)
const hlsError = ref('')

watch(vehicleId, async (id) => {
  play.value = undefined
  stopPreview()
  channels.value = id ? await videoChannelsOf(id) : channelRange(4)
  if (!channels.value.some((c) => c.no === channel.value)) channel.value = channels.value[0]?.no ?? 1
})

async function issue() {
  if (!vehicleId.value) return
  issuing.value = true
  stopPreview()
  try {
    play.value = await videoForwardApi.urls({ vehicleId: vehicleId.value, channel: channel.value })
  } finally {
    issuing.value = false
  }
}

const urlRows = computed(() =>
  Object.entries(play.value?.urls ?? {}).map(([format, url]) => ({ format, url })),
)

function playFlv() {
  const url = play.value?.urls.flv
  if (!url) return
  stopPreview()
  playing.value = 'flv'
  flv.play(url)
}

function playHls() {
  const url = play.value?.urls.hls
  const v = video.value
  if (!url || !v) return
  stopPreview()
  if (!v.canPlayType('application/vnd.apple.mpegurl')) {
    hlsError.value = t('videoForward.urls.hlsUnsupported')
    return
  }
  playing.value = 'hls'
  v.src = url
  void v.play().catch(() => undefined)
}

function stopPreview() {
  flv.stop()
  hlsError.value = ''
  const v = video.value
  if (v && v.src) {
    v.pause()
    v.removeAttribute('src')
    v.load()
  }
  playing.value = null
}

function copy(text: string) {
  void navigator.clipboard?.writeText(text)
  ElMessage.success(t('common.message.copied'))
}

// ======================= 当前转发 =======================

const sessions = ref<ForwardSession[]>([])

async function loadSessions() {
  if (!canView || tab.value !== 'sessions') return
  sessions.value = await videoForwardApi.sessions()
}

useInterval(() => void loadSessions(), 5000, { immediate: true })
watch(tab, () => void loadSessions())
</script>

<template>
  <div class="vh-page">
    <el-alert :title="t('videoForward.intro')" type="info" :closable="false" show-icon />
    <div class="vh-card">
      <el-tabs v-model="tab">
        <!-- 播放地址 -->
        <el-tab-pane v-if="canView" name="urls" :label="t('videoForward.tabs.urls')">
          <el-form inline @submit.prevent="issue">
            <el-form-item :label="t('videoForward.urls.vehicle')">
              <VehicleSelect v-model="vehicleId" style="width: 220px" />
            </el-form-item>
            <el-form-item :label="t('videoForward.urls.channel')">
              <el-select v-model="channel" style="width: 140px">
                <el-option
                  v-for="c in channels"
                  :key="c.no"
                  :value="c.no"
                  :label="t('video.live.channel', { n: c.no })"
                />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="issuing" :disabled="!vehicleId" @click="issue">
                {{ t('videoForward.urls.get') }}
              </el-button>
            </el-form-item>
          </el-form>

          <el-empty v-if="!play" :description="t('videoForward.urls.empty')" />
          <template v-else>
            <el-descriptions :column="2" size="small" border class="forward-meta">
              <el-descriptions-item :label="t('videoForward.urls.stream')">
                <span class="mono">{{ play.stream }}</span>
              </el-descriptions-item>
              <el-descriptions-item :label="t('videoForward.urls.expiresAt')">
                {{ formatTime(play.expiresAt) }}
              </el-descriptions-item>
            </el-descriptions>
            <el-table :data="urlRows" size="small">
              <el-table-column :label="t('videoForward.urls.format')" prop="format" width="100" />
              <el-table-column :label="t('videoForward.urls.url')">
                <template #default="{ row }">
                  <span class="mono forward-url">{{ row.url }}</span>
                </template>
              </el-table-column>
              <el-table-column :label="t('common.label.actions')" width="100">
                <template #default="{ row }">
                  <el-button link type="primary" @click="copy(row.url)">
                    {{ t('common.action.copy') }}
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
            <p class="muted">{{ t('videoForward.urls.tokenNote') }}</p>

            <h4>{{ t('videoForward.urls.preview') }}</h4>
            <div class="forward-preview">
              <el-button
                :disabled="!play.urls.flv"
                :type="playing === 'flv' ? 'primary' : ''"
                @click="playFlv"
              >
                {{ t('videoForward.urls.playFlv') }}
              </el-button>
              <el-button
                :disabled="!play.urls.hls"
                :type="playing === 'hls' ? 'primary' : ''"
                @click="playHls"
              >
                {{ t('videoForward.urls.playHls') }}
              </el-button>
              <el-button :disabled="!playing" @click="stopPreview">
                {{ t('videoForward.urls.stopPlay') }}
              </el-button>
              <span class="muted">{{ t('videoForward.urls.waiting') }}</span>
            </div>
            <el-alert v-if="hlsError" :title="hlsError" type="warning" :closable="false" />
            <el-alert
              v-if="flv.state.value === 'error'"
              :title="flv.error.value"
              type="error"
              :closable="false"
            />
            <video ref="video" class="forward-video" muted controls playsinline />
          </template>
        </el-tab-pane>

        <!-- 当前转发 -->
        <el-tab-pane v-if="canView" name="sessions" :label="t('videoForward.tabs.sessions')">
          <p class="muted">{{ t('videoForward.sessions.hint') }}</p>
          <el-table :data="sessions" size="small" :empty-text="t('videoForward.sessions.empty')">
            <el-table-column :label="t('videoForward.sessions.stream')" min-width="170">
              <template #default="{ row }">
                <span class="mono">{{ row.stream }}</span>
              </template>
            </el-table-column>
            <el-table-column :label="t('videoForward.sessions.terminal')" prop="terminalId" min-width="130" />
            <el-table-column :label="t('videoForward.sessions.channel')" prop="channel" width="70" />
            <el-table-column :label="t('videoForward.sessions.since')" min-width="160">
              <template #default="{ row }">{{ formatTime(row.since) }}</template>
            </el-table-column>
            <el-table-column :label="t('videoForward.sessions.holdUntil')" min-width="160">
              <template #default="{ row }">{{ formatTime(row.holdUntil) }}</template>
            </el-table-column>
            <el-table-column :label="t('videoForward.sessions.publishing')" width="100">
              <template #default="{ row }">
                <el-tag :type="row.publishing ? 'success' : 'info'" size="small">
                  {{ row.publishing ? t('common.state.yes') : t('common.state.no') }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('videoForward.sessions.viewers')" prop="viewers" width="90" />
            <el-table-column :label="t('videoForward.sessions.relay')" min-width="180">
              <template #default="{ row }">
                <template v-if="row.relay">
                  <span>{{ row.relay.state }}</span>
                  <span class="muted">· {{ formatBytes(row.relay.bytesOut) }}</span>
                  <div v-if="row.relay.lastError" class="muted">{{ row.relay.lastError }}</div>
                </template>
                <span v-else class="muted">-</span>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- 设置 -->
        <el-tab-pane v-if="canManage" name="settings" :label="t('videoForward.tabs.settings')">
          <VideoForwardSettings />
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<style scoped>
.forward-meta {
  margin-bottom: 12px;
}

.forward-url {
  word-break: break-all;
}

.forward-preview {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.forward-video {
  width: 100%;
  max-width: 720px;
  aspect-ratio: 16 / 9;
  margin-top: 8px;
  background: #000;
}
</style>
