<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { UploadFile } from 'element-plus'
import type { AreaKind, CommandType, DeviceCommand } from '@/types/command'
import {
  COMMANDS,
  commandMeta,
  fileToBase64,
  hexToBase64,
  parseParamId,
  PHOTO_RESOLUTIONS,
  RECORDER_COMMANDS,
  TERMINAL_CONTROLS,
  TEXT_FLAGS,
} from '@/utils/commands'
import { ALARM_BITS } from '@/utils/jt808'

/**
 * 指令表单：字段随指令类型变化。父组件调 `build()` 拿到可直接提交的指令 JSON，
 * 输入不合法时抛出带说明文字的 Error（已按当前语言翻译）。
 */
const { t } = useI18n()
const props = defineProps<{ types?: CommandType[]; hideTypeSelect?: boolean }>()
const type = defineModel<CommandType>('type', { default: 'QUERY_LOCATION' })

const options = computed(() =>
  props.types ? COMMANDS.filter((c) => props.types!.includes(c.type)) : COMMANDS,
)
const meta = computed(() => commandMeta(type.value))

const f = reactive({
  intervalSeconds: 10,
  validSeconds: 300,
  textFlags: [2, 3] as number[],
  textType: 1,
  text: '',
  paramIds: '',
  params: [{ id: '', value: '' }] as { id: string; value: string }[],
  controlCommand: 4,
  controlArgs: '',
  lockDoor: true,
  monitor: false,
  phone: '',
  alarmSerialNo: 0,
  alarmBits: [] as number[],
  channel: 1,
  count: 1,
  interval: 0,
  save: false,
  resolution: 2,
  quality: 5,
  recorderCommand: 0x02,
  recorderPayload: '',
  upgradeType: 0,
  makerId: '',
  version: '',
  areaKind: 'POLYGON' as AreaKind,
  areaIds: '',
})
const firmware = ref<File>()

function onFirmware(file: UploadFile) {
  firmware.value = file.raw
}

function sum(bits: number[]): number {
  // 用乘法而不是位运算：第 31 位按位或会变成负数
  return bits.reduce((acc, bit) => acc + 2 ** bit, 0)
}

async function build(): Promise<DeviceCommand> {
  switch (type.value) {
    case 'QUERY_LOCATION':
    case 'QUERY_ATTRIBUTES':
    case 'QUERY_AV_ATTRIBUTES':
      return { type: type.value }
    case 'TRACK_LOCATION':
      return { type: 'TRACK_LOCATION', intervalSeconds: f.intervalSeconds, validSeconds: f.validSeconds }
    case 'SEND_TEXT':
      if (!f.text.trim()) throw new Error(t('command.error.textRequired'))
      return { type: 'SEND_TEXT', flags: sum(f.textFlags), textType: f.textType, text: f.text.trim() }
    case 'QUERY_PARAMETERS':
      return {
        type: 'QUERY_PARAMETERS',
        ids: f.paramIds
          .split(/[,，\s]+/) // i18n-ignore
          .filter(Boolean)
          .map(parseParamId),
      }
    case 'SET_PARAMETERS': {
      const parameters: Record<string, string | number> = {}
      for (const p of f.params) {
        if (!p.id.trim()) continue
        const v = p.value.trim()
        parameters[String(parseParamId(p.id))] = v !== '' && /^-?\d+$/.test(v) ? Number(v) : v
      }
      if (!Object.keys(parameters).length) throw new Error(t('command.error.paramRequired'))
      return { type: 'SET_PARAMETERS', parameters }
    }
    case 'CONTROL_TERMINAL':
      return { type: 'CONTROL_TERMINAL', command: f.controlCommand, arguments: f.controlArgs.trim() }
    case 'CONTROL_VEHICLE':
      return { type: 'CONTROL_VEHICLE', lockDoor: f.lockDoor }
    case 'CALL_BACK':
      if (!f.phone.trim()) throw new Error(t('command.error.phoneRequired'))
      return { type: 'CALL_BACK', monitor: f.monitor, phone: f.phone.trim() }
    case 'CONFIRM_ALARM':
      return { type: 'CONFIRM_ALARM', alarmSerialNo: f.alarmSerialNo, alarmTypes: sum(f.alarmBits) }
    case 'TAKE_PHOTO':
      return {
        type: 'TAKE_PHOTO',
        channel: f.channel,
        count: f.count,
        interval: f.interval,
        save: f.save,
        resolution: f.resolution,
        quality: f.quality,
      }
    case 'COLLECT_RECORDER':
      return {
        type: 'COLLECT_RECORDER',
        command: f.recorderCommand,
        payload: f.recorderPayload.trim() ? hexToBase64(f.recorderPayload) : '',
      }
    case 'UPGRADE':
      if (!firmware.value) throw new Error(t('command.error.firmwareRequired'))
      if (firmware.value.size > 8 * 1024 * 1024) throw new Error(t('command.error.firmwareTooLarge'))
      return {
        type: 'UPGRADE',
        upgradeType: f.upgradeType,
        makerId: f.makerId.trim(),
        version: f.version.trim(),
        firmware: await fileToBase64(firmware.value),
      }
    case 'DELETE_AREAS':
      return {
        type: 'DELETE_AREAS',
        kind: f.areaKind,
        areaIds: f.areaIds
          .split(/[,，\s]+/) // i18n-ignore
          .filter(Boolean)
          .map(Number),
      }
    case 'SET_AREAS':
      throw new Error(t('command.error.areasElsewhere'))
  }
}

defineExpose({ build })
</script>

<template>
  <el-form label-width="110px" class="command-form">
    <el-form-item v-if="!hideTypeSelect" :label="t('command.form.type')">
      <el-select v-model="type" filterable style="width: 100%">
        <el-option
          v-for="c in options"
          :key="c.type"
          :label="`${c.label} (${c.messageId})`"
          :value="c.type"
        />
      </el-select>
    </el-form-item>
    <el-form-item v-if="meta" label=" ">
      <span class="muted">{{ meta.description }}</span>
    </el-form-item>

    <template v-if="type === 'TRACK_LOCATION'">
      <el-form-item :label="t('command.form.intervalSeconds')">
        <el-input-number v-model="f.intervalSeconds" :min="0" :max="3600" />
      </el-form-item>
      <el-form-item :label="t('command.form.validSeconds')">
        <el-input-number v-model="f.validSeconds" :min="0" :max="86400" />
      </el-form-item>
    </template>

    <template v-else-if="type === 'SEND_TEXT'">
      <el-form-item :label="t('command.form.textFlags')">
        <el-checkbox-group v-model="f.textFlags">
          <el-checkbox v-for="flag in TEXT_FLAGS" :key="flag.bit" :value="flag.bit">
            {{ flag.label }}
          </el-checkbox>
        </el-checkbox-group>
      </el-form-item>
      <el-form-item :label="t('command.form.textType')">
        <el-radio-group v-model="f.textType">
          <el-radio :value="1">{{ t('command.form.textNotice') }}</el-radio>
          <el-radio :value="2">{{ t('command.form.textService') }}</el-radio>
        </el-radio-group>
        <span class="muted hint">{{ t('command.form.textTypeHint') }}</span>
      </el-form-item>
      <el-form-item :label="t('command.form.content')">
        <el-input
          v-model="f.text"
          type="textarea"
          :rows="3"
          maxlength="200"
          show-word-limit
          :placeholder="t('command.form.contentPlaceholder')"
        />
      </el-form-item>
    </template>

    <template v-else-if="type === 'QUERY_PARAMETERS'">
      <el-form-item :label="t('command.form.paramId')">
        <el-input v-model="f.paramIds" :placeholder="t('command.form.paramIdsPlaceholder')" />
      </el-form-item>
    </template>

    <template v-else-if="type === 'SET_PARAMETERS'">
      <el-form-item v-for="(p, i) in f.params" :key="i" :label="i === 0 ? t('command.form.param') : ''">
        <div class="kv">
          <el-input v-model="p.id" :placeholder="t('command.form.paramIdPlaceholder')" />
          <el-input v-model="p.value" :placeholder="t('command.form.value')" />
          <el-button text type="danger" :disabled="f.params.length === 1" @click="f.params.splice(i, 1)">
            <el-icon><Delete /></el-icon>
          </el-button>
        </div>
      </el-form-item>
      <el-form-item label=" ">
        <el-button text type="primary" @click="f.params.push({ id: '', value: '' })">
          <el-icon><Plus /></el-icon>
          {{ t('command.form.addParam') }}
        </el-button>
      </el-form-item>
    </template>

    <template v-else-if="type === 'CONTROL_TERMINAL'">
      <el-form-item :label="t('command.form.controlCommand')">
        <el-select v-model="f.controlCommand">
          <el-option v-for="c in TERMINAL_CONTROLS" :key="c.value" :label="c.label" :value="c.value" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="f.controlCommand <= 2" :label="t('command.form.controlArgs')">
        <el-input v-model="f.controlArgs" :placeholder="t('command.form.controlArgsPlaceholder')" />
      </el-form-item>
    </template>

    <el-form-item v-else-if="type === 'CONTROL_VEHICLE'" :label="t('command.form.operation')">
      <el-radio-group v-model="f.lockDoor">
        <el-radio :value="true">{{ t('command.form.lockDoor') }}</el-radio>
        <el-radio :value="false">{{ t('command.form.unlockDoor') }}</el-radio>
      </el-radio-group>
    </el-form-item>

    <template v-else-if="type === 'CALL_BACK'">
      <el-form-item :label="t('command.form.callMode')">
        <el-radio-group v-model="f.monitor">
          <el-radio :value="false">{{ t('command.form.callNormal') }}</el-radio>
          <el-radio :value="true">{{ t('command.form.callMonitor') }}</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item :label="t('command.form.phone')">
        <el-input v-model="f.phone" maxlength="20" />
      </el-form-item>
    </template>

    <template v-else-if="type === 'CONFIRM_ALARM'">
      <el-form-item :label="t('command.form.alarmSerialNo')">
        <el-input-number v-model="f.alarmSerialNo" :min="0" :max="65535" />
        <span class="muted hint">{{ t('command.form.alarmSerialNoHint') }}</span>
      </el-form-item>
      <el-form-item :label="t('command.form.alarmTypes')">
        <el-select v-model="f.alarmBits" multiple collapse-tags collapse-tags-tooltip style="width: 100%">
          <el-option v-for="(name, bit) in ALARM_BITS" :key="bit" :label="name" :value="Number(bit)" />
        </el-select>
      </el-form-item>
    </template>

    <template v-else-if="type === 'TAKE_PHOTO'">
      <el-form-item :label="t('command.form.channel')">
        <el-input-number v-model="f.channel" :min="1" :max="64" />
      </el-form-item>
      <el-form-item :label="t('command.form.count')">
        <el-input-number v-model="f.count" :min="1" :max="100" />
        <span class="muted hint">{{ t('command.form.interval') }}</span>
        <el-input-number v-model="f.interval" :min="0" :max="3600" />
        <span class="muted hint">{{ t('command.form.secondUnit') }}</span>
      </el-form-item>
      <el-form-item :label="t('command.form.resolution')">
        <el-select v-model="f.resolution">
          <el-option v-for="r in PHOTO_RESOLUTIONS" :key="r.value" :label="r.label" :value="r.value" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('command.form.quality')">
        <el-slider v-model="f.quality" :min="1" :max="10" show-stops style="width: 240px" />
        <span class="muted hint">{{ t('command.form.qualityHint') }}</span>
      </el-form-item>
      <el-form-item :label="t('command.form.saveMode')">
        <el-radio-group v-model="f.save">
          <el-radio :value="false">{{ t('command.form.uploadNow') }}</el-radio>
          <el-radio :value="true">{{ t('command.form.saveOnTerminal') }}</el-radio>
        </el-radio-group>
      </el-form-item>
    </template>

    <template v-else-if="type === 'COLLECT_RECORDER'">
      <el-form-item :label="t('command.form.recorderCommand')">
        <el-select v-model="f.recorderCommand" filterable>
          <el-option v-for="c in RECORDER_COMMANDS" :key="c.value" :label="c.label" :value="c.value" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('command.form.recorderPayload')">
        <el-input
          v-model="f.recorderPayload"
          :placeholder="t('command.form.recorderPayloadPlaceholder')"
          class="mono"
        />
      </el-form-item>
    </template>

    <template v-else-if="type === 'UPGRADE'">
      <el-form-item :label="t('command.form.upgradeType')">
        <el-radio-group v-model="f.upgradeType">
          <el-radio :value="0">{{ t('command.form.upgradeTerminal') }}</el-radio>
          <el-radio :value="12">{{ t('command.form.upgradeIcReader') }}</el-radio>
          <el-radio :value="52">{{ t('command.form.upgradeBeidou') }}</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item :label="t('command.form.makerId')">
        <el-input v-model="f.makerId" maxlength="11" />
      </el-form-item>
      <el-form-item :label="t('command.form.version')">
        <el-input v-model="f.version" maxlength="32" />
      </el-form-item>
      <el-form-item :label="t('command.form.firmware')">
        <el-upload :auto-upload="false" :limit="1" :on-change="onFirmware">
          <el-button>
            <el-icon><Upload /></el-icon>
            {{ t('command.form.chooseFile') }}
          </el-button>
        </el-upload>
      </el-form-item>
    </template>

    <template v-else-if="type === 'DELETE_AREAS'">
      <el-form-item :label="t('command.form.areaKind')">
        <el-select v-model="f.areaKind">
          <el-option :label="t('command.form.areaCircle')" value="CIRCLE" />
          <el-option :label="t('command.form.areaRectangle')" value="RECTANGLE" />
          <el-option :label="t('command.form.areaPolygon')" value="POLYGON" />
          <el-option :label="t('command.form.areaRoute')" value="ROUTE" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('command.form.areaIds')">
        <el-input v-model="f.areaIds" :placeholder="t('command.form.areaIdsPlaceholder')" />
      </el-form-item>
    </template>
  </el-form>
</template>

<style scoped>
.kv {
  display: flex;
  gap: 8px;
  width: 100%;
}

.hint {
  margin: 0 8px;
  font-size: 12px;
}
</style>
