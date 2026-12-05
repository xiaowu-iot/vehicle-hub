import { defineStore } from 'pinia'
import { ref, watch } from 'vue'
import { storage } from '@/utils/storage'

export type Theme = 'light' | 'dark'

/** 界面偏好：主题、侧边栏折叠。 */
export const useAppStore = defineStore('app', () => {
  const theme = ref<Theme>(document.documentElement.classList.contains('dark') ? 'dark' : 'light')
  const collapsed = ref(storage.get('vh.sidebar-collapsed', false))
  const aiDrawerOpen = ref(false)
  /** 打开助手时预填到输入框的话（如大屏上点「AI 指令」），助手取走后清空 */
  const aiDraft = ref('')

  watch(theme, (t) => {
    document.documentElement.classList.toggle('dark', t === 'dark')
    storage.set('vh.theme', t)
  })
  watch(collapsed, (c) => storage.set('vh.sidebar-collapsed', c))

  function toggleTheme(): void {
    theme.value = theme.value === 'dark' ? 'light' : 'dark'
  }

  return { theme, collapsed, aiDrawerOpen, aiDraft, toggleTheme }
})
