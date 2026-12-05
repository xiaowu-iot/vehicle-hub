import { onBeforeUnmount, ref } from 'vue'
import { videoApi } from '@/api/video'
import type { Id } from '@/types/common'
import { t } from '@/locales'
import { ChunkAudioPlayer, MicrophoneCapture } from '@/utils/audio'
import { wsUrl } from '@/utils/url'

/**
 * 双向对讲：先调 /video/talk 让终端开对讲通道，拿到带令牌的 WebSocket 地址；
 * 麦克风 PCM 按 40ms 一帧发上去，终端的声音从同一条连接下来播放。结束时关麦克风、断连接、释放视频流。
 */
export function useTalk() {
  const active = ref(false)
  const connecting = ref(false)
  const error = ref('')
  let ws: WebSocket | null = null
  let mic: MicrophoneCapture | null = null
  let speaker: ChunkAudioPlayer | null = null
  let streamId: string | null = null

  async function start(target: { vehicleId?: Id; terminalId?: string; channel?: number }): Promise<void> {
    if (active.value || connecting.value) return
    connecting.value = true
    error.value = ''
    try {
      const view = await videoApi.talk(target)
      streamId = view.streamId
      speaker = new ChunkAudioPlayer()
      await speaker.resume()
      ws = new WebSocket(wsUrl(view.url))
      ws.binaryType = 'arraybuffer'
      ws.onmessage = (e: MessageEvent<ArrayBuffer | string>) => {
        if (e.data instanceof ArrayBuffer) speaker?.push(new Uint8Array(e.data))
      }
      ws.onclose = (e) => {
        if (active.value && e.code !== 1000) error.value = e.reason || t('common.error.talkClosed')
        void stop()
      }
      await new Promise<void>((resolve, reject) => {
        ws!.onopen = () => resolve()
        ws!.onerror = () => reject(new Error(t('common.error.talkFailed')))
      })
      mic = new MicrophoneCapture()
      await mic.start((pcm) => {
        if (ws?.readyState === WebSocket.OPEN) ws.send(pcm)
      })
      active.value = true
    } catch (e) {
      error.value = e instanceof Error ? e.message : String(e)
      await stop()
      throw e
    } finally {
      connecting.value = false
    }
  }

  async function stop(): Promise<void> {
    active.value = false
    mic?.stop()
    mic = null
    speaker?.close()
    speaker = null
    if (ws) {
      ws.onclose = null
      if (ws.readyState <= WebSocket.OPEN) ws.close(1000)
      ws = null
    }
    if (streamId) {
      const id = streamId
      streamId = null
      await videoApi.stop(id).catch(() => undefined)
    }
  }

  onBeforeUnmount(() => void stop())
  return { active, connecting, error, start, stop }
}
