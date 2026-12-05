/** 监控大屏接口：统计（平台 screen 包）、值班播报和报警处置建议（AI 模块，没有模型时用模板和规则） */
import type { Id } from '@/types/common'
import type { AlarmAdvice, ScreenBriefing, ScreenStats } from '@/types/screen'
import { http } from './http'

/** 模型调用可能要几十秒 */
const MODEL_TIMEOUT = 120_000

export const screenApi = {
  stats: () => http.get<ScreenStats>('/screen/stats', undefined, { silent: true }),
  briefing: () =>
    http.post<ScreenBriefing>('/screen/briefing', undefined, { timeout: MODEL_TIMEOUT, silent: true }),
  advice: (alarmId: Id, silent = false) =>
    http.post<AlarmAdvice>(`/screen/alarms/${alarmId}/advice`, undefined, { timeout: MODEL_TIMEOUT, silent }),
}
