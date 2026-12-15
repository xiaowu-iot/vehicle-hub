import type { RouteRecordRaw, RouteRecordSingleView } from 'vue-router'

/** 菜单分组：只做导航结构，页面本身都是一级路由（见 utils/url.ts 的说明） */
export interface MenuGroup {
  key: string
  /** 文案键，渲染时用 t() 翻译 */
  title: string
  icon: string
  children: RouteRecordRaw[]
}

export type MenuEntry = RouteRecordRaw | MenuGroup

export function isGroup(entry: MenuEntry): entry is MenuGroup {
  return 'children' in entry && !('component' in entry) && 'key' in entry
}

/** 路由名 `alarm-rules` 转成菜单文案键 `menu.alarmRules`（文案在各语言的 menu.ts） */
const camel = (key: string) => key.replace(/-([a-z0-9])/g, (_, c: string) => c.toUpperCase())

const page = (
  path: string,
  name: string,
  component: RouteRecordSingleView['component'],
  permission?: string | string[],
  icon?: string,
): RouteRecordSingleView => ({
  path,
  name,
  component,
  meta: { title: `menu.${camel(name)}`, permission, icon },
})

/** 后台菜单（顺序即菜单顺序） */
export const menu: MenuEntry[] = [
  page(
    '/dashboard',
    'dashboard',
    () => import('@/views/dashboard/DashboardView.vue'),
    'monitor:view',
    'HomeFilled',
  ),
  page('/monitor', 'monitor', () => import('@/views/monitor/MonitorView.vue'), 'monitor:view', 'Location'),
  page('/track', 'track', () => import('@/views/track/TrackView.vue'), 'track:view', 'Guide'),
  page(
    '/video',
    'video',
    () => import('@/views/video/VideoView.vue'),
    ['video:live', 'video:playback'],
    'VideoCamera',
  ),
  {
    key: 'alarm',
    title: 'menu.group.alarm',
    icon: 'Bell',
    children: [
      page('/alarms', 'alarms', () => import('@/views/alarm/AlarmListView.vue'), 'alarm:view'),
      page(
        '/safety-alarms',
        'safety-alarms',
        () => import('@/views/alarm/SafetyAlarmView.vue'),
        'alarm:view',
      ),
      page('/alarm-rules', 'alarm-rules', () => import('@/views/alarm/AlarmRuleView.vue'), 'rule:manage'),
      page('/fences', 'fences', () => import('@/views/alarm/FenceView.vue'), 'fence:manage'),
      page('/notify', 'notify', () => import('@/views/alarm/NotifyView.vue'), 'rule:manage'),
    ],
  },
  {
    key: 'ledger',
    title: 'menu.group.ledger',
    icon: 'Files',
    children: [
      page('/vehicles', 'vehicles', () => import('@/views/ledger/VehicleView.vue'), 'vehicle:view'),
      page('/terminals', 'terminals', () => import('@/views/ledger/TerminalView.vue'), 'device:view'),
      page('/gb-devices', 'gb-devices', () => import('@/views/ledger/GbDeviceView.vue'), 'device:view'),
      page(
        '/terminal-models',
        'terminal-models',
        () => import('@/views/ledger/TerminalModelView.vue'),
        'device:view',
      ),
      page('/sim-cards', 'sim-cards', () => import('@/views/ledger/SimCardView.vue'), 'device:view'),
      page('/drivers', 'drivers', () => import('@/views/ledger/DriverView.vue'), 'vehicle:view'),
      page(
        '/registrations',
        'registrations',
        () => import('@/views/ledger/RegistrationView.vue'),
        'device:manage',
      ),
      page(
        '/sensor-templates',
        'sensor-templates',
        () => import('@/views/ledger/SensorTemplateView.vue'),
        'device:view',
      ),
    ],
  },
  {
    key: 'device-data',
    title: 'menu.group.deviceData',
    icon: 'DataLine',
    children: [
      page('/sessions', 'sessions', () => import('@/views/device/SessionView.vue'), 'device:view'),
      page('/history-data', 'history-data', () => import('@/views/device/HistoryDataView.vue'), 'track:view'),
      page('/media-files', 'media-files', () => import('@/views/device/MediaFileView.vue'), 'monitor:view'),
      page(
        '/energy-records',
        'energy-records',
        () => import('@/views/device/EnergyRecordView.vue'),
        'monitor:view',
      ),
      page(
        '/driver-events',
        'driver-events',
        () => import('@/views/device/DriverEventView.vue'),
        'vehicle:view',
      ),
    ],
  },
  {
    key: 'command',
    title: 'menu.group.command',
    icon: 'Promotion',
    children: [
      page(
        '/command-send',
        'command-send',
        () => import('@/views/command/CommandSendView.vue'),
        'command:send',
      ),
      page('/commands', 'commands', () => import('@/views/command/CommandRecordView.vue'), 'command:send'),
    ],
  },
  {
    key: 'integration',
    title: 'menu.group.integration',
    icon: 'Connection',
    children: [
      page(
        '/push-targets',
        'push-targets',
        () => import('@/views/integration/PushTargetView.vue'),
        'push:view',
      ),
      page(
        '/push-subscriptions',
        'push-subscriptions',
        () => import('@/views/integration/PushSubscriptionView.vue'),
        'push:view',
      ),
      page(
        '/push-deliveries',
        'push-deliveries',
        () => import('@/views/integration/PushDeliveryView.vue'),
        'push:view',
      ),
      page('/forward', 'forward', () => import('@/views/integration/ForwardView.vue'), 'forward:manage'),
      page(
        '/jt809-links',
        'jt809-links',
        () => import('@/views/integration/Jt809LinkView.vue'),
        'jt809:view',
      ),
      page(
        '/jt809-events',
        'jt809-events',
        () => import('@/views/integration/Jt809EventView.vue'),
        'jt809:view',
      ),
      page(
        '/jt809-subordinates',
        'jt809-subordinates',
        () => import('@/views/integration/Jt809SubordinateView.vue'),
        'jt809:view',
      ),
      page(
        '/gb-cascade',
        'gb-cascade',
        () => import('@/views/integration/GbCascadeView.vue'),
        'gbcascade:view',
      ),
      page('/video-forward', 'video-forward', () => import('@/views/video/VideoForwardView.vue'), [
        'video:live',
        'setting:manage',
      ]),
      page(
        '/open-tokens',
        'open-tokens',
        () => import('@/views/integration/OpenTokenView.vue'),
        'openapi:manage',
      ),
    ],
  },
  page('/reports', 'reports', () => import('@/views/report/ReportView.vue'), 'report:view', 'TrendCharts'),
  {
    key: 'ai',
    title: 'menu.group.ai',
    icon: 'MagicStick',
    children: [
      page('/ai-inspect', 'ai-inspect', () => import('@/views/ai/PacketInspectView.vue'), 'ai:use'),
      page('/ai-inspections', 'ai-inspections', () => import('@/views/ai/InspectionView.vue'), 'ai:use'),
      page('/ai-models', 'ai-models', () => import('@/views/ai/ModelSettingView.vue'), 'ai:manage'),
      page('/mcp-keys', 'mcp-keys', () => import('@/views/ai/McpKeyView.vue'), 'agent:manage'),
    ],
  },
  {
    key: 'system',
    title: 'menu.group.system',
    icon: 'Setting',
    children: [
      page('/orgs', 'orgs', () => import('@/views/system/OrgView.vue'), 'org:view'),
      page('/users', 'users', () => import('@/views/system/UserView.vue'), 'user:view'),
      page('/roles', 'roles', () => import('@/views/system/RoleView.vue'), ['role:manage', 'user:view']),
      page('/settings', 'settings', () => import('@/views/system/SettingView.vue'), 'setting:manage'),
      page('/gb28181', 'gb28181', () => import('@/views/system/Gb28181SettingView.vue'), 'setting:manage'),
      page(
        '/platform-monitor',
        'platform-monitor',
        () => import('@/views/ops/PlatformMonitorView.vue'),
        'ops:view',
      ),
      page('/ota', 'ota', () => import('@/views/system/OtaView.vue'), 'device:manage'),
      page('/audit-logs', 'audit-logs', () => import('@/views/system/AuditLogView.vue'), 'audit:view'),
      page('/login-logs', 'login-logs', () => import('@/views/system/LoginLogView.vue'), 'audit:view'),
    ],
  },
]

/** 展平成路由表 */
export const menuRoutes: RouteRecordRaw[] = menu.flatMap((e) => (isGroup(e) ? e.children : [e]))
