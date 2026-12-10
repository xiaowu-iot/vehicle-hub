<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { simCardApi, terminalApi, terminalModelApi } from '@/api/ledger'
import { useTable } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { useOrgStore } from '@/stores/org'
import type { Id } from '@/types/common'
import type {
  SimView,
  TerminalForm,
  TerminalModelView,
  TerminalQuery,
  TerminalView,
  VideoChannel,
} from '@/types/ledger'
import {
  ACCESS_PROTOCOLS,
  deviceStatus,
  protocols,
  SAFETY_DIALECTS,
  VERSIONS_BY_PROTOCOL,
} from '@/utils/dicts'
import { formatTime } from '@/utils/format'
import { channelRange, clearVideoChannelCache } from '@/composables/useVideoChannels'
import VideoChannelEditor from '@/components/ledger/VideoChannelEditor.vue'
import OrgTreeSelect from '@/components/common/OrgTreeSelect.vue'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import TablePager from '@/components/common/TablePager.vue'
import ImportDialog from '@/components/common/ImportDialog.vue'
import RawMessageDialog from '@/components/monitor/RawMessageDialog.vue'
import CommandDialog from '@/components/command/CommandDialog.vue'
import TerminalOpsDrawer from '@/components/terminal-ops/TerminalOpsDrawer.vue'

const { t } = useI18n()
const org = useOrgStore()
const models = shallowRef<TerminalModelView[]>([])
const sims = shallowRef<SimView[]>([])
const table = useTable((q) => terminalApi.page(q), {
  keyword: '',
  orgId: undefined,
  status: undefined,
  protocol: undefined,
  bound: undefined,
  modelId: undefined,
} as TerminalQuery)

const dialog = useFormDialog<TerminalForm>({
  terminalId: '',
  protocol: 'JT808',
  protocolVersion: '',
  safetyDialect: '',
  deviceNo: '',
  makerId: '',
  imei: '',
  firmwareVersion: '',
  modelId: null,
  simCardId: null,
  status: 'ACTIVE',
  orgId: '',
  remark: '',
  videoChannels: null,
  videoChannelList: null,
})
const rules = computed<FormRules>(() => ({
  terminalId: [
    { required: true, message: t('ledger.terminal.terminalNoRequired') },
    { pattern: /^[0-9A-Za-z]+$/, message: t('ledger.rule.alnum') },
  ],
  orgId: [{ required: true, message: t('ledger.rule.orgRequired') }],
}))

// 后端按中文列名解析导入文件，列名必须保持中文
/** 导入的列名：后端中英文表头都认 */
const IMPORT_HEADERS = computed(() => t('ledger.import.headers.terminal'))

const importVisible = ref(false)
const rawTerminal = ref<string | null>(null)
const rawVisible = ref(false)
const command = reactive({ visible: false, terminalId: '' as string })
const ops = reactive({
  visible: false,
  terminal: null as TerminalView | null,
  tab: undefined as string | undefined,
})
const bind = reactive({
  visible: false,
  terminal: null as TerminalView | null,
  vehicleId: undefined as Id | undefined,
  primary: false,
  saving: false,
})

/** 只列终端接入协议；版本随协议变 */
const accessProtocols = computed(() => protocols.options.filter((o) => ACCESS_PROTOCOLS.includes(o.value)))
const versionOptions = computed(() => VERSIONS_BY_PROTOCOL[dialog.form.protocol] ?? [])
const modelDialect = computed(() => {
  const code = models.value.find((m) => m.id === dialog.form.modelId)?.safetyDialect
  return SAFETY_DIALECTS.find((d) => d.value === code)?.label
})
/** 型号里配的通道（没配为空数组） */
const modelChannels = computed(
  () => models.value.find((m) => m.id === dialog.form.modelId)?.videoChannelList ?? [],
)
/** 按型号时的说明：型号里配的通道，或默认 1~4 路 */
const channelsByModelText = computed(() =>
  modelChannels.value.length
    ? t('ledger.terminal.channelsByModel', { list: channelText(modelChannels.value) })
    : t('ledger.terminal.channelsDefault'),
)
/** 切到「按型号」前勾的通道，切回「单独配置」时恢复 */
let lastCustom: VideoChannel[] | null = null
/** 通道来源：按型号（videoChannelList 为空）/ 自定义 */
const channelMode = computed({
  get: () => (dialog.form.videoChannelList == null ? 'model' : 'custom'),
  set: (mode: 'model' | 'custom') => {
    if (mode === 'model') {
      lastCustom = dialog.form.videoChannelList
      dialog.form.videoChannelList = null
      return
    }
    dialog.form.videoChannelList =
      dialog.form.videoChannelList ??
      lastCustom ??
      (modelChannels.value.length ? modelChannels.value.map((c) => ({ ...c })) : channelRange(4))
  },
})

function channelText(list: VideoChannel[]) {
  return list.map((c) => (c.ptz ? t('ledger.channels.withPtz', { n: c.no }) : c.no)).join(', ')
}

/** 列表里通道数的悬停提示：具体通道号，来自型号的注明 */
function channelTitle(row: TerminalView) {
  const list = row.resolvedChannels ?? []
  const text = list.length ? channelText(list) : t('ledger.channels.none')
  return row.videoChannelList == null ? `${t('ledger.terminal.channelsInherited')}: ${text}` : text
}
/** 正在编辑的终端（打开视频配置用） */
const editingRow = ref<TerminalView | null>(null)

function onProtocolChange() {
  if (dialog.form.protocolVersion && !versionOptions.value.includes(dialog.form.protocolVersion))
    dialog.form.protocolVersion = ''
  if (dialog.form.protocol !== 'JT808') dialog.form.safetyDialect = ''
}

const modelName = (id: Id | null) => {
  const m = models.value.find((x) => x.id === id)
  return m ? `${m.maker} ${m.model}` : '—'
}

async function searchSims(keyword: string) {
  sims.value = (await simCardApi.page({ keyword: keyword || undefined, page: 1, size: 30 })).items
}

function create() {
  lastCustom = null
  dialog.open()
}

function edit(row: TerminalView) {
  lastCustom = null
  dialog.open(row.id, {
    terminalId: row.terminalId,
    protocol: row.protocol,
    protocolVersion: row.protocolVersion ?? '',
    safetyDialect: row.safetyDialect ?? '',
    deviceNo: row.deviceNo ?? '',
    makerId: row.makerId ?? '',
    imei: row.imei ?? '',
    firmwareVersion: row.firmwareVersion ?? '',
    modelId: row.modelId,
    simCardId: row.simCardId,
    status: row.status,
    orgId: row.orgId,
    remark: row.remark ?? '',
    // 只配了数量的老数据，后端按 1~N 给出列表，保存后就是列表
    videoChannels: null,
    videoChannelList: row.videoChannelList ? row.videoChannelList.map((c) => ({ ...c })) : null,
  })
  editingRow.value = row
  if (row.simCardId && row.simNo) {
    sims.value = [{ id: row.simCardId, iccid: row.simNo, msisdn: row.simNo } as SimView]
  }
}

async function save() {
  if (await dialog.submit((form, id) => (id ? terminalApi.update(id, form) : terminalApi.create(form)))) {
    clearVideoChannelCache()
    void table.load()
  }
}

async function remove(row: TerminalView) {
  if (
    await confirmAction(
      t('ledger.terminal.confirmRemove', { id: row.terminalId }),
      () => terminalApi.remove(row.id),
      { danger: true },
    )
  )
    void table.load()
}

async function resetAuth(row: TerminalView) {
  await confirmAction(
    t('ledger.terminal.confirmResetAuth', { id: row.terminalId }),
    () => terminalApi.resetAuth(row.id),
    { danger: true },
  )
}

async function unbind(row: TerminalView) {
  if (
    await confirmAction(t('ledger.terminal.confirmUnbind', { id: row.terminalId, plate: row.plateNo }), () =>
      terminalApi.unbind(row.id),
    )
  )
    void table.load()
}

function openBind(row: TerminalView) {
  Object.assign(bind, { visible: true, terminal: row, vehicleId: undefined, primary: false })
}

async function doBind() {
  if (!bind.terminal || !bind.vehicleId) {
    ElMessage.warning(t('ledger.terminal.selectVehicle'))
    return
  }
  bind.saving = true
  try {
    await terminalApi.bind(bind.terminal.id, bind.vehicleId, bind.primary)
    ElMessage.success(t('ledger.terminal.bindSuccess'))
    bind.visible = false
    void table.load()
  } finally {
    bind.saving = false
  }
}

function openOps(row: TerminalView, tab?: string) {
  Object.assign(ops, { visible: true, terminal: row, tab })
}

function showRaw(row: TerminalView) {
  rawTerminal.value = row.terminalId
  rawVisible.value = true
}

onMounted(async () => {
  models.value = await terminalModelApi.list().catch(() => [])
})
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item>
          <el-input v-model="table.query.keyword" :placeholder="t('ledger.terminal.keyword')" clearable />
        </el-form-item>
        <el-form-item><OrgTreeSelect v-model="table.query.orgId" /></el-form-item>
        <el-form-item>
          <el-select v-model="table.query.protocol" :placeholder="t('ledger.field.protocol')" clearable>
            <el-option v-for="o in accessProtocols" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.status" :placeholder="t('common.label.status')" clearable>
            <el-option v-for="o in deviceStatus.options" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.bound" :placeholder="t('ledger.terminal.binding')" clearable>
            <el-option :label="t('ledger.terminal.bound')" :value="true" />
            <el-option :label="t('ledger.field.unbound')" :value="false" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select
            v-model="table.query.modelId"
            :placeholder="t('ledger.field.terminalModel')"
            clearable
            filterable
          >
            <el-option v-for="m in models" :key="m.id" :label="`${m.maker} ${m.model}`" :value="m.id" />
          </el-select>
        </el-form-item>
        <el-button type="primary" native-type="submit">
          <el-icon><Search /></el-icon>
          {{ t('common.action.search') }}
        </el-button>
        <el-button @click="table.reset()">{{ t('common.action.reset') }}</el-button>
      </el-form>
    </div>
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <div class="vh-toolbar__left">
          <el-button v-permission="'device:manage'" type="primary" @click="create">
            <el-icon><Plus /></el-icon>
            {{ t('ledger.terminal.add') }}
          </el-button>
          <el-button v-permission="'device:manage'" @click="importVisible = true">
            <el-icon><Upload /></el-icon>
            {{ t('common.action.import') }}
          </el-button>
          <el-button @click="terminalApi.export(table.query)">
            <el-icon><Download /></el-icon>
            {{ t('common.action.export') }}
          </el-button>
        </div>
      </div>
      <el-table v-loading="table.loading" :data="table.rows" row-key="id">
        <el-table-column :label="t('ledger.field.terminalNo')" min-width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.field.protocol')" width="130">
          <template #default="{ row }">
            {{ protocols.label(row.protocol) }}
            <span v-if="row.protocolVersion" class="muted">/ {{ row.protocolVersion }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.field.model')" min-width="130">
          <template #default="{ row }">{{ modelName(row.modelId) }}</template>
        </el-table-column>
        <el-table-column prop="simNo" :label="t('ledger.terminal.sim')" width="130" />
        <el-table-column :label="t('ledger.terminal.videoChannels')" width="110">
          <template #default="{ row }">
            <span
              v-if="row.resolvedChannels != null"
              :class="{ muted: row.videoChannelList == null }"
              :title="channelTitle(row as TerminalView)"
            >
              {{ t('ledger.terminal.channelCount', { n: row.resolvedChannels.length }) }}
              <el-icon v-if="row.resolvedChannels.some((c: VideoChannel) => c.ptz)" class="ptz-mark">
                <Aim />
              </el-icon>
            </span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.terminal.boundVehicle')" width="130">
          <template #default="{ row }">
            <span v-if="row.plateNo">
              {{ row.plateNo }}
              <el-tag v-if="row.primaryTerminal" size="small" class="ml-6">
                {{ t('ledger.terminal.primaryShort') }}
              </el-tag>
            </span>
            <span v-else class="muted">{{ t('ledger.field.unbound') }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.org')" min-width="120">
          <template #default="{ row }">{{ org.nameOf(row.orgId) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.status')" width="80">
          <template #default="{ row }">
            <el-tag :type="deviceStatus.type(row.status)" size="small">
              {{ deviceStatus.label(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.terminal.auth')" width="70">
          <template #default="{ row }">
            <el-tag :type="row.authorized ? 'success' : 'info'" size="small">
              {{ row.authorized ? t('ledger.terminal.registered') : t('ledger.terminal.unregistered') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.terminal.registeredAt')" width="160">
          <template #default="{ row }">{{ formatTime(row.registeredAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="300" fixed="right">
          <template #default="{ row }">
            <el-button v-permission="'device:manage'" link type="primary" @click="edit(row as TerminalView)">
              {{ t('common.action.edit') }}
            </el-button>
            <template v-if="row.vehicleId">
              <el-button
                v-permission="['vehicle:manage']"
                link
                type="primary"
                @click="unbind(row as TerminalView)"
              >
                {{ t('ledger.terminal.unbind') }}
              </el-button>
            </template>
            <el-button
              v-else
              v-permission="['vehicle:manage']"
              link
              type="primary"
              @click="openBind(row as TerminalView)"
            >
              {{ t('ledger.terminal.bindVehicle') }}
            </el-button>
            <el-button
              v-permission="'command:send'"
              link
              type="primary"
              @click="Object.assign(command, { visible: true, terminalId: row.terminalId })"
            >
              {{ t('ledger.terminal.command') }}
            </el-button>
            <el-button
              v-if="row.protocol === 'JT808'"
              v-permission="'command:send'"
              link
              type="primary"
              @click="openOps(row as TerminalView)"
            >
              {{ t('ledger.terminal.ops') }}
            </el-button>
            <el-dropdown trigger="click">
              <el-button link type="primary">
                {{ t('common.action.more') }}
                <el-icon><ArrowDown /></el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item @click="showRaw(row as TerminalView)">
                    {{ t('ledger.terminal.rawMessages') }}
                  </el-dropdown-item>
                  <el-dropdown-item v-permission="'device:manage'" @click="resetAuth(row as TerminalView)">
                    {{ t('ledger.terminal.resetAuth') }}
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-permission="'device:manage'"
                    divided
                    @click="remove(row as TerminalView)"
                  >
                    <span class="text-danger">{{ t('common.action.delete') }}</span>
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('ledger.terminal.edit') : t('ledger.terminal.add')"
      width="640px"
    >
      <el-form
        :ref="dialog.bindForm"
        :model="dialog.form"
        :rules="rules"
        label-width="96px"
        class="vh-grid-form"
      >
        <el-form-item :label="t('ledger.field.terminalNo')" prop="terminalId">
          <el-input
            v-model="dialog.form.terminalId"
            maxlength="32"
            :placeholder="t('ledger.terminal.idHint')"
          />
        </el-form-item>
        <el-form-item :label="t('ledger.terminal.accessProtocol')">
          <el-select v-model="dialog.form.protocol" @change="onProtocolChange">
            <el-option v-for="o in accessProtocols" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ledger.field.protocolVersion')">
          <el-select
            v-model="dialog.form.protocolVersion"
            clearable
            allow-create
            filterable
            :placeholder="t('ledger.field.autoDetect')"
          >
            <el-option
              v-for="v in versionOptions"
              :key="v"
              :label="`${protocols.label(dialog.form.protocol)}-${v}`"
              :value="v"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="dialog.form.protocol === 'JT808'" :label="t('ledger.field.regionalStandard')">
          <el-select
            v-model="dialog.form.safetyDialect"
            clearable
            :placeholder="
              modelDialect
                ? t('ledger.terminal.byModel', { dialect: modelDialect })
                : t('ledger.terminal.autoSafety')
            "
          >
            <el-option v-for="d in SAFETY_DIALECTS" :key="d.value" :label="d.label" :value="d.value" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ledger.field.terminalModel')">
          <el-select v-model="dialog.form.modelId" clearable filterable>
            <el-option v-for="m in models" :key="m.id" :label="`${m.maker} ${m.model}`" :value="m.id" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ledger.field.deviceNo')">
          <el-input v-model="dialog.form.deviceNo" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('ledger.terminal.makerId')">
          <el-input v-model="dialog.form.makerId" maxlength="32" />
        </el-form-item>
        <el-form-item label="IMEI"><el-input v-model="dialog.form.imei" maxlength="32" /></el-form-item>
        <el-form-item :label="t('ledger.terminal.firmware')">
          <el-input v-model="dialog.form.firmwareVersion" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('ledger.terminal.sim')">
          <el-select
            v-model="dialog.form.simCardId"
            clearable
            filterable
            remote
            :remote-method="searchSims"
            :placeholder="t('ledger.terminal.simSearch')"
          >
            <el-option v-for="s in sims" :key="s.id" :label="s.msisdn || s.iccid" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('common.label.status')">
          <el-select v-model="dialog.form.status">
            <el-option v-for="o in deviceStatus.options" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ledger.field.ownerOrg')" prop="orgId">
          <OrgTreeSelect v-model="dialog.form.orgId" :clearable="false" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')" class="full">
          <el-input v-model="dialog.form.remark" type="textarea" maxlength="255" />
        </el-form-item>
        <template v-if="dialog.form.protocol === 'JT808'">
          <el-divider content-position="left" class="full">{{ t('ledger.terminal.videoGroup') }}</el-divider>
          <el-form-item :label="t('ledger.terminal.videoChannels')" class="full">
            <div class="channels-field">
              <el-radio-group v-model="channelMode" size="small">
                <el-radio-button value="model">
                  {{ t('ledger.terminal.channelsFollowModel') }}
                </el-radio-button>
                <el-radio-button value="custom">{{ t('ledger.terminal.channelsCustom') }}</el-radio-button>
              </el-radio-group>
              <div v-if="channelMode === 'model'" class="form-hint">{{ channelsByModelText }}</div>
              <VideoChannelEditor
                v-else-if="dialog.form.videoChannelList"
                v-model="dialog.form.videoChannelList"
                :terminal-id="dialog.editing ? dialog.form.terminalId : undefined"
              />
              <div class="form-hint">{{ t('ledger.terminal.channelsHint') }}</div>
            </div>
          </el-form-item>
          <el-form-item v-if="dialog.editing && editingRow" v-permission="'command:send'">
            <el-button @click="openOps(editingRow, 'video')">
              <el-icon><VideoCamera /></el-icon>
              {{ t('ledger.terminal.openVideoConfig') }}
            </el-button>
            <div class="form-hint">{{ t('ledger.terminal.videoConfigHint') }}</div>
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="save">
          {{ t('common.action.save') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="bind.visible"
      :title="t('ledger.terminal.bindTitle', { id: bind.terminal?.terminalId ?? '' })"
      width="440px"
    >
      <el-form label-width="100px">
        <el-form-item :label="t('ledger.terminal.vehicle')">
          <VehicleSelect v-model="bind.vehicleId" />
        </el-form-item>
        <el-form-item :label="t('ledger.terminal.primary')">
          <el-switch v-model="bind.primary" />
          <span class="muted ml-6">{{ t('ledger.terminal.primaryHint') }}</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="bind.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="bind.saving" @click="doBind">
          {{ t('ledger.terminal.bind') }}
        </el-button>
      </template>
    </el-dialog>

    <ImportDialog
      v-model="importVisible"
      :title="t('ledger.terminal.importTitle')"
      :url="terminalApi.importUrl"
      :headers="IMPORT_HEADERS"
      @done="table.load()"
    />
    <RawMessageDialog v-model="rawVisible" :terminal-id="rawTerminal" />
    <CommandDialog v-model="command.visible" :terminal-id="command.terminalId" />
    <TerminalOpsDrawer v-model="ops.visible" :terminal="ops.terminal" :initial-tab="ops.tab" />
  </div>
</template>

<style scoped lang="scss">
.channels-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;
}

.ptz-mark {
  margin-left: 2px;
  color: var(--el-color-primary);
  vertical-align: -2px;
}

.form-hint {
  width: 100%;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary);
}
</style>
