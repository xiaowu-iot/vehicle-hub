import type { Id, Instant } from './common'

export type ChatProtocol = 'OPENAI' | 'ANTHROPIC'

export interface ModelView {
  id: Id
  name: string
  protocol: ChatProtocol
  baseUrl: string | null
  apiKey: string | null
  apiKeyConfigured: boolean
  model: string
  temperature: number | null
  timeoutSeconds: number
  maxTokens: number
  useForChat: boolean
  useForVision: boolean
  enabled: boolean
  remark: string | null
  createdAt: Instant
  updatedAt: Instant
}

export interface ModelForm {
  name: string
  protocol: ChatProtocol
  baseUrl: string
  apiKey: string
  model: string
  temperature: number
  timeoutSeconds: number
  maxTokens: number
  useForChat: boolean
  useForVision: boolean
  enabled: boolean
  remark: string
}

export interface ModelExample {
  provider: string
  protocol: ChatProtocol
  baseUrl: string
  models: string[]
  vision: boolean
  note: string | null
}

export interface ModelTestResult {
  success: boolean
  latencyMs: number
  model: string | null
  reply: string | null
  error: string | null
}

export type ActionStatus = 'PENDING' | 'EXECUTING' | 'SUCCEEDED' | 'FAILED' | 'REJECTED' | 'EXPIRED'

/** Agent 生成的待确认动作：写操作一律要人点确认 */
export interface ActionView {
  id: Id
  tool: string
  title: string
  detail: string | null
  payload: Record<string, unknown> | null
  editableFields: string[]
  permission: string | null
  status: ActionStatus
  source: 'AGENT' | 'MCP' | string
  userId: Id | null
  username: string | null
  conversationId: Id | null
  refKey: string | null
  expiresAt: Instant | null
  decidedBy: string | null
  decidedAt: Instant | null
  success: boolean | null
  result: unknown
  createdAt: Instant
}

/** 对话 SSE 事件（后端 AgentEvent，event 名即 type） */
export type AgentEvent =
  | { type: 'start'; conversationId: Id; title: string }
  | { type: 'delta'; step: number; text: string }
  | { type: 'tool_call'; step: number; callId: string; tool: string; arguments: unknown }
  | {
      type: 'tool_result'
      step: number
      callId: string
      tool: string
      outcome: 'DATA' | 'ACTION' | 'ERROR'
      summary: string
      action: ActionView | null
      durationMs: number
    }
  | { type: 'final'; stop: string; text: string; steps: number; inputTokens: number; outputTokens: number }
  | { type: 'error'; code: number; message: string }
  | { type: 'done' }

export interface ConversationView {
  id: Id
  title: string
  messageCount: number
  inputTokens: number
  outputTokens: number
  lastActiveAt: Instant
  createdAt: Instant
}

export interface MessageView {
  id: Id
  seq: number
  role: 'USER' | 'ASSISTANT' | 'TOOL'
  content: string | null
  toolCalls: { id: string; name: string; arguments: unknown }[] | null
  toolCallId: string | null
  toolName: string | null
  error: boolean
  actionId: Id | null
  createdAt: Instant
}

export interface CallLogView {
  id: Id
  purpose: string
  profileId: Id | null
  protocol: string
  model: string
  userId: Id | null
  streamed: boolean
  success: boolean
  durationMs: number
  inputTokens: number
  outputTokens: number
  error: string | null
  occurredAt: Instant
}

export interface ToolLogView {
  id: Id
  source: string
  conversationId: Id | null
  userId: Id | null
  username: string | null
  tool: string
  arguments: string | null
  outcome: string
  summary: string | null
  durationMs: number
  occurredAt: Instant
}

// ---------------- 报文解读 ----------------

export interface PacketField {
  name: string
  offset: number
  length: number
  hex: string | null
  value: string | null
  problem: string | null
  children: PacketField[]
}

export interface PacketFrame {
  messageId: string | null
  messageName: string | null
  direction: string | null
  hex: string
  problems: string[]
  notes: string[]
  fields: PacketField[]
}

export interface PacketProtocol {
  id: string
  name: string
  standard: string
  description: string
}

export interface PacketExplanation {
  protocol: string
  protocolName: string
  candidates: { id: string; name: string; score: number }[]
  frames: PacketFrame[]
  /** 模型的解释（Markdown 文本）；没配模型或调用失败时为空，看 modelError */
  explanation: string | null
  modelError: string | null
}

// ---------------- 接入诊断 ----------------

export type DiagnosisKind = 'AUTO' | 'OFFLINE' | 'AUTH' | 'DRIFT'

export interface DiagnosisFinding {
  code: string
  severity: 'INFO' | 'WARN' | 'ERROR'
  title: string
  evidence: string | null
  suggestion: string | null
}

export interface DiagnosisResult {
  terminalId: string
  vehicleId: Id | null
  plateNo: string | null
  kind: DiagnosisKind
  conclusion: string
  findings: DiagnosisFinding[]
  explanation: string | null
  modelError: string | null
  diagnosedAt: Instant
}

// ---------------- 报警复核 ----------------

export type ReviewVerdict = 'REAL' | 'FALSE_ALARM' | 'UNCERTAIN'

export interface AlarmReview {
  id: Id
  alarmKey: string
  alarmNo: string | null
  safetyAlarmId: Id | null
  terminalId: string
  vehicleId: Id | null
  plateNo: string | null
  category: string | null
  typeName: string | null
  level: number
  imageCount: number
  status: 'DONE' | 'FAILED' | 'SKIPPED'
  verdict: ReviewVerdict | null
  confidence: number | null
  reason: string | null
  model: string | null
  error: string | null
  autoMarked: boolean
  occurredAt: Instant
  reviewedAt: Instant | null
}

// ---------------- 运维值守巡检 ----------------

export interface PatrolFinding {
  code: string
  severity: 'INFO' | 'WARN' | 'CRITICAL'
  title: string
  detail: string
  suggestions: { tool: string; title: string; args: unknown; refKey: string | null }[]
}

export interface PatrolView {
  id: Id
  startedAt: Instant
  finishedAt: Instant | null
  severity: string
  findingCount: number
  findings: PatrolFinding[] | null
  metrics: Record<string, unknown> | null
  analysis: string | null
  model: string | null
  actionIds: Id[]
}

// ---------------- MCP 密钥 ----------------

export interface McpKeyView {
  id: Id
  name: string
  keyPrefix: string
  /** 外部 Agent 用这把钥匙时以哪个用户的身份和权限访问 */
  userId: Id
  username: string | null
  allowWrite: boolean
  enabled: boolean
  expiresAt: Instant | null
  lastUsedAt: Instant | null
  createdBy: string | null
  remark: string | null
  createdAt: Instant
}

export interface McpKeyForm {
  name: string
  userId: Id | null
  allowWrite: boolean
  expiresAt: Instant | null
  remark: string
}

// ---------------- 功能状态 ----------------

export interface AiStatus {
  enabled: boolean
  chatReady: boolean
  visionReady: boolean
  mcpEnabled: boolean
  mcpVersion: string
  reviewEnabled: boolean
  patrolEnabled: boolean
  tools: { name: string; description: string; readOnly: boolean; permission: string | null }[]
}

// ---------------- 安全日报 ----------------

export interface ReportCount {
  name: string
  count: number
}

/** 日报里的数字由平台统计，模型只负责写成文字 */
export interface AiDailyReport {
  day: string
  facts: {
    day: string
    zone: string
    scope: string
    vehicleTotal: number
    onlineNow: number
    terminalsOnlineDay: number
    offlineEvents: number
    frequentOffline: ReportCount[]
    safetyAlarmTotal: number
    safetyByCategory: ReportCount[]
    safetyByType: ReportCount[]
    safetyTopVehicles: ReportCount[]
    platformAlarmTotal: number
    platformAlarmHandled: number
    platformByType: ReportCount[]
    review: {
      reviewed: number
      real: number
      falseAlarm: number
      uncertain: number
      autoMarked: number
      falseAlarmRate: number
    } | null
  }
  content: string | null
  model: string | null
  generatedAt: Instant | null
  persisted: boolean
}
