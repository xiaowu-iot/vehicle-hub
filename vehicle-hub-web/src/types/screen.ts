import type { HandleStatus } from './alarm'
import type { Id, Instant } from './common'
import type { MonitorSummary } from './monitor'

/** 监控大屏统计（后端 ScreenService.ScreenStats） */
export interface ScreenStats {
  vehicles: MonitorSummary
  today: {
    mileageKm: number
    driveSeconds: number
    /** 今天有里程的车辆数 */
    activeVehicles: number
    alarms: number
    activeAlarms: number
    unhandled: number
    /** 处置率 0~100 */
    handleRate: number
    safetyAlarms: number
    media: number
    /** 今日里程的计算时间 */
    mileageAt: Instant | null
  }
  alarmLevels: { level: number; count: number }[]
  alarmTypes: { key: string; label: string | null; count: number }[]
  /** 今天 0~23 点每小时的报警数 */
  hourlyAlarms: number[]
  topMileage: { vehicleId: Id; plateNo: string; mileageKm: number; maxSpeed: number }[]
  generatedAt: Instant
}

export interface ScreenBriefing {
  text: string
  /** 是否由模型生成（false 为模板） */
  ai: boolean
  model: string | null
  generatedAt: Instant
}

export type AdviceRisk = 'LOW' | 'MEDIUM' | 'HIGH'

export interface AlarmAdvice {
  alarmId: Id
  risk: AdviceRisk
  result: Exclude<HandleStatus, 'UNHANDLED'>
  summary: string
  steps: string[]
  remark: string
  /** 给驾驶员的语音提醒，不需要时为空 */
  driverMessage: string | null
  /** 是否由模型生成（false 为规则） */
  ai: boolean
  model: string | null
  generatedAt: Instant
}

/** 大屏视频窗的模式 */
export type VideoMode = 'live' | 'playback'
