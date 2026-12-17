import { onBeforeUnmount, ref, shallowRef, type Ref } from 'vue'
import mpegts from 'mpegts.js'
import { t } from '@/locales'
import { ChunkAudioPlayer } from '@/utils/audio'
import { backendUrl } from '@/utils/url'

export type PlayerState = 'idle' | 'loading' | 'playing' | 'error'

function isHevc(codec: string): boolean {
  return /^(hvc1|hev1)/i.test(codec)
}

/** MSE 能不能解这个编码（Safari 是 ManagedMediaSource） */
function mseSupports(codec: string): boolean {
  const type = `video/mp4; codecs="${codec}"`
  const managed = (window as { ManagedMediaSource?: { isTypeSupported(t: string): boolean } })
    .ManagedMediaSource
  return (
    (typeof MediaSource !== 'undefined' && MediaSource.isTypeSupported(type)) ||
    (managed?.isTypeSupported(type) ?? false)
  )
}

/**
 * FLV 播放（mpegts.js，http:// 或 ws:// 地址都行）+ 随路声音（单独的 .audio 流，WebAudio 播放，取消静音时才连）。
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
  /** 当前视频的声音地址，取消静音时才去连 */
  let pendingAudio: string | null = null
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
    // 视频编码（mpegts 解出来的 codecs 串，H.265 是 hvc1.xxx），出错时用来判断是不是浏览器不支持 H.265
    let videoCodec = ''
    p.on(mpegts.Events.ERROR, (_type: string, detail: string, info?: { msg?: string }) => {
      state.value = 'error'
      if (detail === 'HttpStatusCodeInvalid') {
        error.value = t('common.error.streamInvalid')
      } else if (isHevc(videoCodec) || /hvc1|hev1/i.test(info?.msg ?? '')) {
        error.value = t('common.error.hevcUnsupported')
      } else {
        error.value = t('common.error.playFailed', { detail })
      }
    })
    p.on(mpegts.Events.MEDIA_INFO, (info: mpegts.MSEPlayerMediaInfo) => {
      videoCodec = info.videoCodec ?? ''
      // 浏览器解不了 H.265（没开硬件加速、系统缺解码器、老版本浏览器）时直接说明，不让人对着黑屏等
      if (isHevc(videoCodec) && !mseSupports(videoCodec)) {
        state.value = 'error'
        error.value = t('common.error.hevcUnsupported')
        return
      }
      if (state.value !== 'error') state.value = 'playing'
    })
    p.attachMediaElement(video.value!)
    p.load()
    void Promise.resolve(p.play()).catch(() => undefined)
    player.value = p
    watchStall()
    // 声音流是另一条一直不结束的请求，静音时不连：浏览器对同一主机最多 6 个 HTTP/1.1 连接，
    // 多画面时每格都连声音会把视频挤到排队里（排到时令牌过期、流已被判成没人看）
    pendingAudio = audioUrl ?? null
    if (pendingAudio && !muted.value) startAudio(pendingAudio)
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

  function stopAudio(): void {
    audioAbort?.abort()
    audioAbort = null
    audio?.close()
    audio = null
  }

  /** 取消静音时才连声音流，静音时断开；浏览器要求用户手势后才能出声，取消静音时 resume */
  function setMuted(m: boolean): void {
    muted.value = m
    if (m) {
      stopAudio()
      return
    }
    if (!audio && pendingAudio && player.value) startAudio(pendingAudio)
    audio?.setMuted(false)
    void audio?.resume()
  }

  function stop(): void {
    clearInterval(stallTimer)
    stopAudio()
    pendingAudio = null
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
