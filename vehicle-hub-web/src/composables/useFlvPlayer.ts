import { onBeforeUnmount, ref, shallowRef, type Ref } from 'vue'
import mpegts from 'mpegts.js'
import { t } from '@/locales'
import { ChunkAudioPlayer } from '@/utils/audio'
import { backendUrl } from '@/utils/url'

export type PlayerState = 'idle' | 'loading' | 'playing' | 'error'

/**
 * HTTP-FLV 播放（mpegts.js）+ 随路声音（单独的 .audio 流，WebAudio 播放）。
 *
 * 1078 码流只转封装不转码；浏览器的声音不走 FLV（终端多是 G.711 / ADPCM，浏览器不认），
 * 由媒体服务解成 PCM 单独推。stop() 和组件卸载时销毁播放器、断开声音流。
 */
export function useFlvPlayer(video: Ref<HTMLVideoElement | undefined>) {
  const state = ref<PlayerState>('idle')
  const error = ref('')
  const muted = ref(true)
  const player = shallowRef<mpegts.Player | null>(null)
  let audio: ChunkAudioPlayer | null = null
  let audioAbort: AbortController | null = null
  let stallTimer: ReturnType<typeof setInterval> | undefined

  function play(url: string, audioUrl?: string | null): void {
    stop()
    if (!mpegts.getFeatureList().mseLivePlayback) {
      state.value = 'error'
      error.value = t('common.error.mseUnsupported')
      return
    }
    state.value = 'loading'
    error.value = ''
    const p = mpegts.createPlayer(
      // mpegts 在 Worker 里拉流，相对地址解析不了，转成绝对地址
      {
        type: 'flv',
        isLive: true,
        hasAudio: false,
        url: new URL(backendUrl(url), window.location.href).href,
      },
      {
        enableWorker: true,
        liveBufferLatencyChasing: true,
        liveBufferLatencyMaxLatency: 1.5,
        liveBufferLatencyMinRemain: 0.3,
        lazyLoad: false,
        autoCleanupSourceBuffer: true,
      },
    )
    p.on(mpegts.Events.ERROR, (_type: string, detail: string) => {
      state.value = 'error'
      error.value =
        detail === 'HttpStatusCodeInvalid'
          ? t('common.error.streamInvalid')
          : t('common.error.playFailed', { detail })
    })
    p.on(mpegts.Events.MEDIA_INFO, () => (state.value = 'playing'))
    p.attachMediaElement(video.value!)
    p.load()
    void Promise.resolve(p.play()).catch(() => undefined)
    player.value = p
    watchStall()
    if (audioUrl) startAudio(audioUrl)
  }

  /** 后台标签页回来后缓冲会堆很多，跳到最新位置保持实时 */
  function watchStall(): void {
    stallTimer = setInterval(() => {
      const v = video.value
      if (!v || !v.buffered.length) return
      const end = v.buffered.end(v.buffered.length - 1)
      if (end - v.currentTime > 3) v.currentTime = end - 0.3
    }, 2000)
  }

  function startAudio(url: string): void {
    audio = new ChunkAudioPlayer()
    audio.setMuted(muted.value)
    audioAbort = new AbortController()
    const controller = audioAbort
    void (async () => {
      try {
        const resp = await fetch(backendUrl(url), { signal: controller.signal })
        const reader = resp.body?.getReader()
        if (!reader) return
        for (;;) {
          const { done, value } = await reader.read()
          if (done) break
          audio?.push(value)
        }
      } catch {
        // 主动断开或声音流结束，不影响画面
      }
    })()
  }

  /** 浏览器要求用户手势后才能出声，取消静音时 resume */
  function setMuted(m: boolean): void {
    muted.value = m
    audio?.setMuted(m)
    if (!m) void audio?.resume()
  }

  function stop(): void {
    clearInterval(stallTimer)
    audioAbort?.abort()
    audioAbort = null
    audio?.close()
    audio = null
    const p = player.value
    if (p) {
      try {
        p.pause()
        p.unload()
        p.detachMediaElement()
        p.destroy()
      } catch {
        // 已销毁
      }
    }
    player.value = null
    state.value = 'idle'
  }

  onBeforeUnmount(stop)
  return { state, error, muted, play, stop, setMuted }
}
