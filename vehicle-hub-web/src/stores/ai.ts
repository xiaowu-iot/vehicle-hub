import { defineStore } from 'pinia'
import { ref } from 'vue'
import { aiApi } from '@/api/ai'
import type { AiStatus } from '@/types/ai'
import { useAppStore } from './app'

export interface AiQuestion {
  text: string
  context?: Record<string, unknown>
}

/** 智能助手：功能开关状态，以及从任意页面向助手提问（打开抽屉，抽屉取走问题后发送） */
export const useAiStore = defineStore('ai', () => {
  const pending = ref<AiQuestion | null>(null)
  const status = ref<AiStatus | null>(null)
  let loading: Promise<void> | null = null

  function ask(text: string, context?: Record<string, unknown>): void {
    pending.value = { text, context }
    useAppStore().aiDrawerOpen = true
  }

  function take(): AiQuestion | null {
    const q = pending.value
    pending.value = null
    return q
  }

  function loadStatus(force = false): Promise<void> {
    if (status.value && !force) return Promise.resolve()
    loading ??= aiApi
      .status()
      .then((s) => {
        status.value = s
      })
      .catch(() => {
        status.value = null
      })
      .finally(() => {
        loading = null
      })
    return loading
  }

  return { pending, status, ask, take, loadStatus }
})
