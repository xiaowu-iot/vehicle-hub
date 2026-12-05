<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import type { ScreenBriefing } from '@/types/screen'

/**
 * AI 播报字幕条：显示最近一次播报的全文（长了自动滚动），来源（AI / 模板）和时间，可以立即再播一次。
 */
defineProps<{ briefing: ScreenBriefing | null; loading: boolean; speaking: boolean }>()
const emit = defineEmits<{ refresh: [] }>()
const { t } = useI18n()
</script>

<template>
  <div class="bb">
    <div class="bb__badge" :class="{ 'bb__badge--on': speaking }">
      <span class="bb__wave">
        <i />
        <i />
        <i />
        <i />
      </span>
      {{ t('screen.briefing.title') }}
    </div>
    <div class="bb__text">
      <span v-if="loading && !briefing" class="bb__muted">{{ t('screen.briefing.generating') }}</span>
      <span v-else-if="!briefing" class="bb__muted">{{ t('screen.briefing.empty') }}</span>
      <div v-else class="bb__track" :class="{ 'bb__track--scroll': briefing.text.length > 60 }">
        <span>{{ briefing.text }}</span>
        <span v-if="briefing.text.length > 60" aria-hidden="true">{{ briefing.text }}</span>
      </div>
    </div>
    <div class="bb__meta">
      <template v-if="briefing">
        <em :class="briefing.ai ? 'ai' : ''">
          {{ briefing.ai ? t('screen.briefing.byAi') : t('screen.briefing.byTemplate') }}
        </em>
        <span>{{ dayjs(briefing.generatedAt).format('HH:mm') }}</span>
      </template>
      <button type="button" class="bb__btn" :disabled="loading" @click="emit('refresh')">
        <el-icon :class="{ 'is-loading': loading }">
          <Refresh v-if="!loading" />
          <Loading v-else />
        </el-icon>
        {{ t('screen.briefing.now') }}
      </button>
    </div>
  </div>
</template>

<style scoped lang="scss">
.bb {
  display: flex;
  gap: 14px;
  align-items: center;
  height: 46px;
  padding: 0 14px 0 0;
  background: linear-gradient(90deg, rgba(8, 26, 54, 0.94), rgba(8, 26, 54, 0.82));
  border: 1px solid rgba(64, 140, 230, 0.35);
  box-shadow: 0 0 18px rgba(20, 90, 200, 0.25);
  backdrop-filter: blur(4px);

  &__badge {
    display: flex;
    flex: none;
    gap: 8px;
    align-items: center;
    height: 100%;
    padding: 0 16px;
    font-size: 15px;
    font-weight: 600;
    color: #fff;
    background: linear-gradient(90deg, #1d5fd6, #2f86f6);
  }

  &__wave {
    display: inline-flex;
    gap: 2px;
    align-items: flex-end;
    height: 14px;

    i {
      width: 3px;
      height: 4px;
      background: #cfe6ff;
      border-radius: 1px;
    }
  }

  &__badge--on &__wave i {
    animation: bb-wave 0.9s ease-in-out infinite;

    &:nth-child(2) {
      animation-delay: 0.15s;
    }

    &:nth-child(3) {
      animation-delay: 0.3s;
    }

    &:nth-child(4) {
      animation-delay: 0.45s;
    }
  }

  &__text {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    font-size: 15px;
    color: #dcecff;
    white-space: nowrap;
  }

  &__track {
    display: inline-flex;
    gap: 80px;

    &--scroll {
      animation: bb-marquee 40s linear infinite;
    }
  }

  &__muted {
    color: #6f93bb;
  }

  &__meta {
    display: flex;
    flex: none;
    gap: 10px;
    align-items: center;
    font-size: 12px;
    color: #7fa3cc;

    em {
      padding: 1px 6px;
      font-style: normal;
      border: 1px solid rgba(127, 163, 204, 0.4);
      border-radius: 2px;

      &.ai {
        color: #7cc4ff;
        border-color: rgba(124, 196, 255, 0.5);
      }
    }
  }

  &__btn {
    display: inline-flex;
    gap: 4px;
    align-items: center;
    height: 26px;
    padding: 0 10px;
    font-size: 12px;
    color: #cfe6ff;
    cursor: pointer;
    background: rgba(47, 134, 246, 0.18);
    border: 1px solid rgba(47, 134, 246, 0.5);

    &:hover:not(:disabled) {
      background: rgba(47, 134, 246, 0.32);
    }

    &:disabled {
      cursor: default;
      opacity: 0.6;
    }
  }
}

@keyframes bb-wave {
  0%,
  100% {
    height: 4px;
  }

  50% {
    height: 14px;
  }
}

@keyframes bb-marquee {
  from {
    transform: translateX(0);
  }

  to {
    transform: translateX(-50%);
  }
}
</style>
