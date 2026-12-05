<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { computed } from 'vue'
import { PLATE_COLORS } from '@/utils/jt808'

const { t } = useI18n()

const props = defineProps<{ plate?: string | null; color?: number | null }>()
const style = computed(() => {
  const c = PLATE_COLORS[props.color ?? 9] ?? PLATE_COLORS[9]!
  return { background: c.color, color: c.text, borderColor: c.color === '#f9fafb' ? '#d1d5db' : c.color }
})
</script>

<template>
  <span class="plate" :style="style">{{ plate || t('ledger.widget.unplated') }}</span>
</template>

<style scoped>
.plate {
  display: inline-block;
  padding: 0 6px;
  font-size: 12px;
  font-weight: 600;
  line-height: 20px;
  letter-spacing: 0.5px;
  white-space: nowrap;
  border: 1px solid;
  border-radius: 3px;
}
</style>
