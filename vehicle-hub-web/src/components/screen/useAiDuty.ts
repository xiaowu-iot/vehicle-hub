import { ref, shallowReactive, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { screenApi } from '@/api/screen'
import type { Id, Instant } from '@/types/common'
import type { AlarmAdvice } from '@/types/screen'
import { executeAdvice, type ScreenAlarm } from './screenAlarm'

/** 自动处置只碰这个级别及以下（1 提示 2 一般）；严重、紧急永远要人点 */
export const AUTO_MAX_LEVEL = 2
/** 待研判队列上限，报警风暴时丢掉最旧的 */
const MAX_QUEUE = 30
const STORAGE_DUTY = 'vh.screen.aiDuty'
const STORAGE_AUTO = 'vh.screen.aiAuto'

export interface DutyRecord {
  key: string
  at: Instant
  alarm: ScreenAlarm
  advice: AlarmAdvice
  /** AUTO 自动处置成功 / SUGGESTED 只给了建议 / FAILED 自动处置失败 */
  outcome: 'AUTO' | 'SUGGESTED' | 'FAILED'
  error?: string
}

/**
 * AI 值守：新报警进来时排队要处置建议（一次一条，不并发打模型），建议存起来供「AI 处置」直接用；
 * 打开「自动处置」后，提示、一般级别的报警按建议自动执行（处置记录带「AI 自动处置」前缀），严重、紧急只给建议。
 * 只在大屏打开期间工作，开关记在浏览器里。
 */
export function useAiDuty(options: {
  canHandle: () => boolean
  onAdvice?: (alarm: ScreenAlarm, advice: AlarmAdvice) => void
  onAutoHandled?: (alarm: ScreenAlarm, advice: AlarmAdvice) => void
}) {
  const { t } = useI18n()
  const enabled = ref(localStorage.getItem(STORAGE_DUTY) === '1')
  const autoExecute = ref(localStorage.getItem(STORAGE_AUTO) === '1')
  const advices = shallowReactive(new Map<Id, AlarmAdvice>())
  const records = ref<DutyRecord[]>([])
  const busy = ref(false)
  const queue: ScreenAlarm[] = []
  /** 排过队的报警（同一条报警的推送可能重复到达），只研判一次 */
  const seen = new Set<string>()

  watch(enabled, (v) => {
    localStorage.setItem(STORAGE_DUTY, v ? '1' : '0')
    if (!v) {
      queue.forEach((a) => seen.delete(String(a.id)))
      queue.length = 0
    }
  })
  watch(autoExecute, (v) => localStorage.setItem(STORAGE_AUTO, v ? '1' : '0'))

  function push(alarm: ScreenAlarm) {
    const key = String(alarm.id)
    if (!enabled.value || !options.canHandle() || alarm.handleStatus !== 'UNHANDLED' || seen.has(key)) return
    seen.add(key)
    if (seen.size > 2000) seen.delete(seen.values().next().value!)
    if (queue.length >= MAX_QUEUE) seen.delete(String(queue.shift()!.id))
    queue.push(alarm)
    void drain()
  }

  function record(r: Omit<DutyRecord, 'key' | 'at'>) {
    records.value = [
      { ...r, key: `${r.alarm.id}-${Date.now()}`, at: new Date().toISOString() },
      ...records.value,
    ].slice(0, 50)
  }

  async function drain() {
    if (busy.value) return
    busy.value = true
    try {
      let alarm: ScreenAlarm | undefined
      while (enabled.value && (alarm = queue.shift())) {
        let advice: AlarmAdvice
        try {
          advice = await screenApi.advice(alarm.id, true)
        } catch {
          continue
        }
        advices.set(alarm.id, advice)
        options.onAdvice?.(alarm, advice)
        if (autoExecute.value && alarm.level <= AUTO_MAX_LEVEL && alarm.handleStatus === 'UNHANDLED') {
          try {
            const r = await executeAdvice(alarm, {
              result: advice.result,
              remark: `${t('screen.duty.autoPrefix')}${advice.remark}`,
              driverMessage: advice.driverMessage,
              confirmToTerminal: false,
            })
            if (r.handled) {
              record({ alarm, advice, outcome: 'AUTO' })
              options.onAutoHandled?.(alarm, advice)
            } else {
              record({ alarm, advice, outcome: 'FAILED', error: r.error ?? undefined })
            }
          } catch (e) {
            record({ alarm, advice, outcome: 'FAILED', error: (e as Error).message })
          }
        } else {
          record({ alarm, advice, outcome: 'SUGGESTED' })
        }
      }
    } finally {
      busy.value = false
    }
  }

  /** 人工在弹窗里执行过的，记一笔 */
  function markManual(alarm: ScreenAlarm, advice: AlarmAdvice) {
    advices.set(alarm.id, advice)
    records.value = records.value.filter((r) => !(r.alarm.id === alarm.id && r.outcome === 'SUGGESTED'))
  }

  return { enabled, autoExecute, advices, records, busy, push, markManual }
}
