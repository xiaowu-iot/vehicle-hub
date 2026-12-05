<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import L from 'leaflet'
import { ElMessage } from 'element-plus'
import { alarmApi } from '@/api/alarm'
import { aiApi } from '@/api/ai'
import { usePermission } from '@/composables/usePermission'
import type { Id } from '@/types/common'
import type { AlarmDetail, AlarmHandleForm } from '@/types/alarm'
import type { AlarmReview } from '@/types/ai'
import { ALARM_SOURCES, HANDLE_STATUS, levelOf } from '@/utils/alarm'
import { formatBytes, formatDuration, formatTime } from '@/utils/format'
import AuthVideo from '@/components/common/AuthVideo.vue'
import AuthImage from '@/components/common/AuthImage.vue'
import BaseMap from '@/components/map/BaseMap.vue'
import type { MapContext } from '@/components/map/context'
import AlarmPlaybackDialog from './AlarmPlaybackDialog.vue'

/** 报警详情：基本信息、附件（图片 / 视频）、AI 复核结论、报警前后轨迹、处置记录和处置表单 */
const props = defineProps<{ alarmId: Id | null }>()
const emit = defineEmits<{ handled: [] }>()
const visible = defineModel<boolean>({ default: false })

const { can } = usePermission()
const { t } = useI18n()
const router = useRouter()
const playbackVisible = ref(false)
const detail = shallowRef<AlarmDetail>()
const review = shallowRef<AlarmReview | null>(null)
const loading = ref(false)
const reviewing = ref(false)
const saving = ref(false)
const form = reactive<AlarmHandleForm>({ result: 'RESOLVED', remark: '', confirmToTerminal: false })

const alarm = computed(() => detail.value?.alarm)
const images = computed(
  () => detail.value?.attachments.filter((a) => /\.(jpe?g|png|bmp|gif)$/i.test(a.fileName)) ?? [],
)
const videos = computed(
  () => detail.value?.attachments.filter((a) => /\.(mp4|h264|264|avi)$/i.test(a.fileName)) ?? [],
)
const others = computed(
  () => detail.value?.attachments.filter((a) => !images.value.includes(a) && !videos.value.includes(a)) ?? [],
)

/** 轨迹回放：报警开始前 5 分钟到结束后 5 分钟 */
function openTrack() {
  const a = alarm.value
  if (!a?.vehicleId) return
  const end = a.endedAt ?? a.lastAt ?? a.startedAt
  visible.value = false
  void router.push({
    name: 'track',
    query: {
      vehicleId: a.vehicleId,
      start: dayjs(a.startedAt).subtract(5, 'minute').toISOString(),
      end: dayjs(end).add(5, 'minute').toISOString(),
    },
  })
}

/** 附件 url 是 /api/v1/... 的完整路径，AuthImage / fetchBlob 要相对 /api/v1 的部分 */
const apiPath = (url: string) => url.replace(/^.*?\/api\/v1/, '')

async function load(id: Id) {
  loading.value = true
  review.value = null
  try {
    detail.value = await alarmApi.get(id)
    const key = detail.value.alarm.alarmKey
    if (key && can('ai:use')) review.value = await aiApi.review(key).catch(() => null)
  } finally {
    loading.value = false
  }
}

async function rerunReview() {
  const key = alarm.value?.alarmKey
  if (!key) return
  reviewing.value = true
  try {
    review.value = await aiApi.rerunReview(key)
  } finally {
    reviewing.value = false
  }
}

async function handle() {
  if (!alarm.value) return
  saving.value = true
  try {
    const r = await alarmApi.handle(alarm.value.id, form)
    ElMessage.success(
      r.confirmNote ? t('alarm.drawer.handledNote', { note: r.confirmNote }) : t('alarm.drawer.handled'),
    )
    emit('handled')
    await load(alarm.value.id)
  } finally {
    saving.value = false
  }
}

function drawTrack(ctx: MapContext) {
  const d = detail.value
  if (!d) return
  const group = L.featureGroup().addTo(ctx.map)
  const lls = d.track.map((p) => ctx.toLatLng(p))
  if (lls.length > 1) L.polyline(lls, { color: '#1f6feb', weight: 4 }).addTo(group)
  const a = d.alarm
  if (a.startLng != null && a.startLat != null) {
    L.circleMarker(ctx.toLatLng({ lng: a.startLng, lat: a.startLat }), {
      radius: 8,
      color: '#fff',
      weight: 2,
      fillColor: '#dc2626',
      fillOpacity: 1,
    })
      .bindTooltip(t('alarm.drawer.alarmPosition'))
      .addTo(group)
  }
  if (group.getLayers().length) ctx.map.fitBounds(group.getBounds(), { padding: [30, 30], maxZoom: 16 })
}

watch(
  () => [visible.value, props.alarmId] as const,
  ([v, id]) => {
    if (v && id) {
      Object.assign(form, { result: 'RESOLVED', remark: '', confirmToTerminal: false })
      void load(id)
    }
  },
  { immediate: true },
)
</script>

<template>
  <el-drawer v-model="visible" :title="t('alarm.drawer.title')" size="720px" destroy-on-close>
    <div v-loading="loading" class="alarm-detail">
      <template v-if="alarm">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item :label="t('alarm.drawer.type')">
            <el-tag :type="levelOf(alarm.level).type" size="small" effect="dark">
              {{ alarm.levelName || levelOf(alarm.level).label }}
            </el-tag>
            {{ alarm.typeName }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.drawer.source')">
            {{ ALARM_SOURCES[alarm.source] }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.drawer.vehicle')">
            {{ alarm.plateNo ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.drawer.terminal')">
            <span class="mono">{{ alarm.terminalId }}</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.drawer.start')">
            {{ formatTime(alarm.startedAt) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.drawer.end')">
            {{ alarm.active ? t('alarm.list.active') : formatTime(alarm.endedAt) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.drawer.duration')">
            {{ formatDuration(alarm.durationSeconds) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.drawer.maxSpeed')">
            {{ alarm.maxSpeed ?? '—' }} km/h
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.drawer.handleStatus')">
            <el-tag :type="HANDLE_STATUS[alarm.handleStatus].type" size="small">
              {{ HANDLE_STATUS[alarm.handleStatus].label }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.drawer.hits')">{{ alarm.hits }}</el-descriptions-item>
          <el-descriptions-item v-if="alarm.detail" :label="t('alarm.drawer.detail')" :span="2">
            {{ alarm.detail }}
          </el-descriptions-item>
        </el-descriptions>

        <div class="alarm-detail__replay">
          <el-tooltip v-if="can(['video:playback'])" :content="t('alarmPlayback.videoTip')" placement="top">
            <el-button type="primary" plain @click="playbackVisible = true">
              <el-icon><VideoPlay /></el-icon>
              {{ t('alarmPlayback.videoButton') }}
            </el-button>
          </el-tooltip>
          <el-tooltip
            v-if="alarm.vehicleId && can('track:view')"
            :content="t('alarmPlayback.trackTip')"
            placement="top"
          >
            <el-button plain @click="openTrack">
              <el-icon><Guide /></el-icon>
              {{ t('alarmPlayback.trackButton') }}
            </el-button>
          </el-tooltip>
        </div>

        <section v-if="detail!.attachments.length" class="alarm-detail__section">
          <h4>{{ t('alarm.drawer.attachments', { n: detail!.attachments.length }) }}</h4>
          <div class="attachments">
            <AuthImage v-for="a in images" :key="a.id" :src="apiPath(a.url)" class="attachments__img" />
          </div>
          <div v-for="a in videos" :key="a.id" class="attachments__video">
            <AuthVideo :src="apiPath(a.url)" :name="a.fileName" />
          </div>
          <div v-for="a in others" :key="a.id" class="muted">
            {{ a.fileName }} · {{ formatBytes(a.size) }}
          </div>
        </section>

        <section v-if="alarm.alarmKey && can('ai:use')" class="alarm-detail__section">
          <h4>
            {{ t('alarm.review.title') }}
            <el-button size="small" :loading="reviewing" @click="rerunReview">
              {{ review ? t('alarm.review.rerun') : t('alarm.review.run') }}
            </el-button>
          </h4>
          <el-alert
            v-if="review?.status === 'DONE'"
            :type="
              review.verdict === 'REAL' ? 'error' : review.verdict === 'FALSE_ALARM' ? 'success' : 'info'
            "
            :closable="false"
            show-icon
          >
            <template #title>
              {{
                review.verdict === 'REAL'
                  ? t('alarm.review.real')
                  : review.verdict === 'FALSE_ALARM'
                    ? t('alarm.review.falseAlarm')
                    : t('alarm.review.unknown')
              }}
              <span v-if="review.confidence != null">
                {{ t('alarm.review.confidence', { n: Math.round(review.confidence * 100) }) }}
              </span>
              <span v-if="review.autoMarked">{{ t('alarm.review.autoArchived') }}</span>
            </template>
            <div>{{ review.reason }}</div>
            <div class="muted">{{ review.model }} · {{ formatTime(review.reviewedAt) }}</div>
          </el-alert>
          <el-alert
            v-else-if="review"
            type="warning"
            :closable="false"
            :title="
              review.error ||
              (review.status === 'SKIPPED' ? t('alarm.review.skippedDetail') : t('alarm.review.failed'))
            "
          />
          <div v-else class="muted">{{ t('alarm.review.empty') }}</div>
        </section>

        <section v-if="detail!.track.length || alarm.startLng != null" class="alarm-detail__section">
          <h4>{{ t('alarm.drawer.trackSection') }}</h4>
          <div class="alarm-detail__map"><BaseMap @ready="drawTrack" /></div>
        </section>

        <section class="alarm-detail__section">
          <h4>{{ t('alarm.drawer.handles') }}</h4>
          <el-timeline v-if="detail!.handles.length">
            <el-timeline-item v-for="h in detail!.handles" :key="h.id" :timestamp="formatTime(h.handledAt)">
              <b>{{ h.operatorName }}</b>
              {{ t('alarm.drawer.markedAs', { result: HANDLE_STATUS[h.result].label }) }}
              <span v-if="h.remark">{{ t('alarm.drawer.remarkSep') }}{{ h.remark }}</span>
              <div v-if="h.confirmNote" class="muted">{{ h.confirmNote }}</div>
            </el-timeline-item>
          </el-timeline>
          <div v-else class="muted">{{ t('alarm.drawer.none') }}</div>
        </section>

        <section v-if="can('alarm:handle')" class="alarm-detail__section">
          <h4>{{ t('alarm.drawer.handle') }}</h4>
          <el-form label-width="80px">
            <el-form-item :label="t('alarm.result.label')">
              <el-radio-group v-model="form.result">
                <el-radio value="RESOLVED">{{ t('alarm.result.RESOLVED') }}</el-radio>
                <el-radio value="CONFIRMED">{{ t('alarm.drawer.confirmAlarm') }}</el-radio>
                <el-radio value="FALSE_ALARM">{{ t('alarm.result.FALSE_ALARM') }}</el-radio>
                <el-radio value="IGNORED">{{ t('alarm.result.IGNORED') }}</el-radio>
              </el-radio-group>
            </el-form-item>
            <el-form-item :label="t('alarm.handle.remark')">
              <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="500" />
            </el-form-item>
            <el-form-item v-if="alarm.source === 'TERMINAL'" label=" ">
              <el-checkbox v-model="form.confirmToTerminal">
                {{ t('alarm.drawer.confirmToTerminal') }}
              </el-checkbox>
            </el-form-item>
            <el-form-item label=" ">
              <el-button type="primary" :loading="saving" @click="handle">
                {{ t('alarm.handle.submit') }}
              </el-button>
            </el-form-item>
          </el-form>
        </section>
      </template>
    </div>
    <AlarmPlaybackDialog v-model="playbackVisible" :alarm="alarm ?? null" />
  </el-drawer>
</template>

<style scoped lang="scss">
.alarm-detail {
  min-height: 200px;

  &__replay {
    display: flex;
    gap: 8px;
    margin-top: 12px;
  }

  &__section {
    margin-top: 18px;

    h4 {
      display: flex;
      gap: 10px;
      align-items: center;
      margin: 0 0 10px;
      font-size: 14px;
    }
  }

  &__map {
    height: 260px;
    overflow: hidden;
    border: 1px solid var(--vh-border);
    border-radius: 4px;
  }
}

.attachments {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;

  &__img {
    height: 130px;
    border-radius: 4px;
  }

  &__video {
    display: flex;
    flex-direction: column;
    gap: 4px;
    margin-top: 8px;
  }
}
</style>
