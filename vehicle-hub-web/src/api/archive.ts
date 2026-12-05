import type { Id, Page, PageParams } from '@/types/common'
import type {
  AttachmentView,
  DriverEventView,
  EnergyRecord,
  MediaFileView,
  RecordQuery,
  SafetyAlarmRecord,
} from '@/types/archive'
import type { SafetyCategory } from '@/types/monitor'
import { http } from './http'

/** 终端上来的设备数据：多媒体、主动安全记录和附件、新能源数据、插拔卡 */
export const archiveApi = {
  mediaFiles: (q: RecordQuery & PageParams) => http.get<Page<MediaFileView>>('/media-files', q),
  /** 文件内容地址（相对 /api/v1），用 fetchBlob / AuthImage 带令牌取 */
  mediaContentUrl: (id: Id) => `/media-files/${id}/content`,
  safetyAlarms: (q: RecordQuery & { category?: SafetyCategory } & PageParams) =>
    http.get<Page<SafetyAlarmRecord>>('/safety-alarms', q),
  safetyAlarmAttachments: (id: Id) => http.get<AttachmentView[]>(`/safety-alarms/${id}/attachments`),
  attachments: (q: RecordQuery & PageParams) => http.get<Page<AttachmentView>>('/attachments', q),
  attachmentContentUrl: (id: Id) => `/attachments/${id}/content`,
  energyRecords: (q: RecordQuery & PageParams) => http.get<Page<EnergyRecord>>('/energy-records', q),
  driverEvents: (q: RecordQuery & { driverId?: Id } & PageParams) =>
    http.get<Page<DriverEventView>>('/driver-events', q),
}
