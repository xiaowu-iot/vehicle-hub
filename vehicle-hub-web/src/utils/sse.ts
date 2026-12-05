import { AI_DISABLED, aiDisabledMessage } from '@/api/http'
import { t } from '@/locales'
import { tokenHolder } from '@/api/token'
import { backendUrl } from './url'

export interface SseMessage {
  event: string
  data: string
}

/**
 * POST 请求 + 读 SSE 响应（EventSource 只能 GET、不能带请求头，对话要带令牌和请求体）。
 * 访问令牌过期时刷新一次再重试；signal 用来中途停止生成。
 */
export async function postSse(
  path: string,
  body: unknown,
  onMessage: (msg: SseMessage) => void,
  signal?: AbortSignal,
): Promise<void> {
  const send = () =>
    fetch(backendUrl(`/api/v1${path}`), {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream',
        Authorization: `Bearer ${tokenHolder.accessToken() ?? ''}`,
      },
      body: JSON.stringify(body),
      signal,
    })
  let resp = await send()
  if (resp.status === 401 && (await tokenHolder.refresh())) resp = await send()
  if (resp.status === 401) {
    tokenHolder.expired()
    throw new Error(t('common.error.loginExpired'))
  }
  const type = resp.headers.get('content-type') ?? ''
  if (!resp.ok || !type.includes('text/event-stream')) {
    // 出错时后端返回的是普通 JSON
    const text = await resp.text()
    let message = t('common.error.httpStatus', { status: resp.status })
    try {
      const body = JSON.parse(text) as { code?: number; message?: string }
      message = body.code === AI_DISABLED ? aiDisabledMessage() : (body.message ?? message)
    } catch {
      // 不是 JSON
    }
    throw new Error(message)
  }
  const reader = resp.body!.pipeThrough(new TextDecoderStream()).getReader()
  let buffer = ''
  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += value
    // 事件之间用空行分隔
    let sep: number
    while ((sep = buffer.search(/\r?\n\r?\n/)) >= 0) {
      const raw = buffer.slice(0, sep)
      buffer = buffer.slice(buffer.slice(sep).match(/^\r?\n\r?\n/)![0].length + sep)
      const msg = parseEvent(raw)
      if (msg) onMessage(msg)
    }
  }
  const tail = parseEvent(buffer)
  if (tail) onMessage(tail)
}

function parseEvent(raw: string): SseMessage | null {
  let event = 'message'
  const data: string[] = []
  for (const line of raw.split(/\r?\n/)) {
    if (line.startsWith(':')) continue
    const i = line.indexOf(':')
    const field = i < 0 ? line : line.slice(0, i)
    const value = i < 0 ? '' : line.slice(i + 1).replace(/^ /, '')
    if (field === 'event') event = value
    else if (field === 'data') data.push(value)
  }
  return data.length ? { event, data: data.join('\n') } : null
}
