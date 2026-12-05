<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'

/**
 * 数字滚动：值变化时在 0.8 秒内从旧值过渡到新值（缓出），大屏上数字变化更醒目。
 */
const props = withDefaults(defineProps<{ value: number; decimals?: number; duration?: number }>(), {
  decimals: 0,
  duration: 800,
})

const shown = ref(props.value)
let frame = 0

watch(
  () => props.value,
  (to, from) => {
    cancelAnimationFrame(frame)
    const start = performance.now()
    const begin = from ?? 0
    const step = (now: number) => {
      const p = Math.min(1, (now - start) / props.duration)
      shown.value = begin + (to - begin) * (1 - (1 - p) ** 3)
      if (p < 1) frame = requestAnimationFrame(step)
    }
    frame = requestAnimationFrame(step)
  },
)

onBeforeUnmount(() => cancelAnimationFrame(frame))

const format = (v: number) =>
  v.toLocaleString(undefined, {
    minimumFractionDigits: props.decimals,
    maximumFractionDigits: props.decimals,
  })
</script>

<template>
  <span class="count-up">{{ format(shown) }}</span>
</template>

<style scoped>
.count-up {
  font-family: var(--vh-mono);
  font-variant-numeric: tabular-nums;
}
</style>
