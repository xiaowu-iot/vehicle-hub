<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'

/** 编辑字符串键值对（请求头、Kafka 生产者参数） */
const model = defineModel<Record<string, string>>({ default: () => ({}) })
defineProps<{ keyPlaceholder?: string; valuePlaceholder?: string }>()
const { t } = useI18n()
const rows = ref<{ k: string; v: string }[]>([])

watch(
  model,
  (m) => {
    const current = Object.fromEntries(rows.value.filter((r) => r.k.trim()).map((r) => [r.k.trim(), r.v]))
    if (JSON.stringify(current) !== JSON.stringify(m ?? {}))
      rows.value = Object.entries(m ?? {}).map(([k, v]) => ({ k, v }))
  },
  { immediate: true },
)

function emitChange() {
  model.value = Object.fromEntries(rows.value.filter((r) => r.k.trim()).map((r) => [r.k.trim(), r.v]))
}
</script>

<template>
  <div class="kv-editor">
    <div v-for="(r, i) in rows" :key="i" class="kv-editor__row">
      <el-input
        v-model="r.k"
        :placeholder="keyPlaceholder ?? t('integration.kv.name')"
        @change="emitChange"
      />
      <el-input
        v-model="r.v"
        :placeholder="valuePlaceholder ?? t('integration.kv.value')"
        @change="emitChange"
      />
      <el-button link type="danger" @click="(rows.splice(i, 1), emitChange())">
        <el-icon><Delete /></el-icon>
      </el-button>
    </div>
    <el-button text type="primary" size="small" @click="rows.push({ k: '', v: '' })">
      <el-icon><Plus /></el-icon>
      {{ t('integration.kv.add') }}
    </el-button>
  </div>
</template>

<style scoped>
.kv-editor {
  width: 100%;
}

.kv-editor__row {
  display: flex;
  gap: 6px;
  margin-bottom: 6px;
}
</style>
