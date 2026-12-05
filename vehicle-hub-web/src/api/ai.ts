/** AI 模块接口（vehicle-hub-ai）：对话、辅助功能、报警复核、巡检、模型、MCP 密钥、日志 */
import type { Id, Page, PageParams } from '@/types/common'
import type {
  ActionStatus,
  ActionView,
  AgentEvent,
  AiStatus,
  AlarmReview,
  CallLogView,
  ConversationView,
  DiagnosisKind,
  DiagnosisResult,
  McpKeyForm,
  McpKeyView,
  MessageView,
  ModelExample,
  ModelForm,
  ModelTestResult,
  ModelView,
  PacketExplanation,
  PacketProtocol,
  PatrolView,
  AiDailyReport,
  ReviewVerdict,
  ToolLogView,
} from '@/types/ai'
import { postSse } from '@/utils/sse'
import { http } from './http'

/** 模型调用可能要几十秒 */
const MODEL_TIMEOUT = 180_000

export const aiApi = {
  status: () => http.get<AiStatus>('/ai/status', undefined, { silent: true }),

  // ---------------- 对话 ----------------
  /** SSE：event 名即事件类型，data 是事件 JSON */
  chat: (
    req: { conversationId?: Id; message: string },
    onEvent: (e: AgentEvent) => void,
    signal?: AbortSignal,
  ) =>
    postSse(
      '/ai/chat',
      req,
      (m) => {
        try {
          onEvent({ type: m.event, ...(JSON.parse(m.data) as object) } as AgentEvent)
        } catch {
          // 无法解析的事件忽略
        }
      },
      signal,
    ),
  conversations: (q: PageParams) => http.get<Page<ConversationView>>('/ai/conversations', q),
  messages: (id: Id) => http.get<MessageView[]>(`/ai/conversations/${id}/messages`),
  removeConversation: (id: Id) => http.delete(`/ai/conversations/${id}`),

  // ---------------- 待确认动作 ----------------
  actions: (q: { status?: ActionStatus; tool?: string } & PageParams) =>
    http.get<Page<ActionView>>('/ai/actions', q),
  action: (id: Id) => http.get<ActionView>(`/ai/actions/${id}`),
  confirmAction: (id: Id, overrides?: Record<string, unknown>) =>
    http.post<ActionView>(`/ai/actions/${id}/confirm`, { overrides: overrides ?? null }, { timeout: 60_000 }),
  rejectAction: (id: Id, reason?: string) => http.post<ActionView>(`/ai/actions/${id}/reject`, { reason }),

  // ---------------- 辅助功能 ----------------
  packetProtocols: () => http.get<PacketProtocol[]>('/ai/packets/protocols'),
  explainPacket: (hex: string, protocol?: string, explain = true) =>
    http.post<PacketExplanation>(
      '/ai/packets/explain',
      { hex, protocol, explain },
      { timeout: MODEL_TIMEOUT },
    ),
  diagnose: (
    target: { vehicleId?: Id; plateNo?: string; terminalId?: string },
    kind: DiagnosisKind = 'AUTO',
    explain = true,
  ) => http.post<DiagnosisResult>('/ai/diagnoses', { ...target, kind, explain }, { timeout: MODEL_TIMEOUT }),
  draftPostQueryAnswer: (eventId: Id) =>
    http.post<ActionView>(`/ai/post-queries/${eventId}/draft`, undefined, { timeout: MODEL_TIMEOUT }),

  // ---------------- 报警复核 ----------------
  reviews: (
    q: {
      verdict?: ReviewVerdict
      autoMarked?: boolean
      terminalId?: string
      from?: string
      to?: string
    } & PageParams,
  ) => http.get<Page<AlarmReview>>('/ai/alarm-reviews', q),
  review: (alarmKey: string) =>
    http.get<AlarmReview>(`/ai/alarm-reviews/${encodeURIComponent(alarmKey)}`, undefined, { silent: true }),
  rerunReview: (alarmKey: string) =>
    http.post<AlarmReview>(`/ai/alarm-reviews/${encodeURIComponent(alarmKey)}/rerun`, undefined, {
      timeout: MODEL_TIMEOUT,
    }),

  // ---------------- 安全日报 ----------------
  dailyReports: (q: PageParams) => http.get<Page<AiDailyReport>>('/ai/reports', q),
  dailyReport: (day: string) =>
    http.get<AiDailyReport>(`/ai/reports/${day}`, undefined, { timeout: MODEL_TIMEOUT }),
  generateDailyReport: (day: string) =>
    http.post<AiDailyReport>('/ai/reports/generate', undefined, { params: { day }, timeout: MODEL_TIMEOUT }),

  // ---------------- 运维值守巡检 ----------------
  patrols: (q: { onlyProblems?: boolean } & PageParams) => http.get<Page<PatrolView>>('/ai/patrols', q),
  patrol: (id: Id) => http.get<PatrolView>(`/ai/patrols/${id}`),
  runPatrol: () => http.post<PatrolView>('/ai/patrols/run', undefined, { timeout: MODEL_TIMEOUT }),

  // ---------------- 模型档案 ----------------
  models: () => http.get<ModelView[]>('/ai/models'),
  modelExamples: () => http.get<ModelExample[]>('/ai/models/examples'),
  createModel: (form: ModelForm) => http.post<ModelView>('/ai/models', form),
  updateModel: (id: Id, form: ModelForm) => http.put<ModelView>(`/ai/models/${id}`, form),
  removeModel: (id: Id) => http.delete(`/ai/models/${id}`),
  testModel: (id: Id) =>
    http.post<ModelTestResult>(`/ai/models/${id}/test`, undefined, { timeout: MODEL_TIMEOUT }),

  // ---------------- 日志 ----------------
  callLogs: (q: { purpose?: string; success?: boolean; from?: string; to?: string } & PageParams) =>
    http.get<Page<CallLogView>>('/ai/call-logs', q),
  toolLogs: (q: { source?: string; tool?: string; from?: string; to?: string } & PageParams) =>
    http.get<Page<ToolLogView>>('/ai/tool-logs', q),

  // ---------------- MCP 密钥 ----------------
  mcpKeys: () => http.get<McpKeyView[]>('/ai/mcp-keys'),
  createMcpKey: (form: McpKeyForm) => http.post<{ info: McpKeyView; key: string }>('/ai/mcp-keys', form),
  setMcpKeyEnabled: (id: Id, enabled: boolean) =>
    http.post<McpKeyView>(`/ai/mcp-keys/${id}/${enabled ? 'enable' : 'disable'}`),
  removeMcpKey: (id: Id) => http.delete(`/ai/mcp-keys/${id}`),
}
