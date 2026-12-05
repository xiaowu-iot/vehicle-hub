import { t } from '@/locales'
/**
 * 1078 随路声音 / 对讲的浏览器端处理。
 *
 * 媒体服务下发的音频块格式：1 字节类型 + 3 字节长度（大端）+ 数据。
 * 类型 1：16 位小端 PCM，8000 Hz 单声道；类型 2：AAC（ADTS），交给 WebCodecs 解码。
 */
export const PCM_SAMPLE_RATE = 8000
const TYPE_PCM = 1
const TYPE_AAC = 2

/** 按块切分字节流（HTTP 流和 WebSocket 消息都可能把一块切开或几块粘在一起） */
export class AudioChunkParser {
  private buffer = new Uint8Array(0)

  constructor(private readonly onChunk: (type: number, data: Uint8Array) => void) {}

  push(bytes: Uint8Array): void {
    const merged = new Uint8Array(this.buffer.length + bytes.length)
    merged.set(this.buffer)
    merged.set(bytes, this.buffer.length)
    let offset = 0
    while (merged.length - offset >= 4) {
      const type = merged[offset]!
      const length = (merged[offset + 1]! << 16) | (merged[offset + 2]! << 8) | merged[offset + 3]!
      if (merged.length - offset - 4 < length) break
      this.onChunk(type, merged.subarray(offset + 4, offset + 4 + length))
      offset += 4 + length
    }
    this.buffer = merged.slice(offset)
  }
}

/**
 * 播放连续到达的音频块。按到达顺序排进 AudioContext 的时间线，
 * 落后太多（网络卡顿后一下子来一堆）就丢掉积压，保持实时。
 */
export class ChunkAudioPlayer {
  private ctx: AudioContext | null = null
  private gain: GainNode | null = null
  private nextTime = 0
  private decoder: AudioDecoder | null = null
  private readonly parser = new AudioChunkParser((type, data) => this.onChunk(type, data))
  private muted = false

  push(bytes: Uint8Array): void {
    this.parser.push(bytes)
  }

  setMuted(muted: boolean): void {
    this.muted = muted
    if (this.gain) this.gain.gain.value = muted ? 0 : 1
  }

  async resume(): Promise<void> {
    await this.ensure().resume()
  }

  close(): void {
    try {
      this.decoder?.close()
    } catch {
      // 已关闭
    }
    this.decoder = null
    void this.ctx?.close()
    this.ctx = null
  }

  private ensure(): AudioContext {
    if (!this.ctx) {
      this.ctx = new AudioContext()
      this.gain = this.ctx.createGain()
      this.gain.gain.value = this.muted ? 0 : 1
      this.gain.connect(this.ctx.destination)
    }
    return this.ctx
  }

  private onChunk(type: number, data: Uint8Array): void {
    if (type === TYPE_PCM) this.playPcm(data)
    else if (type === TYPE_AAC) this.decodeAac(data)
  }

  private playPcm(data: Uint8Array): void {
    const samples = Math.floor(data.length / 2)
    if (!samples) return
    const view = new DataView(data.buffer, data.byteOffset, samples * 2)
    const floats = new Float32Array(samples)
    for (let i = 0; i < samples; i++) floats[i] = view.getInt16(i * 2, true) / 32768
    this.schedule(floats, PCM_SAMPLE_RATE)
  }

  private decodeAac(data: Uint8Array): void {
    if (typeof AudioDecoder === 'undefined') return
    if (!this.decoder) {
      this.decoder = new AudioDecoder({
        output: (frame) => {
          const floats = new Float32Array(frame.numberOfFrames)
          frame.copyTo(floats, { planeIndex: 0, format: 'f32-planar' })
          this.schedule(floats, frame.sampleRate)
          frame.close()
        },
        error: () => {
          this.decoder = null
        },
      })
      // 没有 description 时按 ADTS 码流解码
      this.decoder.configure({ codec: 'mp4a.40.2', sampleRate: 8000, numberOfChannels: 1 })
    }
    this.decoder.decode(new EncodedAudioChunk({ type: 'key', timestamp: 0, data }))
  }

  private schedule(floats: Float32Array, sampleRate: number): void {
    const ctx = this.ensure()
    const buffer = ctx.createBuffer(1, floats.length, sampleRate)
    buffer.copyToChannel(floats as Float32Array<ArrayBuffer>, 0)
    const source = ctx.createBufferSource()
    source.buffer = buffer
    source.connect(this.gain!)
    const now = ctx.currentTime
    // 积压超过 1 秒或者已经落后：从现在开始重新排
    if (this.nextTime < now || this.nextTime - now > 1) this.nextTime = now + 0.08
    source.start(this.nextTime)
    this.nextTime += buffer.duration
  }
}

/**
 * 麦克风采集：AudioWorklet 拿到浮点采样，降采样到 8000 Hz、转 16 位小端 PCM，每 40ms 回调一次
 * （媒体服务按 40ms 一帧编码发给终端，帧太碎终端播放会卡）。
 */
const WORKLET = `
class PcmCapture extends AudioWorkletProcessor {
  constructor(options) {
    super()
    this.ratio = sampleRate / ${PCM_SAMPLE_RATE}
    this.frame = new Int16Array(${PCM_SAMPLE_RATE} * 0.04)
    this.filled = 0
    this.pos = 0
  }
  process(inputs) {
    const input = inputs[0] && inputs[0][0]
    if (!input) return true
    // 简单抽取 + 区间平均做低通，语音够用
    while (this.pos < input.length) {
      const start = Math.floor(this.pos)
      const end = Math.min(input.length, Math.floor(this.pos + this.ratio))
      let sum = 0
      for (let i = start; i < end; i++) sum += input[i]
      const v = end > start ? sum / (end - start) : input[start]
      this.frame[this.filled++] = Math.max(-1, Math.min(1, v)) * 32767
      if (this.filled === this.frame.length) {
        this.port.postMessage(this.frame.buffer.slice(0))
        this.filled = 0
      }
      this.pos += this.ratio
    }
    this.pos -= input.length
    return true
  }
}
registerProcessor('vh-pcm-capture', PcmCapture)
`

export class MicrophoneCapture {
  private ctx: AudioContext | null = null
  private stream: MediaStream | null = null
  private node: AudioWorkletNode | null = null

  async start(onFrame: (pcm: ArrayBuffer) => void): Promise<void> {
    if (!navigator.mediaDevices?.getUserMedia) {
      throw new Error(t('common.error.micUnsupported'))
    }
    this.stream = await navigator.mediaDevices.getUserMedia({
      audio: { echoCancellation: true, noiseSuppression: true, channelCount: 1 },
    })
    this.ctx = new AudioContext()
    const url = URL.createObjectURL(new Blob([WORKLET], { type: 'application/javascript' }))
    try {
      await this.ctx.audioWorklet.addModule(url)
    } finally {
      URL.revokeObjectURL(url)
    }
    const source = this.ctx.createMediaStreamSource(this.stream)
    this.node = new AudioWorkletNode(this.ctx, 'vh-pcm-capture')
    this.node.port.onmessage = (e: MessageEvent<ArrayBuffer>) => onFrame(e.data)
    source.connect(this.node)
  }

  stop(): void {
    this.node?.disconnect()
    this.node = null
    this.stream?.getTracks().forEach((t) => t.stop())
    this.stream = null
    void this.ctx?.close()
    this.ctx = null
  }
}
