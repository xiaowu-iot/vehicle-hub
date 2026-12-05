import { onBeforeUnmount, ref } from 'vue'
import { currentLocale } from '@/locales'

/**
 * 浏览器语音播报（Web Speech API）。按当前界面语言挑声音；紧急的（报警）打断正在读的普通播报。
 * 浏览器要求用户先和页面交互过才能出声，所以开关要由用户点击打开。系统没有对应语言的声音时只显示文字。
 */
export function useSpeech() {
  const supported = typeof window !== 'undefined' && 'speechSynthesis' in window
  const speaking = ref(false)
  const queue: string[] = []

  function voice(): SpeechSynthesisVoice | undefined {
    const lang = currentLocale().toLowerCase()
    const prefix = lang.slice(0, 2)
    const voices = window.speechSynthesis.getVoices()
    return (
      voices.find((v) => v.lang.toLowerCase() === lang) ??
      voices.find((v) => v.lang.toLowerCase().startsWith(prefix))
    )
  }

  function next() {
    const text = queue.shift()
    if (!text) {
      speaking.value = false
      return
    }
    const u = new SpeechSynthesisUtterance(text)
    u.lang = currentLocale()
    const v = voice()
    if (v) u.voice = v
    u.onend = u.onerror = () => next()
    speaking.value = true
    window.speechSynthesis.speak(u)
  }

  /** @param urgent 打断正在读的内容，立即读这一条 */
  function speak(text: string, urgent = false) {
    if (!supported || !text.trim()) return
    if (urgent) {
      queue.length = 0
      window.speechSynthesis.cancel()
      queue.push(text)
      next()
      return
    }
    // 积压太多时丢掉旧的，免得越读越落后
    if (queue.length >= 5) queue.shift()
    queue.push(text)
    if (!speaking.value) next()
  }

  function stop() {
    queue.length = 0
    if (supported) window.speechSynthesis.cancel()
    speaking.value = false
  }

  onBeforeUnmount(stop)
  return { supported, speaking, speak, stop }
}
