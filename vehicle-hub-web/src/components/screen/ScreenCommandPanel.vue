<script setup lang="ts">
import { computed, markRaw, reactive, ref, shallowRef, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'
import {
  Aim,
  Bell,
  Camera,
  Location,
  Lock,
  Odometer,
  Phone,
  RefreshRight,
  Tickets,
  Unlock,
  VideoPause,
} from '@element-plus/icons-vue'
import { commandApi } from '@/api/command'
import { usePermission } from '@/composables/usePermission'
import { videoChannelsOf } from '@/composables/useVideoChannels'
import type { Id } from '@/types/common'
import type { CommandView, DeviceCommand } from '@/types/command'
import { COMMAND_STATUS } from '@/utils/commands'

/**
 * 大屏上给车辆下发指令：常用指令做成卡片让人挑，参数给预设值（语音播报有常用话术），不用记指令名和参数 ID。
 * 会让终端失联或改变车辆状态的（复位、车门）先二次确认。也可以一键交给 AI 助手用一句话描述。
 */
type Kind =
  | 'voice'
  | 'photo'
  | 'locate'
  | 'track'
  | 'stopTrack'
  | 'callBack'
  | 'speedLimit'
  | 'lock'
  | 'unlock'
  | 'attributes'
  | 'reboot'

const props = defineProps<{ vehicleId: Id; plateNo: string }>()
const emit = defineEmits<{ close: []; askAi: [] }>()

const { t } = useI18n()
const { can } = usePermission()

const KINDS: { kind: Kind; icon: object; danger?: boolean }[] = [
  { kind: 'voice', icon: markRaw(Bell) },
  { kind: 'photo', icon: markRaw(Camera) },
  { kind: 'locate', icon: markRaw(Location) },
  { kind: 'track', icon: markRaw(Aim) },
  { kind: 'stopTrack', icon: markRaw(VideoPause) },
  { kind: 'callBack', icon: markRaw(Phone) },
  { kind: 'speedLimit', icon: markRaw(Odometer) },
  { kind: 'lock', icon: markRaw(Lock), danger: true },
  { kind: 'unlock', icon: markRaw(Unlock), danger: true },
  { kind: 'attributes', icon: markRaw(Tickets) },
  { kind: 'reboot', icon: markRaw(RefreshRight), danger: true },
]
/** 常用播报话术的键，文案在 screen.command.phrases */
const PHRASES = ['safe', 'fatigue', 'speed', 'belt', 'jam', 'call', 'route', 'phone'] as const
const INTERVALS = [5, 10, 30, 60]
const DURATIONS = [10, 30, 60, 120]
const SPEEDS = [40, 60, 80, 100, 120]
/** 808 参数：最高速度 */
const PARAM_MAX_SPEED = 0x0055
/** 808 文本标志：紧急 / 终端显示 / TTS 播读 */
const FLAG_EMERGENCY = 1
const FLAG_DISPLAY = 1 << 2
const FLAG_TTS = 1 << 3

const kind = ref<Kind>('voice')
const sending = ref(false)
const result = shallowRef<CommandView | null>(null)
/** 拍照通道：按车辆的视频通道列表（可能跳号） */
const channels = ref<number[]>([1, 2, 3, 4])
const form = reactive({
  text: '',
  tts: true,
  display: true,
  emergency: false,
  channel: 1,
  interval: 10,
  duration: 30,
  phone: '',
  monitor: false,
  speed: 80,
})

const current = computed(() => KINDS.find((k) => k.kind === kind.value)!)
const canSend = computed(() => {
  if (kind.value === 'voice') return !!form.text.trim()
  if (kind.value === 'callBack') return /^[0-9+-]{3,20}$/.test(form.phone.trim())
  return true
})

function build(): DeviceCommand {
  switch (kind.value) {
    case 'voice':
      return {
        type: 'SEND_TEXT',
        flags:
          (form.display ? FLAG_DISPLAY : 0) |
          (form.tts ? FLAG_TTS : 0) |
          (form.emergency ? FLAG_EMERGENCY : 0),
        textType: 1,
        text: form.text.trim(),
      }
    case 'photo':
      return {
        type: 'TAKE_PHOTO',
        channel: form.channel,
        count: 1,
        interval: 0,
        save: false,
        resolution: 1,
        quality: 5,
      }
    case 'locate':
      return { type: 'QUERY_LOCATION' }
    case 'track':
      return { type: 'TRACK_LOCATION', intervalSeconds: form.interval, validSeconds: form.duration * 60 }
    case 'stopTrack':
      return { type: 'TRACK_LOCATION', intervalSeconds: 0, validSeconds: 0 }
    case 'callBack':
      return { type: 'CALL_BACK', monitor: form.monitor, phone: form.phone.trim() }
    case 'speedLimit':
      return { type: 'SET_PARAMETERS', parameters: { [String(PARAM_MAX_SPEED)]: form.speed } }
    case 'lock':
      return { type: 'CONTROL_VEHICLE', lockDoor: true }
    case 'unlock':
      return { type: 'CONTROL_VEHICLE', lockDoor: false }
    case 'attributes':
      return { type: 'QUERY_ATTRIBUTES' }
    case 'reboot':
      return { type: 'CONTROL_TERMINAL', command: 4, arguments: '' }
  }
}

async function send() {
  if (current.value.danger) {
    try {
      await ElMessageBox.confirm(
        t('screen.command.confirm', {
          name: t(`screen.command.kinds.${kind.value}.name`),
          plate: props.plateNo,
        }),
        t('screen.command.confirmTitle'),
        { type: 'warning', appendTo: 'body' },
      )
    } catch {
      return
    }
  }
  sending.value = true
  result.value = null
  try {
    result.value = await commandApi.send({ vehicleId: props.vehicleId, command: build(), timeoutSeconds: 10 })
  } finally {
    sending.value = false
  }
}

function pick(k: Kind) {
  kind.value = k
  result.value = null
}

watch(
  () => props.vehicleId,
  async (id) => {
    result.value = null
    const list = (await videoChannelsOf(id)).map((c) => c.no)
    channels.value = list.length ? list : [1]
    if (!channels.value.includes(form.channel)) form.channel = channels.value[0]!
  },
  { immediate: true },
)
</script>

<template>
  <div class="cp">
    <header class="cp__head">
      <el-icon class="cp__icon"><Promotion /></el-icon>
      <b>{{ t('screen.command.title', { plate: plateNo }) }}</b>
      <button v-if="can('ai:use')" type="button" class="cp__ai" @click="emit('askAi')">
        <el-icon><MagicStick /></el-icon>
        {{ t('screen.command.askAi') }}
      </button>
      <button type="button" class="cp__close" :title="t('common.action.close')" @click="emit('close')">
        <el-icon><Close /></el-icon>
      </button>
    </header>

    <div class="cp__body">
      <ul class="cp__kinds">
        <li
          v-for="k in KINDS"
          :key="k.kind"
          :class="{ on: kind === k.kind, danger: k.danger }"
          :title="t(`screen.command.kinds.${k.kind}.desc`)"
          @click="pick(k.kind)"
        >
          <el-icon><component :is="k.icon" /></el-icon>
          <span>{{ t(`screen.command.kinds.${k.kind}.name`) }}</span>
        </li>
      </ul>

      <div class="cp__form">
        <p class="cp__desc">{{ t(`screen.command.kinds.${kind}.desc`) }}</p>

        <template v-if="kind === 'voice'">
          <div class="cp__chips">
            <button
              v-for="p in PHRASES"
              :key="p"
              type="button"
              :class="{ on: form.text === t(`screen.command.phrases.${p}`) }"
              @click="form.text = t(`screen.command.phrases.${p}`)"
            >
              {{ t(`screen.command.phrases.${p}`) }}
            </button>
          </div>
          <el-input
            v-model="form.text"
            type="textarea"
            :rows="2"
            maxlength="200"
            show-word-limit
            :placeholder="t('screen.command.textPlaceholder')"
          />
          <div class="cp__switches">
            <el-checkbox v-model="form.tts">{{ t('screen.command.tts') }}</el-checkbox>
            <el-checkbox v-model="form.display">{{ t('screen.command.display') }}</el-checkbox>
            <el-checkbox v-model="form.emergency">{{ t('screen.command.emergency') }}</el-checkbox>
          </div>
        </template>

        <template v-else-if="kind === 'photo'">
          <label class="cp__label">{{ t('screen.command.channel') }}</label>
          <div class="cp__chips">
            <button
              v-for="ch in channels"
              :key="ch"
              type="button"
              :class="{ on: form.channel === ch }"
              @click="form.channel = ch"
            >
              CH{{ ch }}
            </button>
          </div>
        </template>

        <template v-else-if="kind === 'track'">
          <label class="cp__label">{{ t('screen.command.interval') }}</label>
          <div class="cp__chips">
            <button
              v-for="s in INTERVALS"
              :key="s"
              type="button"
              :class="{ on: form.interval === s }"
              @click="form.interval = s"
            >
              {{ t('screen.command.seconds', { n: s }) }}
            </button>
          </div>
          <label class="cp__label">{{ t('screen.command.duration') }}</label>
          <div class="cp__chips">
            <button
              v-for="m in DURATIONS"
              :key="m"
              type="button"
              :class="{ on: form.duration === m }"
              @click="form.duration = m"
            >
              {{ t('screen.command.minutes', { n: m }) }}
            </button>
          </div>
        </template>

        <template v-else-if="kind === 'callBack'">
          <el-input v-model="form.phone" maxlength="20" :placeholder="t('screen.command.phonePlaceholder')" />
          <div class="cp__switches">
            <el-radio-group v-model="form.monitor">
              <el-radio :value="false">{{ t('screen.command.call') }}</el-radio>
              <el-radio :value="true">{{ t('screen.command.monitor') }}</el-radio>
            </el-radio-group>
          </div>
        </template>

        <template v-else-if="kind === 'speedLimit'">
          <label class="cp__label">{{ t('screen.command.speed') }}</label>
          <div class="cp__chips">
            <button
              v-for="s in SPEEDS"
              :key="s"
              type="button"
              :class="{ on: form.speed === s }"
              @click="form.speed = s"
            >
              {{ s }} km/h
            </button>
          </div>
        </template>

        <div class="cp__foot">
          <div v-if="result" class="cp__result">
            <el-tag size="small" effect="dark" :type="COMMAND_STATUS[result.status].type">
              {{ COMMAND_STATUS[result.status].label }}
            </el-tag>
            <span v-if="result.error" class="err">{{ result.error }}</span>
            <span v-else-if="result.status === 'SUCCESS'">{{ t('screen.command.ok') }}</span>
          </div>
          <button
            type="button"
            class="cp__send"
            :class="{ danger: current.danger }"
            :disabled="!canSend || sending"
            @click="send"
          >
            <el-icon :class="{ 'is-loading': sending }">
              <Loading v-if="sending" />
              <Promotion v-else />
            </el-icon>
            {{ sending ? t('screen.command.sending') : t('screen.command.send') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
$line: rgba(64, 140, 230, 0.35);

.cp {
  display: flex;
  flex-direction: column;
  background: rgba(5, 16, 34, 0.95);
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
      font-size: 15px;
      color: #fff;
    }
  }

  &__icon {
    color: #38bdf8;
  }

  &__ai {
    display: inline-flex;
    gap: 4px;
    align-items: center;
    height: 26px;
    padding: 0 10px;
    margin-left: auto;
    font-size: 12px;
    color: #ddd6fe;
    cursor: pointer;
    background: rgba(139, 92, 246, 0.18);
    border: 1px solid rgba(167, 139, 250, 0.5);

    &:hover {
      background: rgba(139, 92, 246, 0.4);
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
  }

  &__body {
    display: grid;
    flex: 1;
    grid-template-columns: 236px 1fr;
    min-height: 0;
  }

  &__kinds {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 6px;
    align-content: start;
    padding: 10px;
    margin: 0;
    overflow: auto;
    list-style: none;
    border-right: 1px solid rgba(64, 140, 230, 0.2);

    li {
      display: flex;
      flex-direction: column;
      gap: 4px;
      align-items: center;
      justify-content: center;
      height: 58px;
      font-size: 12px;
      color: #a9c4e4;
      cursor: pointer;
      background: rgba(30, 90, 180, 0.12);
      border: 1px solid rgba(64, 140, 230, 0.22);
      transition: all 0.2s;

      .el-icon {
        font-size: 18px;
        color: #7dd3fc;
      }

      &:hover {
        background: rgba(47, 134, 246, 0.22);
      }

      &.on {
        color: #fff;
        background: linear-gradient(180deg, rgba(47, 134, 246, 0.55), rgba(29, 95, 214, 0.35));
        border-color: #4fb3ff;
        box-shadow: 0 0 10px rgba(47, 134, 246, 0.45);

        .el-icon {
          color: #fff;
        }
      }

      &.danger .el-icon {
        color: #fbbf24;
      }
    }
  }

  &__form {
    display: flex;
    flex-direction: column;
    gap: 10px;
    min-width: 0;
    padding: 12px 14px;
    overflow: auto;
  }

  &__desc {
    margin: 0;
    font-size: 13px;
    line-height: 1.6;
    color: #8fb0d3;
  }

  &__label {
    font-size: 12px;
    color: #7f9fc4;
  }

  &__chips {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;

    button {
      padding: 4px 10px;
      font-size: 12px;
      color: #cfe6ff;
      cursor: pointer;
      background: rgba(47, 134, 246, 0.12);
      border: 1px solid rgba(79, 179, 255, 0.35);
      border-radius: 12px;

      &:hover {
        background: rgba(47, 134, 246, 0.28);
      }

      &.on {
        color: #fff;
        background: rgba(47, 134, 246, 0.6);
        border-color: #4fb3ff;
      }
    }
  }

  &__switches {
    display: flex;
    gap: 14px;
  }

  &__foot {
    display: flex;
    gap: 10px;
    align-items: center;
    margin-top: auto;
  }

  &__result {
    display: flex;
    flex: 1;
    gap: 6px;
    align-items: center;
    min-width: 0;
    font-size: 12px;
    color: #a9c4e4;

    .err {
      overflow: hidden;
      color: #fca5a5;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
  }

  &__send {
    display: inline-flex;
    gap: 6px;
    align-items: center;
    height: 32px;
    padding: 0 20px;
    margin-left: auto;
    font-size: 14px;
    color: #fff;
    cursor: pointer;
    background: linear-gradient(180deg, #2a7bf0, #1d5fd6);
    border: 1px solid #4fb3ff;
    box-shadow: 0 0 12px rgba(47, 134, 246, 0.45);

    &.danger {
      background: linear-gradient(180deg, #ea8a1a, #c96a08);
      border-color: #fbbf24;
      box-shadow: 0 0 12px rgba(245, 158, 11, 0.4);
    }

    &:disabled {
      cursor: not-allowed;
      opacity: 0.5;
    }
  }
}
</style>
