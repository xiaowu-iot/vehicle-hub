<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'

/** 键值数据（传感器、32960、附加信息）平铺展示；值是对象时转成 JSON 文本 */
const props = defineProps<{ data: Record<string, unknown> | null | undefined; empty?: string }>()
const { t } = useI18n()
const entries = computed(() =>
  Object.entries(props.data ?? {}).map(([k, v]) => ({
    key: k,
    value: v == null ? '—' : typeof v === 'object' ? JSON.stringify(v) : String(v),
  })),
)
</script>

<template>
  <div v-if="entries.length" class="kvg">
    <div v-for="e in entries" :key="e.key" class="kvg__item">
      <span class="kvg__key ellipsis" :title="e.key">{{ e.key }}</span>
      <span class="kvg__value" :title="e.value">{{ e.value }}</span>
    </div>
  </div>
  <div v-else class="muted kvg__empty">{{ empty ?? t('common.message.noData') }}</div>
</template>

<style scoped>
.kvg {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px 12px;
  font-size: 12.5px;
}

.kvg__item {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.kvg__key {
  color: var(--el-text-color-secondary);
}

.kvg__value {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kvg__empty {
  font-size: 12.5px;
}
</style>
