import type {
  LiveRequest,
  PlaybackControlRequest,
  PlaybackRequest,
  PlayView,
  PtzRequest,
  Recording,
  RecordingQuery,
  StreamStatus,
  TalkRequest,
} from '@/types/video'
import { http } from './http'

/** 终端应答 + 推流要几秒，超时放宽 */
const SIGNALING_TIMEOUT = 45_000

export const videoApi = {
  live: (req: LiveRequest) => http.post<PlayView>('/video/live', req, { timeout: SIGNALING_TIMEOUT }),
  /** 停止观看；页面关闭时用 keepalive 保证请求发出去 */
  stop: (streamId: string) =>
    http.delete<{ viewers: number }>(`/video/live/${encodeURIComponent(streamId)}`, { silent: true }),
  talk: (req: TalkRequest) => http.post<PlayView>('/video/talk', req, { timeout: SIGNALING_TIMEOUT }),
  recordings: (query: RecordingQuery) =>
    http.get<Recording[]>('/video/recordings', query, { timeout: SIGNALING_TIMEOUT }),
  playback: (req: PlaybackRequest) =>
    http.post<PlayView>('/video/playback', req, { timeout: SIGNALING_TIMEOUT }),
  control: (streamId: string, req: PlaybackControlRequest) =>
    http.post(`/video/playback/${encodeURIComponent(streamId)}/control`, req),
  streams: () => http.get<StreamStatus[]>('/video/streams'),
  /** 1078 云台（0x9301~0x9306），按住时连续发，失败由面板自己提示 */
  ptz: (req: PtzRequest) => http.post('/video/ptz', req, { silent: true, timeout: 20_000 }),
}
