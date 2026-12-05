<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { StreamSettings } from '@/types/terminalOps'
import { ENCODING_MODES, RESOLUTION_NAMES, RESOLUTIONS } from '@/utils/terminalParams'

/** 一路码流的编码设置（实时流 / 存储流） */
defineProps<{ title: string }>()
const model = defineModel<StreamSettings>({ required: true })
const { t } = useI18n()
</script>

<template>
  <div class="stream-form">
    <div class="stream-form__title">{{ title }}</div>
    <el-form label-width="96px" size="small" @submit.prevent>
      <el-form-item :label="t('terminalOps.video.encodingMode')">
        <el-select v-model="model.encodingMode">
          <el-option
            v-for="m in ENCODING_MODES"
            :key="m"
            :label="t(`terminalOps.video.encoding.${m}`)"
            :value="m"
          />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('terminalOps.video.resolution')">
        <el-select v-model="model.resolution">
          <el-option v-for="r in RESOLUTIONS" :key="r" :label="RESOLUTION_NAMES[r]" :value="r" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('terminalOps.video.frameRate')">
        <el-input-number v-model="model.frameRate" :min="1" :max="120" controls-position="right" />
        <span class="stream-form__unit">{{ t('terminalOps.unit.fps') }}</span>
      </el-form-item>
      <el-form-item :label="t('terminalOps.video.bitrate')">
        <el-input-number
          v-model="model.bitrate"
          :min="1"
          :max="1000000"
          :step="128"
          controls-position="right"
        />
        <span class="stream-form__unit">{{ t('terminalOps.unit.kbps') }}</span>
      </el-form-item>
      <el-form-item :label="t('terminalOps.video.keyFrameInterval')">
        <el-input-number v-model="model.keyFrameInterval" :min="1" :max="1000" controls-position="right" />
        <span class="stream-form__unit">{{ t('terminalOps.unit.frames') }}</span>
      </el-form-item>
    </el-form>
  </div>
</template>

<style scoped lang="scss">
.stream-form {
  flex: 1;
  min-width: 260px;
  padding: 12px 14px 2px;
  background: var(--el-fill-color-lighter);
  border: 1px solid var(--vh-border);
  border-radius: 6px;

  &__title {
    margin-bottom: 10px;
    font-weight: 600;
  }

  &__unit {
    margin-left: 6px;
    color: var(--el-text-color-secondary);
    font-size: 12px;
  }

  .el-select,
  .el-input-number {
    width: 130px;
  }
}
</style>
