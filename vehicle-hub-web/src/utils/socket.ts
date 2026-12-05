/**
 * 自动重连的 WebSocket。
 *
 * - 断线后指数退避重连（1s、2s、4s……封顶 30s，带抖动），手动 close() 后不再重连；
 * - 定时发应用层心跳，中间设备（Nginx 默认 60s）不会因为空闲把连接掐掉；
 * - URL 每次连接前重新计算：令牌刷新后用新的令牌握手。
 */
export type SocketStatus = 'connecting' | 'open' | 'closed'

export interface ReconnectingSocketOptions {
  /** 每次连接前调用，返回完整地址；返回 null 表示暂不连接（比如没登录） */
  url: () => Promise<string | null> | string | null
  onMessage: (data: string | ArrayBuffer) => void
  onOpen?: (socket: WebSocket) => void
  onStatus?: (status: SocketStatus) => void
  /** 心跳内容，空表示不发 */
  heartbeat?: string
  heartbeatInterval?: number
  binaryType?: BinaryType
  /** 是否自动重连，默认 true */
  reconnect?: boolean
}

export class ReconnectingSocket {
  private ws: WebSocket | null = null
  private attempts = 0
  private stopped = false
  private retryTimer: ReturnType<typeof setTimeout> | undefined
  private heartbeatTimer: ReturnType<typeof setInterval> | undefined

  constructor(private readonly options: ReconnectingSocketOptions) {}

  get connected(): boolean {
    return this.ws?.readyState === WebSocket.OPEN
  }

  async open(): Promise<void> {
    this.stopped = false
    clearTimeout(this.retryTimer)
    if (this.ws && this.ws.readyState <= WebSocket.OPEN) return
    this.options.onStatus?.('connecting')
    const url = await this.options.url()
    if (this.stopped) return
    if (!url) {
      this.options.onStatus?.('closed')
      return
    }
    const ws = new WebSocket(url)
    if (this.options.binaryType) ws.binaryType = this.options.binaryType
    this.ws = ws
    ws.onopen = () => {
      this.attempts = 0
      this.options.onStatus?.('open')
      this.startHeartbeat()
      this.options.onOpen?.(ws)
    }
    ws.onmessage = (e: MessageEvent<string | ArrayBuffer>) => this.options.onMessage(e.data)
    ws.onclose = () => {
      this.stopHeartbeat()
      if (this.ws === ws) this.ws = null
      this.options.onStatus?.('closed')
      if (!this.stopped && this.options.reconnect !== false) this.scheduleReconnect()
    }
    ws.onerror = () => {
      // onclose 会紧跟着触发，重连放在那里
    }
  }

  send(data: string | ArrayBuffer | Blob | ArrayBufferView<ArrayBuffer>): boolean {
    if (!this.connected) return false
    this.ws!.send(data)
    return true
  }

  close(): void {
    this.stopped = true
    clearTimeout(this.retryTimer)
    this.stopHeartbeat()
    const ws = this.ws
    this.ws = null
    if (ws && ws.readyState <= WebSocket.OPEN) ws.close(1000, 'client close')
    this.options.onStatus?.('closed')
  }

  private scheduleReconnect(): void {
    const base = Math.min(30_000, 1000 * 2 ** this.attempts++)
    const delay = base / 2 + Math.random() * (base / 2)
    this.retryTimer = setTimeout(() => void this.open(), delay)
  }

  private startHeartbeat(): void {
    const { heartbeat, heartbeatInterval = 25_000 } = this.options
    if (!heartbeat) return
    this.heartbeatTimer = setInterval(() => this.send(heartbeat), heartbeatInterval)
  }

  private stopHeartbeat(): void {
    clearInterval(this.heartbeatTimer)
  }
}
