<script setup lang="ts">
import { computed } from 'vue'

/**
 * 翻牌数字：每一位是一个小牌，数字变化时该位纵向滚动到新值（像机械计数器）。
 * 千分位和小数点保持不动。
 */
const props = withDefaults(defineProps<{ value: number; decimals?: number }>(), { decimals: 0 })

const DIGITS = [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]

const text = computed(() =>
  props.value.toLocaleString('en-US', {
    minimumFractionDigits: props.decimals,
    maximumFractionDigits: props.decimals,
  }),
)
const chars = computed(() =>
  text.value.split('').map((ch, i, all) => ({ ch, digit: /\d/.test(ch), key: all.length - i })),
)
</script>

<template>
  <!-- 读屏只读真实数值，不读滚动列里的 0~9 -->
  <span class="dr" role="img" :aria-label="text">
    <template v-for="c in chars" :key="c.key">
      <span v-if="c.digit" class="dr__cell" aria-hidden="true">
        <span class="dr__col" :style="{ transform: `translateY(-${Number(c.ch) * 10}%)` }">
          <span v-for="d in DIGITS" :key="d">{{ d }}</span>
        </span>
      </span>
      <span v-else class="dr__sep" aria-hidden="true">{{ c.ch }}</span>
    </template>
  </span>
</template>

<style scoped lang="scss">
.dr {
  display: inline-flex;
  gap: 3px;
  align-items: flex-end;
  font-family: var(--vh-mono);
  font-variant-numeric: tabular-nums;

  &__cell {
    position: relative;
    display: inline-block;
    width: 0.72em;
    height: 1.2em;
    overflow: hidden;
    line-height: 1.2em;
    text-align: center;
    background: linear-gradient(180deg, rgba(40, 110, 220, 0.38) 0%, rgba(10, 36, 80, 0.6) 100%);
    border: 1px solid rgba(79, 179, 255, 0.35);
    border-radius: 2px;
    box-shadow: inset 0 0 6px rgba(79, 179, 255, 0.25);

    &::after {
      position: absolute;
      top: 50%;
      right: 0;
      left: 0;
      height: 1px;
      content: '';
      background: rgba(4, 13, 29, 0.6);
    }
  }

  &__col {
    display: flex;
    flex-direction: column;
    transition: transform 1s cubic-bezier(0.22, 1, 0.36, 1);
  }

  &__sep {
    width: 0.32em;
    line-height: 1.2em;
    text-align: center;
  }
}
</style>
