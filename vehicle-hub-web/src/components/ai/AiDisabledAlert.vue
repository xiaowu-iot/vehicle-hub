<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAiStore } from '@/stores/ai'
import { aiDisabledMessage } from '@/api/http'

/** AI 没开或没配可用模型时的提示条，AI 相关页面顶部都放一个 */
const props = defineProps<{ need?: 'chat' | 'vision' }>()
const { t } = useI18n()
const ai = useAiStore()
onMounted(() => void ai.loadStatus())

const message = computed(() => {
  const s = ai.status
  if (!s) return null
  if (!s.enabled) return aiDisabledMessage()
  if (props.need === 'chat' && !s.chatReady) return t('ai.alert.noChatModel')
  if (props.need === 'vision' && !s.visionReady) return t('ai.alert.noVisionModel')
  return null
})
</script>

<template>
  <el-alert v-if="message" :title="message" type="warning" show-icon :closable="false" />
</template>
