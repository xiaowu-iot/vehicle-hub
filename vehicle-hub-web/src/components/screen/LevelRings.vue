<script setup lang="ts">
import { computed } from 'vue'
import CountUp from './CountUp.vue'

/**
 * 同心环：每个级别一圈，弧长按占比（最多 300°），数据变化时弧线平滑伸缩；外圈刻度慢转，中间是总数。
 */
const props = defineProps<{
  items: { key: string | number; label: string; value: number; color: string }[]
  centerLabel: string
}>()

const RADII = [82, 68, 54, 40]
const MAX_DEG = 300

const total = computed(() => props.items.reduce((s, i) => s + i.value, 0))
const rings = computed(() =>
  props.items.slice(0, RADII.length).map((it, idx) => {
    const r = RADII[idx]!
    const c = 2 * Math.PI * r
    const share = total.value ? it.value / total.value : 0
    const len = (c * MAX_DEG * share) / 360
    return { ...it, r, c, dash: `${len} ${c}`, track: `${(c * MAX_DEG) / 360} ${c}` }
  }),
)
</script>

<template>
  <div class="lr">
    <svg viewBox="0 0 200 200" class="lr__svg">
      <circle cx="100" cy="100" r="95" class="lr__scale" />
      <g transform="rotate(-240 100 100)">
        <template v-for="ring in rings" :key="ring.key">
          <circle cx="100" cy="100" :r="ring.r" class="lr__track" :stroke-dasharray="ring.track" />
          <circle
            cx="100"
            cy="100"
            :r="ring.r"
            class="lr__arc"
            :stroke="ring.color"
            :stroke-dasharray="ring.dash"
            :style="{ filter: `drop-shadow(0 0 3px ${ring.color})` }"
          />
        </template>
      </g>
    </svg>
    <div class="lr__center">
      <b><CountUp :value="total" /></b>
      <span>{{ centerLabel }}</span>
    </div>
  </div>
</template>

<style scoped lang="scss">
.lr {
  position: relative;
  width: 100%;
  height: 100%;

  &__svg {
    width: 100%;
    height: 100%;
  }

  &__scale {
    fill: none;
    stroke: rgba(120, 170, 230, 0.4);
    stroke-dasharray: 1 4;
    stroke-width: 3;
    transform-origin: 100px 100px;
    animation: lr-spin 40s linear infinite;
  }

  &__track {
    fill: none;
    stroke: rgba(120, 170, 230, 0.1);
    stroke-linecap: round;
    stroke-width: 8;
  }

  &__arc {
    fill: none;
    stroke-linecap: round;
    stroke-width: 8;
    transition: stroke-dasharray 1.2s cubic-bezier(0.22, 1, 0.36, 1);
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
      font-size: 26px;
      font-weight: 700;
      color: #fff;
      text-shadow: 0 0 10px rgba(251, 146, 60, 0.7);
    }

    span {
      font-size: 11px;
      color: #7f9fc4;
    }
  }
}

@keyframes lr-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
