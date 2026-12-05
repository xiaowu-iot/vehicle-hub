import type {
  ForwardApplyResult,
  ForwardPlay,
  ForwardSession,
  ForwardSettingsView,
  ForwardTestResult,
  ForwardUrlRequest,
} from '@/types/videoForward'
import { http } from './http'

/** 视频转发（ZLMediaKit）。设置的保存走通用的 settingApi.update（键 media.forward.*） */
export const videoForwardApi = {
  settings: () => http.get<ForwardSettingsView>('/video/forward/settings'),
  /** 不填的项用已保存的设置；连不上时不报错，结果里 ok=false */
  test: (req: { apiUrl?: string; apiSecret?: string }) =>
    http.post<ForwardTestResult>('/video/forward/test', req),
  applyHooks: () => http.post<ForwardApplyResult>('/video/forward/apply-hooks'),
  urls: (req: ForwardUrlRequest) => http.post<ForwardPlay>('/video/forward/urls', req),
  sessions: () => http.get<ForwardSession[]>('/video/forward/sessions'),
}
