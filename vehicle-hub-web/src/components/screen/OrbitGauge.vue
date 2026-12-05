<script setup lang="ts">
import { computed } from 'vue'
import CountUp from './CountUp.vue'

/**
 * 轨道仪表：270° 刻度环按比例逐格点亮（颜色从青到绿渐变），外圈虚线和内圈弧线反向旋转，中间雷达扫描。
 * 纯 SVG + CSS 动画，不占 JS。
 */
const props = withDefaults(defineProps<{ value: number; label: string; segments?: number }>(), {
  segments: 54,
})

const START = -225
const SWEEP = 270

const lit = computed(() => Math.round((Math.min(100, Math.max(0, props.value)) / 100) * props.segments))

/** 每格的角度和颜色（青 #22d3ee → 绿 #4ade80） */
const ticks = computed(() =>
  Array.from({ length: props.segments }, (_, i) => {
    const t = i / (props.segments - 1)
    const r = Math.round(0x22 + (0x4a - 0x22) * t)
    const g = Math.round(0xd3 + (0xde - 0xd3) * t)
    const b = Math.round(0xee + (0x80 - 0xee) * t)
    return { angle: START + (SWEEP * i) / (props.segments - 1), color: `rgb(${r},${g},${b})` }
  }),
)
</script>

<template>
  <div class="og">
    <svg viewBox="0 0 200 200" class="og__svg">
      <defs>
        <radialGradient id="og-glow" cx="50%" cy="50%" r="50%">
          <stop offset="0%" stop-color="rgba(34,211,238,0.28)" />
          <stop offset="100%" stop-color="rgba(34,211,238,0)" />
        </radialGradient>
        <linearGradient id="og-sweep" x1="0" y1="0" x2="1" y2="0">
          <stop offset="0%" stop-color="rgba(34,211,238,0)" />
          <stop offset="100%" stop-color="rgba(34,211,238,0.45)" />
        </linearGradient>
      </defs>
      <circle cx="100" cy="100" r="96" class="og__outer" />
      <circle cx="100" cy="100" r="60" fill="url(#og-glow)" />
      <g class="og__sweep">
        <path d="M100 100 L160 100 A60 60 0 0 0 142.4 57.6 Z" fill="url(#og-sweep)" />
      </g>
      <g>
        <line
          v-for="(tk, i) in ticks"
          :key="i"
          x1="100"
          y1="13"
          x2="100"
          y2="25"
          :transform="`rotate(${tk.angle + 90} 100 100)`"
          :stroke="i < lit ? tk.color : 'rgba(120,170,230,0.16)'"
          :style="{ transitionDelay: `${i * 12}ms` }"
          class="og__tick"
          :class="{ 'og__tick--head': i === lit - 1 }"
        />
      </g>
      <circle cx="100" cy="100" r="72" class="og__inner" />
      <circle cx="100" cy="100" r="66" class="og__dots" />
    </svg>
    <div class="og__center">
      <b>
        <CountUp :value="value" :decimals="1" />
        <small>%</small>
      </b>
      <span>{{ label }}</span>
    </div>
  </div>
</template>

<style scoped lang="scss">
.og {
  position: relative;
  width: 100%;
  height: 100%;
  aspect-ratio: 1;

  &__svg {
    width: 100%;
    height: 100%;
    overflow: visible;
  }

  &__outer {
    fill: none;
    stroke: rgba(79, 179, 255, 0.45);
    stroke-dasharray: 2 7;
    stroke-width: 1.5;
    transform-origin: 100px 100px;
    animation: og-spin 30s linear infinite;
  }

  &__inner {
    fill: none;
    stroke: #38bdf8;
    stroke-dasharray: 56 170;
    stroke-linecap: round;
    stroke-width: 2;
    filter: drop-shadow(0 0 4px #38bdf8);
    transform-origin: 100px 100px;
    animation: og-spin 9s linear infinite reverse;
  }

  &__dots {
    fill: none;
    stroke: rgba(120, 170, 230, 0.35);
    stroke-dasharray: 1 5;
    stroke-width: 1;
  }

  &__sweep {
    transform-origin: 100px 100px;
    animation: og-spin 4s linear infinite;
  }

  &__tick {
    stroke-linecap: round;
    stroke-width: 4;
    transition: stroke 0.4s;

    &--head {
      animation: og-blink 1.2s ease-in-out infinite;
    }
  }

  &__center {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    pointer-events: none;

    b {
      font-size: 34px;
      font-weight: 700;
      color: #eaf4ff;
      text-shadow: 0 0 12px rgba(34, 211, 238, 0.7);

      small {
        margin-left: 2px;
        font-size: 14px;
        color: #7dd3fc;
      }
    }

    span {
      margin-top: 2px;
      font-size: 12px;
      color: #7f9fc4;
      letter-spacing: 2px;
    }
  }
}

@keyframes og-spin {
  to {
    transform: rotate(360deg);
  }
}

@keyframes og-blink {
  50% {
    opacity: 0.3;
  }
}
</style>
