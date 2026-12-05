import type { Id, ImportResult, Page, PageParams } from '@/types/common'
import type {
  DriverForm,
  DriverQuery,
  DriverView,
  PendingRegistration,
  RegistrationStatus,
  SensorField,
  SensorSource,
  SensorTemplateForm,
  SensorTemplateView,
  SimForm,
  SimQuery,
  SimView,
  TerminalForm,
  TerminalModelForm,
  TerminalModelView,
  TerminalQuery,
  TerminalView,
  VehicleForm,
  VehicleQuery,
  VehicleView,
} from '@/types/ledger'
import { downloadFile, http } from './http'

export type ExportFormat = 'xlsx' | 'csv'

/** 带导入导出的台账接口：车辆、终端、SIM 卡、驾驶员的形状完全一样 */
function ledger<V, F, Q extends object>(base: string, exportName: string) {
  return {
    page: (query: Q & PageParams) => http.get<Page<V>>(base, query),
    get: (id: Id) => http.get<V>(`${base}/${id}`),
    create: (form: F) => http.post<Id>(base, form),
    update: (id: Id, form: F) => http.put(`${base}/${id}`, form),
    remove: (id: Id) => http.delete(`${base}/${id}`),
    importUrl: `${base}/import`,
    import: (file: File, orgId?: Id) => http.upload<ImportResult>(`${base}/import`, file, { orgId }),
    export: (query: Q, format: ExportFormat = 'xlsx') =>
      downloadFile(`${base}/export`, { ...query, format }, `${exportName}.${format}`),
  }
}

export const vehicleApi = ledger<VehicleView, VehicleForm, VehicleQuery>('/vehicles', 'vehicles')

export const terminalApi = {
  ...ledger<TerminalView, TerminalForm, TerminalQuery>('/terminals', 'terminals'),
  bind: (id: Id, vehicleId: Id, primary?: boolean) =>
    http.post(`/terminals/${id}/bind`, { vehicleId, primary }),
  unbind: (id: Id) => http.post(`/terminals/${id}/unbind`),
  resetAuth: (id: Id) => http.post(`/terminals/${id}/reset-auth`),
}

export const simCardApi = ledger<SimView, SimForm, SimQuery>('/sim-cards', 'sim-cards')

export const driverApi = ledger<DriverView, DriverForm, DriverQuery>('/drivers', 'drivers')

export const terminalModelApi = {
  list: () => http.get<TerminalModelView[]>('/terminal-models'),
  create: (form: TerminalModelForm) => http.post<Id>('/terminal-models', form),
  update: (id: Id, form: TerminalModelForm) => http.put(`/terminal-models/${id}`, form),
  remove: (id: Id) => http.delete(`/terminal-models/${id}`),
}

export const registrationApi = {
  page: (query: { keyword?: string; status?: RegistrationStatus } & PageParams) =>
    http.get<Page<PendingRegistration>>('/registrations', query),
  approve: (id: Id, orgId: Id, createVehicle: boolean) =>
    http.post<Id>(`/registrations/${id}/approve`, { orgId, createVehicle }),
  reject: (id: Id) => http.post(`/registrations/${id}/reject`),
  remove: (id: Id) => http.delete(`/registrations/${id}`),
}

export const sensorTemplateApi = {
  list: () => http.get<SensorTemplateView[]>('/sensor-templates'),
  create: (form: SensorTemplateForm) => http.post<Id>('/sensor-templates', form),
  update: (id: Id, form: SensorTemplateForm) => http.put(`/sensor-templates/${id}`, form),
  remove: (id: Id) => http.delete(`/sensor-templates/${id}`),
  preview: (fields: SensorField[], source: SensorSource, selector: number, hex: string) =>
    http.post<Record<string, unknown>>(
      '/sensor-templates/preview',
      { fields, source, selector, hex },
      { silent: true },
    ),
}
