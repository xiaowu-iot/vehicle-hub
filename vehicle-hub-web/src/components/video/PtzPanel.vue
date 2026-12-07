<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { gbChannelApi } from '@/api/gb28181'
import type { Id } from '@/types/common'
import type { PtzAction } from '@/types/gb28181'

/**
 * 国标通道的云台面板：按住方向、变倍、聚焦、光圈按钮时发动作，松开（或鼠标移出）时发停止。
 * 动作请求还没回来就松开了也照样发停止，设备按顺序执行，不会一直转下去。
 */
const props = defineProps<{ channelId: Id; title?: string }>()

const { t } = useI18n()
const speed = ref(128)
const active = ref<PtzAction | null>(null)
let failedShown = false

const DIRECTIONS: (PtzAction | null)[] = [
  'UP_LEFT',
  'UP',
  'UP_RIGHT',
  'LEFT',
  null,
  'RIGHT',
  'DOWN_LEFT',
  'DOWN',
  'DOWN_RIGHT',
]
const ARROWS: Record<string, string> = {
  UP_LEFT: '↖',
  UP: '↑',
  UP_RIGHT: '↗',
  LEFT: '←',
  RIGHT: '→',
  DOWN_LEFT: '↙',
  DOWN: '↓',
  DOWN_RIGHT: '↘',
}
const LENS: { minus: PtzAction; plus: PtzAction; label: string }[] = [
  { minus: 'ZOOM_OUT', plus: 'ZOOM_IN', label: 'video.ptz.zoom' },
  { minus: 'FOCUS_NEAR', plus: 'FOCUS_FAR', label: 'video.ptz.focus' },
  { minus: 'IRIS_CLOSE', plus: 'IRIS_OPEN', label: 'video.ptz.iris' },
]

function send(action: PtzAction) {
  gbChannelApi.ptz(props.channelId, action, speed.value).catch((e: Error) => {
    // 按住不放会连续失败，只提示一次
    if (!failedShown) {
      failedShown = true
      ElMessage.error(t('video.ptz.failed', { reason: e.message }))
      setTimeout(() => (failedShown = false), 3000)
    }
  })
}

function press(action: PtzAction) {
  active.value = action
  send(action)
}

function release() {
  if (!active.value) return
  active.value = null
  send('STOP')
}

onBeforeUnmount(release)
</script>

<template>
  <div class="ptz">
    <div class="ptz__head">
      <span class="ellipsis">{{ title ?? t('video.ptz.title') }}</span>
    </div>
    <div class="ptz__pad">
      <template v-for="(d, i) in DIRECTIONS" :key="i">
        <button
          v-if="d"
          type="button"
          class="ptz__btn"
          :class="{ active: active === d }"
          :title="t(`video.ptz.action.${d}`)"
          @mousedown.prevent="press(d)"
          @mouseup="release"
          @mouseleave="release"
          @touchstart.prevent="press(d)"
          @touchend="release"
        >
          {{ ARROWS[d] }}
        </button>
        <span v-else class="ptz__center">
          <el-icon><Aim /></el-icon>
        </span>
      </template>
    </div>
    <div v-for="l in LENS" :key="l.label" class="ptz__lens">
      <button
        type="button"
        class="ptz__btn small"
        :class="{ active: active === l.minus }"
        :title="t(`video.ptz.action.${l.minus}`)"
        @mousedown.prevent="press(l.minus)"
        @mouseup="release"
        @mouseleave="release"
        @touchstart.prevent="press(l.minus)"
        @touchend="release"
      >
        −
      </button>
      <span class="ptz__label">{{ t(l.label) }}</span>
      <button
        type="button"
        class="ptz__btn small"
        :class="{ active: active === l.plus }"
        :title="t(`video.ptz.action.${l.plus}`)"
        @mousedown.prevent="press(l.plus)"
        @mouseup="release"
        @mouseleave="release"
        @touchstart.prevent="press(l.plus)"
        @touchend="release"
      >
        +
      </button>
    </div>
    <div class="ptz__speed">
      <span class="ptz__label">{{ t('video.ptz.speed') }}</span>
      <el-slider v-model="speed" :min="1" :max="255" size="small" />
    </div>
  </div>
</template>

<style scoped lang="scss">
.ptz {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 8px;
  background: var(--el-fill-color-lighter);
  border: 1px solid var(--vh-border);
  border-radius: 6px;

  &__head {
    font-size: 12px;
    font-weight: 600;
    color: var(--el-text-color-primary);
  }

  &__pad {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 4px;
  }

  &__btn {
    height: 30px;
    font-size: 15px;
    color: var(--el-text-color-regular);
    cursor: pointer;
    user-select: none;
    background: var(--el-bg-color);
    border: 1px solid var(--vh-border);
    border-radius: 4px;

    &:hover {
      color: var(--el-color-primary);
      border-color: var(--el-color-primary-light-5);
    }

    &.active {
      color: #fff;
      background: var(--el-color-primary);
      border-color: var(--el-color-primary);
    }

    &.small {
      width: 30px;
      height: 26px;
    }
  }

  &__center {
    display: flex;
    align-items: center;
    justify-content: center;
    color: var(--el-text-color-secondary);
  }

  &__lens {
    display: flex;
    align-items: center;
    justify-content: space-between;
  }

  &__label {
    font-size: 12px;
    color: var(--el-text-color-secondary);
  }

  &__speed {
    display: flex;
    gap: 8px;
    align-items: center;

    .el-slider {
      flex: 1;
    }
  }
}
</style>
