<script setup lang="ts">
import { computed, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import type {
  AlarmRecording,
  AvAttributes,
  AvParameters,
  ChannelList,
  ChannelVideoParameters,
  ImageAnalysis,
  ParamValue,
  SleepWakeup,
  VideoChannel,
  WakePeriod,
} from '@/types/terminalOps'
import {
  AV_CODECS,
  bitsToMask,
  defaultStream,
  hexId,
  isRawBytes,
  maskToBits,
  OSD_BITS,
  parseParamReply,
  SAMPLE_BITS,
  SAMPLE_RATES,
  VIDEO_ALARM_BITS,
  VIDEO_PARAM_IDS,
} from '@/utils/terminalParams'
import { useTerminalOps } from './context'
import StreamSettingsForm from './StreamSettingsForm.vue'

/**
 * 视频配置（JT/T 1078）：0x9003 查音视频属性；0x0075 / 0x0076 / 0x0077 / 0x0079 / 0x007A / 0x007B / 0x007C
 * 用 0x8106 读、0x8103 写。没读到的项用标准里的常用值预填，终端不支持查询时也能直接写。
 */
const { t } = useI18n()
const ops = useTerminalOps()

const AV = 0x0075
const CHANNELS = 0x0076
const CHANNEL_VIDEO = 0x0077
const ALARM_RECORDING = 0x0079
const VIDEO_ALARM_MASK = 0x007a
const IMAGE_ANALYSIS = 0x007b
const SLEEP = 0x007c

const section = ref('attributes')
const attributes = shallowRef<AvAttributes>()
/** 从终端读到的参数 ID；没读到的是预填值 */
const fromTerminal = ref(new Set<number>())
/** 终端返回了但不符合标准结构的参数 */
const malformed = ref(new Set<number>())

const defaults = () => ({
  av: {
    live: defaultStream(),
    storage: { ...defaultStream(), resolution: 6, bitrate: 2048 },
    osd: 0b11,
    audioOutput: true,
  },
  channels: {
    channels: [1, 2, 3, 4].map((n) => ({ physical: n, logical: n, type: 0, ptz: false }) as VideoChannel),
  },
  channelVideo: { channels: [] } as ChannelVideoParameters,
  alarmRecording: { storageThreshold: 20, duration: 5, startOffset: 1 },
  videoAlarmMask: 0,
  imageAnalysis: { passengerLimit: 0, fatigueThreshold: 0 },
  sleep: {
    modes: 0,
    conditions: 0,
    days: 0,
    periods: Array.from({ length: 4 }, () => ({ enabled: false, start: '00:00', end: '00:00' })),
  },
})
const form = reactive<{
  av: AvParameters
  channels: ChannelList
  channelVideo: ChannelVideoParameters
  alarmRecording: AlarmRecording
  videoAlarmMask: number
  imageAnalysis: ImageAnalysis
  sleep: SleepWakeup
}>(defaults())

const SECTIONS = ['attributes', 'av', 'channels', 'channelVideo', 'alarm', 'sleep'] as const
/** 每个页签对应的参数 */
const SECTION_IDS: Record<(typeof SECTIONS)[number], number[]> = {
  attributes: [],
  av: [AV],
  channels: [CHANNELS],
  channelVideo: [CHANNEL_VIDEO],
  alarm: [ALARM_RECORDING, VIDEO_ALARM_MASK, IMAGE_ANALYSIS],
  sleep: [SLEEP],
}
const sectionIds = computed(() => SECTION_IDS[section.value as (typeof SECTIONS)[number]] ?? [])

/** 位掩码 ↔ 复选框 */
const bitModel = (get: () => number, set: (v: number) => void) =>
  computed({ get: () => maskToBits(get()), set: (bits: number[]) => set(bitsToMask(bits)) })
const avOsd = bitModel(
  () => form.av.osd,
  (v) => (form.av.osd = v),
)
const alarmMaskBits = bitModel(
  () => form.videoAlarmMask,
  (v) => (form.videoAlarmMask = v),
)
const sleepModes = bitModel(
  () => form.sleep.modes,
  (v) => (form.sleep.modes = v),
)
const sleepConditions = bitModel(
  () => form.sleep.conditions,
  (v) => (form.sleep.conditions = v),
)
const sleepDays = bitModel(
  () => form.sleep.days,
  (v) => (form.sleep.days = v),
)

const channelCounts = computed(() =>
  [0, 1, 2].map((type) => form.channels.channels.filter((c) => c.type === type).length),
)

async function queryAttributes() {
  const record = await ops.send({ type: 'QUERY_AV_ATTRIBUTES' })
  if (record?.status === 'SUCCESS' && record.replyBody)
    attributes.value = JSON.parse(record.replyBody) as AvAttributes
}

function apply(id: number, value: ParamValue) {
  if (isRawBytes(value) || typeof value === 'string') {
    malformed.value = new Set([...malformed.value, id])
    return
  }
  switch (id) {
    case AV:
      form.av = value as AvParameters
      break
    case CHANNELS:
      form.channels = value as ChannelList
      break
    case CHANNEL_VIDEO:
      form.channelVideo = value as ChannelVideoParameters
      break
    case ALARM_RECORDING:
      form.alarmRecording = value as AlarmRecording
      break
    case VIDEO_ALARM_MASK:
      form.videoAlarmMask = value as number
      break
    case IMAGE_ANALYSIS:
      form.imageAnalysis = value as ImageAnalysis
      break
    case SLEEP: {
      const s = value as SleepWakeup
      // 终端只回了有效时段时补齐 4 个，表单固定显示 4 行
      const periods = [...s.periods]
      while (periods.length < 4) periods.push({ enabled: false, start: '00:00', end: '00:00' })
      form.sleep = { ...s, periods }
      break
    }
  }
  fromTerminal.value = new Set([...fromTerminal.value, id])
}

async function read(ids: number[]) {
  const record = await ops.send({ type: 'QUERY_PARAMETERS', ids })
  if (record?.status !== 'SUCCESS') return
  const values = parseParamReply(record.replyBody)
  malformed.value = new Set([...malformed.value].filter((id) => !ids.includes(id)))
  Object.entries(values).forEach(([id, v]) => apply(Number(id), v))
  const missing = ids.filter((id) => !(id in values))
  if (missing.length)
    ElMessage.info(t('terminalOps.video.notSupported', { ids: missing.map(hexId).join(', ') }))
  else ElMessage.success(t('terminalOps.params.readDone', { n: ids.length }))
}

function valueOf(id: number): ParamValue {
  switch (id) {
    case AV:
      return form.av
    case CHANNELS:
      return form.channels
    case CHANNEL_VIDEO:
      return form.channelVideo
    case ALARM_RECORDING:
      return form.alarmRecording
    case VIDEO_ALARM_MASK:
      return form.videoAlarmMask
    case IMAGE_ANALYSIS:
      return form.imageAnalysis
    default:
      return { ...form.sleep, periods: form.sleep.periods }
  }
}

async function write(ids: number[]) {
  try {
    await ElMessageBox.confirm(
      t('terminalOps.video.confirmWrite', {
        names: [...new Set(ids.map(sectionOf))]
          .map((name) => t(`terminalOps.video.tab.${name}`))
          .join(t('terminalOps.params.separator')),
      }),
      t('terminalOps.params.confirmTitle'),
      {
        type: 'info',
        confirmButtonText: t('terminalOps.params.write'),
        cancelButtonText: t('common.action.cancel'),
      },
    )
  } catch {
    return
  }
  const parameters = Object.fromEntries(ids.map((id) => [String(id), valueOf(id)]))
  const record = await ops.send({ type: 'SET_PARAMETERS', parameters })
  if (record?.status === 'SUCCESS') {
    ids.forEach((id) => fromTerminal.value.add(id))
    ElMessage.success(t('terminalOps.params.saved'))
  }
}

const sectionOf = (id: number) =>
  (Object.entries(SECTION_IDS).find(([, list]) => list.includes(id))?.[0] ??
    'av') as (typeof SECTIONS)[number]

function addChannel() {
  const used = form.channels.channels
  const next = Math.max(0, ...used.map((c) => c.physical)) + 1
  used.push({ physical: next, logical: next, type: 0, ptz: false })
}

function addChannelVideo() {
  const used = new Set(form.channelVideo.channels.map((c) => c.channel))
  const channel = form.channels.channels.map((c) => c.logical).find((n) => !used.has(n)) ?? used.size + 1
  form.channelVideo.channels.push({
    channel,
    live: { ...form.av.live },
    storage: { ...form.av.storage },
    osd: form.av.osd,
  })
}

function setPeriod(p: WakePeriod, range: [string, string] | null) {
  if (range) [p.start, p.end] = range
}

const sourceTag = (ids: number[]) =>
  ids.every((id) => fromTerminal.value.has(id))
    ? { type: 'success' as const, text: t('terminalOps.video.fromTerminal') }
    : { type: 'info' as const, text: t('terminalOps.video.presetValues') }
</script>

<template>
  <div class="ops-video">
    <div class="ops-toolbar">
      <div class="ops-toolbar__left">
        <el-button
          type="primary"
          plain
          :disabled="!ops.online.value"
          :loading="ops.sending.value"
          @click="read(VIDEO_PARAM_IDS)"
        >
          <el-icon><Download /></el-icon>
          {{ t('terminalOps.video.readAll') }}
        </el-button>
        <span class="muted ops-toolbar__meta">{{ t('terminalOps.video.tip') }}</span>
      </div>
    </div>

    <el-tabs v-model="section" tab-position="left" class="ops-video__tabs">
      <el-tab-pane v-for="s in SECTIONS" :key="s" :name="s" :label="t(`terminalOps.video.tab.${s}`)">
        <div v-if="s !== 'attributes'" class="ops-section__head">
          <div>
            <span class="ops-section__title">{{ t(`terminalOps.video.tab.${s}`) }}</span>
            <span class="muted mono ops-section__ids">{{ SECTION_IDS[s].map(hexId).join(' / ') }}</span>
            <el-tag :type="sourceTag(SECTION_IDS[s]).type" size="small" effect="plain">
              {{ sourceTag(SECTION_IDS[s]).text }}
            </el-tag>
          </div>
          <div>
            <el-button
              size="small"
              :disabled="!ops.online.value || ops.sending.value"
              @click="read(sectionIds)"
            >
              {{ t('terminalOps.video.read') }}
            </el-button>
            <el-button
              size="small"
              type="primary"
              :disabled="!ops.online.value || ops.sending.value"
              @click="write(sectionIds)"
            >
              {{ t('terminalOps.params.write') }}
            </el-button>
          </div>
        </div>
        <el-alert
          v-if="SECTION_IDS[s].some((id) => malformed.has(id))"
          type="warning"
          :closable="false"
          show-icon
          :title="t('terminalOps.video.malformed')"
          class="ops-section__alert"
        />

        <!-- 0x9003 音视频属性 -->
        <template v-if="s === 'attributes'">
          <div class="ops-section__head">
            <div>
              <span class="ops-section__title">{{ t('terminalOps.video.tab.attributes') }}</span>
              <span class="muted mono ops-section__ids">0x9003 → 0x1003</span>
            </div>
            <el-button
              size="small"
              type="primary"
              :disabled="!ops.online.value"
              :loading="ops.sending.value"
              @click="queryAttributes"
            >
              {{ t('terminalOps.video.queryAttributes') }}
            </el-button>
          </div>
          <el-descriptions v-if="attributes" :column="2" border size="small">
            <el-descriptions-item :label="t('terminalOps.video.attr.videoCodec')">
              {{ AV_CODECS[attributes.videoCodec] ?? attributes.videoCodec }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('terminalOps.video.attr.audioCodec')">
              {{ AV_CODECS[attributes.audioCodec] ?? attributes.audioCodec }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('terminalOps.video.attr.maxVideoChannels')">
              {{ attributes.maxVideoChannels }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('terminalOps.video.attr.maxAudioChannels')">
              {{ attributes.maxAudioChannels }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('terminalOps.video.attr.sampleRate')">
              {{ SAMPLE_RATES[attributes.sampleRate] ?? attributes.sampleRate }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('terminalOps.video.attr.sampleBits')">
              {{ SAMPLE_BITS[attributes.sampleBits] ?? attributes.sampleBits }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('terminalOps.video.attr.audioChannels')">
              {{ attributes.audioChannels }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('terminalOps.video.attr.audioFrameLength')">
              {{ attributes.audioFrameLength }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('terminalOps.video.attr.audioOutput')">
              <el-tag :type="attributes.audioOutput ? 'success' : 'info'" size="small">
                {{ attributes.audioOutput ? t('common.state.yes') : t('common.state.no') }}
              </el-tag>
            </el-descriptions-item>
          </el-descriptions>
          <el-empty v-else :description="t('terminalOps.video.attributesEmpty')" :image-size="72" />
        </template>

        <!-- 0x0075 音视频参数 -->
        <template v-else-if="s === 'av'">
          <div class="ops-video__streams">
            <StreamSettingsForm v-model="form.av.live" :title="t('terminalOps.video.live')" />
            <StreamSettingsForm v-model="form.av.storage" :title="t('terminalOps.video.storage')" />
          </div>
          <el-form label-width="120px" class="ops-video__extra" @submit.prevent>
            <el-form-item :label="t('terminalOps.video.osd')">
              <el-checkbox-group v-model="avOsd">
                <el-checkbox v-for="b in OSD_BITS" :key="b" :value="b">
                  {{ t(`terminalOps.video.osdBit.${b}`) }}
                </el-checkbox>
              </el-checkbox-group>
            </el-form-item>
            <el-form-item :label="t('terminalOps.video.audioOutput')">
              <el-switch v-model="form.av.audioOutput" />
            </el-form-item>
          </el-form>
        </template>

        <!-- 0x0076 通道列表 -->
        <template v-else-if="s === 'channels'">
          <p class="muted ops-section__desc">
            {{
              t('terminalOps.video.channelsHelp', {
                av: channelCounts[0],
                audio: channelCounts[1],
                video: channelCounts[2],
              })
            }}
          </p>
          <el-table :data="form.channels.channels" size="small">
            <el-table-column :label="t('terminalOps.video.physical')" width="130">
              <template #default="{ row }">
                <el-input-number
                  v-model="row.physical"
                  :min="1"
                  :max="255"
                  size="small"
                  controls-position="right"
                />
              </template>
            </el-table-column>
            <el-table-column :label="t('terminalOps.video.logical')" width="130">
              <template #default="{ row }">
                <el-input-number
                  v-model="row.logical"
                  :min="1"
                  :max="255"
                  size="small"
                  controls-position="right"
                />
              </template>
            </el-table-column>
            <el-table-column :label="t('terminalOps.video.channelType')" min-width="140">
              <template #default="{ row }">
                <el-select v-model="row.type" size="small">
                  <el-option
                    v-for="ty in [0, 1, 2]"
                    :key="ty"
                    :label="t(`terminalOps.video.type.${ty}`)"
                    :value="ty"
                  />
                </el-select>
              </template>
            </el-table-column>
            <el-table-column :label="t('terminalOps.video.ptz')" width="90" align="center">
              <template #default="{ row }">
                <el-switch v-model="row.ptz" size="small" :disabled="row.type === 1" />
              </template>
            </el-table-column>
            <el-table-column width="60" align="center">
              <template #default="{ $index }">
                <el-button link type="danger" @click="form.channels.channels.splice($index, 1)">
                  <el-icon><Delete /></el-icon>
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-button link type="primary" class="ops-section__add" @click="addChannel">
            <el-icon><Plus /></el-icon>
            {{ t('terminalOps.video.addChannel') }}
          </el-button>
        </template>

        <!-- 0x0077 单独通道参数 -->
        <template v-else-if="s === 'channelVideo'">
          <p class="muted ops-section__desc">{{ t('terminalOps.video.channelVideoHelp') }}</p>
          <div v-for="(c, i) in form.channelVideo.channels" :key="i" class="ops-video__channel">
            <div class="ops-video__channel-head">
              <span>
                {{ t('terminalOps.video.logical') }}
                <el-input-number
                  v-model="c.channel"
                  :min="1"
                  :max="255"
                  size="small"
                  controls-position="right"
                />
              </span>
              <el-button link type="danger" @click="form.channelVideo.channels.splice(i, 1)">
                <el-icon><Delete /></el-icon>
                {{ t('common.action.delete') }}
              </el-button>
            </div>
            <div class="ops-video__streams">
              <StreamSettingsForm v-model="c.live" :title="t('terminalOps.video.live')" />
              <StreamSettingsForm v-model="c.storage" :title="t('terminalOps.video.storage')" />
            </div>
            <div class="ops-video__osd">
              <span class="muted">{{ t('terminalOps.video.osd') }}</span>
              <el-checkbox-group
                :model-value="maskToBits(c.osd)"
                size="small"
                @update:model-value="(v) => (c.osd = bitsToMask(v as number[]))"
              >
                <el-checkbox v-for="b in OSD_BITS" :key="b" :value="b">
                  {{ t(`terminalOps.video.osdBit.${b}`) }}
                </el-checkbox>
              </el-checkbox-group>
            </div>
          </div>
          <el-empty
            v-if="!form.channelVideo.channels.length"
            :description="t('terminalOps.video.channelVideoEmpty')"
            :image-size="64"
          />
          <el-button
            link
            type="primary"
            class="ops-section__add"
            :disabled="form.channelVideo.channels.length >= 12"
            @click="addChannelVideo"
          >
            <el-icon><Plus /></el-icon>
            {{ t('terminalOps.video.addChannelVideo') }}
          </el-button>
        </template>

        <!-- 0x0079 / 0x007A / 0x007B -->
        <template v-else-if="s === 'alarm'">
          <el-form label-width="190px" class="ops-video__extra" @submit.prevent>
            <h4 class="ops-section__sub">
              {{ t('terminalOps.videoParam.alarmRecording') }}
              <span class="mono muted">0x0079</span>
            </h4>
            <el-form-item :label="t('terminalOps.video.storageThreshold')">
              <el-input-number
                v-model="form.alarmRecording.storageThreshold"
                :min="1"
                :max="99"
                controls-position="right"
              />
              <span class="ops-section__unit">{{ t('terminalOps.unit.percent') }}</span>
            </el-form-item>
            <el-form-item :label="t('terminalOps.video.recordDuration')">
              <el-input-number
                v-model="form.alarmRecording.duration"
                :min="0"
                :max="255"
                controls-position="right"
              />
              <span class="ops-section__unit">{{ t('terminalOps.unit.min') }}</span>
            </el-form-item>
            <el-form-item :label="t('terminalOps.video.startOffset')">
              <el-input-number
                v-model="form.alarmRecording.startOffset"
                :min="0"
                :max="255"
                controls-position="right"
              />
              <span class="ops-section__unit">{{ t('terminalOps.unit.min') }}</span>
            </el-form-item>

            <h4 class="ops-section__sub">
              {{ t('terminalOps.videoParam.videoAlarmMask') }}
              <span class="mono muted">0x007A</span>
            </h4>
            <el-form-item :label="t('terminalOps.video.maskedAlarms')">
              <el-checkbox-group v-model="alarmMaskBits">
                <el-checkbox v-for="b in VIDEO_ALARM_BITS" :key="b" :value="b">
                  {{ t(`terminalOps.video.alarmBit.${b}`) }}
                </el-checkbox>
              </el-checkbox-group>
            </el-form-item>

            <h4 class="ops-section__sub">
              {{ t('terminalOps.videoParam.imageAnalysis') }}
              <span class="mono muted">0x007B</span>
            </h4>
            <el-form-item :label="t('terminalOps.video.passengerLimit')">
              <el-input-number
                v-model="form.imageAnalysis.passengerLimit"
                :min="0"
                :max="255"
                controls-position="right"
              />
            </el-form-item>
            <el-form-item :label="t('terminalOps.video.fatigueThreshold')">
              <el-input-number
                v-model="form.imageAnalysis.fatigueThreshold"
                :min="0"
                :max="255"
                controls-position="right"
              />
            </el-form-item>
          </el-form>
        </template>

        <!-- 0x007C 休眠唤醒 -->
        <template v-else-if="s === 'sleep'">
          <el-form label-width="150px" class="ops-video__extra" @submit.prevent>
            <el-form-item :label="t('terminalOps.video.wakeModes')">
              <el-checkbox-group v-model="sleepModes">
                <el-checkbox v-for="b in [0, 1, 2]" :key="b" :value="b">
                  {{ t(`terminalOps.video.wakeMode.${b}`) }}
                </el-checkbox>
              </el-checkbox-group>
            </el-form-item>
            <el-form-item v-if="sleepModes.includes(0)" :label="t('terminalOps.video.wakeConditions')">
              <el-checkbox-group v-model="sleepConditions">
                <el-checkbox v-for="b in [0, 1, 2]" :key="b" :value="b">
                  {{ t(`terminalOps.video.wakeCondition.${b}`) }}
                </el-checkbox>
              </el-checkbox-group>
            </el-form-item>
            <template v-if="sleepModes.includes(1)">
              <el-form-item :label="t('terminalOps.video.wakeDays')">
                <el-checkbox-group v-model="sleepDays">
                  <el-checkbox-button v-for="b in [0, 1, 2, 3, 4, 5, 6]" :key="b" :value="b">
                    {{ t(`terminalOps.video.weekday.${b}`) }}
                  </el-checkbox-button>
                </el-checkbox-group>
              </el-form-item>
              <el-form-item
                v-for="(p, i) in form.sleep.periods"
                :key="i"
                :label="t('terminalOps.video.period', { n: i + 1 })"
              >
                <el-switch v-model="p.enabled" class="ops-video__period-switch" />
                <el-time-picker
                  :model-value="[p.start, p.end]"
                  is-range
                  format="HH:mm"
                  value-format="HH:mm"
                  :disabled="!p.enabled"
                  :start-placeholder="t('terminalOps.video.wakeAt')"
                  :end-placeholder="t('terminalOps.video.sleepAt')"
                  @update:model-value="(v: [string, string] | null) => setPeriod(p, v)"
                />
              </el-form-item>
            </template>
          </el-form>
        </template>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped lang="scss">
.ops-video {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: 100%;

  &__tabs {
    flex: 1;
    min-height: 0;

    :deep(.el-tabs__content) {
      height: 100%;
      padding: 0 4px 0 16px;
      overflow: auto;
    }
  }

  &__streams {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
  }

  &__extra {
    margin-top: 14px;
  }

  &__channel {
    margin-bottom: 12px;
    padding: 12px;
    border: 1px solid var(--vh-border);
    border-radius: 6px;
  }

  &__channel-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 10px;

    .el-input-number {
      width: 100px;
      margin-left: 8px;
    }
  }

  &__osd {
    display: flex;
    flex-wrap: wrap;
    gap: 4px 12px;
    align-items: center;
    margin-top: 8px;
  }

  &__period-switch {
    margin-right: 12px;
  }
}
</style>
