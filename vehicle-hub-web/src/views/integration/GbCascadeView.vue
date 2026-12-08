<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { FormRules } from 'element-plus'
import { gbCascadeApi } from '@/api/gbCascade'
import { useList } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { usePermission } from '@/composables/usePermission'
import { useInterval } from '@/composables/useInterval'
import { useOrgStore } from '@/stores/org'
import type {
  GbCascadeCatalogPreview,
  GbCascadeForm,
  GbCascadePlay,
  GbCascadeSipLine,
  GbCascadeStatus,
  GbCascadeView,
  UpstreamState,
} from '@/types/gbCascade'
import { allScope, scopeText } from '@/utils/integration'
import { formatRelative, formatTime } from '@/utils/format'
import VehicleScopeEditor from '@/components/integration/VehicleScopeEditor.vue'

/** 国标级联：作为下级平台注册到上级国标平台，车辆的 1078 视频通道作为国标通道报上去 */
const { t } = useI18n()
const org = useOrgStore()
void org.load()
const { can } = usePermission()
const list = useList(() => gbCascadeApi.list())
const status = ref<GbCascadeStatus | null>(null)

function refresh() {
  void gbCascadeApi
    .list()
    .then((r) => (list.rows = r))
    .catch(() => undefined)
  void gbCascadeApi
    .status()
    .then((s) => (status.value = s))
    .catch(() => undefined)
}
refresh()
useInterval(refresh, 10_000)

const GB_CODE = /^\d{20}$/
const dialog = useFormDialog<GbCascadeForm>({
  name: '',
  serverId: '',
  serverDomain: '',
  serverHost: '',
  serverPort: 5060,
  transport: 'UDP',
  localId: '',
  password: '',
  expires: 3600,
  keepaliveInterval: 60,
  keepaliveMaxMisses: 3,
  scope: allScope(),
  catalogMode: 'TREE',
  codePrefix: '',
  groupType: '215',
  orgType: '216',
  channelType: '131',
  catalogPerPacket: 8,
  rootName: '',
  subStream: true,
  enabled: true,
  remark: '',
})
const codeRule = { pattern: GB_CODE, message: t('gbCascade.rules.code') }
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('gbCascade.rules.name') }],
  serverId: [{ required: true, message: t('gbCascade.rules.code') }, codeRule],
  serverHost: [{ required: true, message: t('gbCascade.rules.host') }],
  localId: [{ required: true, message: t('gbCascade.rules.code') }, codeRule],
  codePrefix: [{ pattern: /^(\d{10})?$/, message: t('gbCascade.rules.prefix') }],
}))
const advanced = ref(false)

function edit(row: GbCascadeView) {
  advanced.value = false
  dialog.open(row.id, {
    ...row,
    password: '',
    serverDomain: row.serverDomain ?? '',
    codePrefix: row.codePrefix ?? '',
    rootName: row.rootName ?? '',
    remark: row.remark ?? '',
  })
}

function add() {
  advanced.value = false
  dialog.open()
}

async function save() {
  if (await dialog.submit((f, id) => (id ? gbCascadeApi.update(id, f) : gbCascadeApi.create(f)))) refresh()
}

async function toggle(row: GbCascadeView) {
  const ok = await confirmAction(
    row.enabled
      ? t('gbCascade.confirmDisable', { name: row.name })
      : t('gbCascade.confirmEnable', { name: row.name }),
    () => gbCascadeApi.setEnabled(row.id, !row.enabled),
  )
  if (ok) refresh()
}

async function remove(row: GbCascadeView) {
  if (
    await confirmAction(t('gbCascade.confirmRemove', { name: row.name }), () => gbCascadeApi.remove(row.id), {
      danger: true,
    })
  )
    refresh()
}

function stateType(s: UpstreamState) {
  switch (s) {
    case 'REGISTERED':
      return 'success'
    case 'CONNECTING':
    case 'REGISTERING':
      return 'warning'
    case 'DISABLED':
    case 'STOPPED':
      return 'info'
    default:
      return 'danger'
  }
}

// ---------------- 详情抽屉：目录预览、当前点播、SIP 报文 ----------------

const drawer = reactive({
  visible: false,
  tab: 'catalog' as 'catalog' | 'plays' | 'sip',
  row: null as GbCascadeView | null,
  loading: false,
  catalog: null as GbCascadeCatalogPreview | null,
  plays: [] as GbCascadePlay[],
  sip: [] as GbCascadeSipLine[],
})
const sipDetail = ref<GbCascadeSipLine | null>(null)

function openDrawer(row: GbCascadeView, tab: 'catalog' | 'plays' | 'sip') {
  Object.assign(drawer, { visible: true, tab, row, catalog: null, plays: [], sip: [] })
  void loadTab()
}

async function loadTab() {
  const row = drawer.row
  if (!row) return
  drawer.loading = true
  try {
    if (drawer.tab === 'catalog') drawer.catalog = await gbCascadeApi.catalog(row.id)
    else if (drawer.tab === 'plays') drawer.plays = await gbCascadeApi.plays(row.id)
    else drawer.sip = [...(await gbCascadeApi.sip(row.id))].reverse()
  } finally {
    drawer.loading = false
  }
}

async function hangUp(play: GbCascadePlay) {
  const row = drawer.row
  if (!row) return
  const ok = await confirmAction(t('gbCascade.plays.confirmHangUp', { name: play.channelCode }), () =>
    gbCascadeApi.hangUp(row.id, play.callId),
  )
  if (ok) void loadTab()
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <el-button v-if="can('gbcascade:manage')" type="primary" @click="add">
          <el-icon><Plus /></el-icon>
          {{ t('gbCascade.add') }}
        </el-button>
        <span class="muted">{{ t('gbCascade.intro') }}</span>
        <span class="spacer" />
        <span v-if="status?.running" class="muted mono">
          {{ t('gbCascade.local', { host: status.host, port: status.port }) }}
        </span>
        <span v-else-if="status?.startError" class="text-danger">{{ status.startError }}</span>
        <span v-else class="muted">{{ t('gbCascade.notRunning') }}</span>
      </div>
      <el-table v-loading="list.loading" :data="list.rows" row-key="id">
        <el-table-column type="expand">
          <template #default="{ row }">
            <el-descriptions :column="4" size="small" border class="runtime">
              <el-descriptions-item :label="t('gbCascade.registeredAt')">
                {{ formatTime(row.runtime.registeredAt) }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('gbCascade.expiresAt')">
                {{ formatTime(row.runtime.expiresAt) }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('gbCascade.lastKeepalive')">
                {{ formatRelative(row.runtime.lastKeepaliveAt) }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('gbCascade.keepaliveMisses')">
                {{ row.runtime.keepaliveMisses }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('gbCascade.subscriptions')">
                {{ row.runtime.subscriptions }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('gbCascade.rootCode')">
                <span class="mono">{{ row.rootCode }}</span>
              </el-descriptions-item>
              <el-descriptions-item :label="t('gbCascade.catalogMode')">
                {{ t(`gbCascade.mode.${row.catalogMode}`) }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('gbCascade.types')">
                <span class="mono">{{ row.groupType }} / {{ row.orgType }} / {{ row.channelType }}</span>
              </el-descriptions-item>
              <el-descriptions-item v-if="row.runtime.reason" :label="t('gbCascade.reason')" :span="4">
                <span class="text-danger">{{ row.runtime.reason }}</span>
                <span v-if="row.runtime.nextRetryAt" class="muted">
                  · {{ t('gbCascade.nextRetry', { at: formatTime(row.runtime.nextRetryAt) }) }}
                </span>
              </el-descriptions-item>
            </el-descriptions>
          </template>
        </el-table-column>
        <el-table-column prop="name" :label="t('common.label.name')" min-width="130" />
        <el-table-column :label="t('gbCascade.upper')" min-width="230">
          <template #default="{ row }">
            <div class="mono">{{ row.serverId }}</div>
            <div class="mono muted">{{ row.serverHost }}:{{ row.serverPort }} · {{ row.transport }}</div>
          </template>
        </el-table-column>
        <el-table-column :label="t('gbCascade.localId')" width="190">
          <template #default="{ row }">
            <span class="mono">{{ row.localId }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('gbCascade.scope')" min-width="120">
          <template #default="{ row }">{{ scopeText(row.scope, org.nameOf) }}</template>
        </el-table-column>
        <el-table-column :label="t('gbCascade.state')" width="110">
          <template #default="{ row }">
            <el-tooltip :disabled="!row.runtime.reason" :content="row.runtime.reason ?? ''">
              <el-tag :type="stateType(row.runtime.state)" size="small">
                {{ t(`gbCascade.stateName.${row.runtime.state}`) }}
              </el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column :label="t('gbCascade.plays.count')" width="80" align="center">
          <template #default="{ row }">{{ row.runtime.plays }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="300" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDrawer(row as GbCascadeView, 'catalog')">
              {{ t('gbCascade.catalogBtn') }}
            </el-button>
            <el-button link type="primary" @click="openDrawer(row as GbCascadeView, 'sip')">
              {{ t('gbCascade.sipBtn') }}
            </el-button>
            <template v-if="can('gbcascade:manage')">
              <el-button link type="primary" @click="edit(row as GbCascadeView)">
                {{ t('common.action.edit') }}
              </el-button>
              <el-button link type="primary" @click="toggle(row as GbCascadeView)">
                {{ row.enabled ? t('common.action.disable') : t('common.action.enable') }}
              </el-button>
              <el-button link type="danger" @click="remove(row as GbCascadeView)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('gbCascade.edit') : t('gbCascade.add')"
      width="780px"
      top="5vh"
    >
      <el-form
        :ref="dialog.bindForm"
        :model="dialog.form"
        :rules="rules"
        label-width="150px"
        class="vh-grid-form"
      >
        <el-form-item :label="t('common.label.name')" prop="name" class="full">
          <el-input v-model="dialog.form.name" maxlength="64" />
        </el-form-item>
        <el-divider content-position="left" class="full">{{ t('gbCascade.section.upper') }}</el-divider>
        <el-form-item :label="t('gbCascade.serverId')" prop="serverId">
          <el-input v-model="dialog.form.serverId" maxlength="20" class="mono" />
        </el-form-item>
        <el-form-item :label="t('gbCascade.serverDomain')">
          <el-input
            v-model="dialog.form.serverDomain"
            maxlength="20"
            :placeholder="t('gbCascade.serverDomainPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('gbCascade.serverHost')" prop="serverHost">
          <el-input v-model="dialog.form.serverHost" />
        </el-form-item>
        <el-form-item :label="t('gbCascade.serverPort')">
          <el-input-number v-model="dialog.form.serverPort" :min="1" :max="65535" />
        </el-form-item>
        <el-form-item :label="t('gbCascade.transport')">
          <el-radio-group v-model="dialog.form.transport">
            <el-radio value="UDP">UDP</el-radio>
            <el-radio value="TCP">TCP</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-divider content-position="left" class="full">{{ t('gbCascade.section.local') }}</el-divider>
        <el-form-item :label="t('gbCascade.localId')" prop="localId">
          <el-input v-model="dialog.form.localId" maxlength="20" class="mono" />
        </el-form-item>
        <el-form-item :label="t('gbCascade.password')">
          <el-input
            v-model="dialog.form.password"
            type="password"
            show-password
            maxlength="64"
            :placeholder="dialog.editing ? t('gbCascade.keepBlank') : ''"
          />
        </el-form-item>
        <el-form-item :label="t('gbCascade.expires')">
          <el-input-number v-model="dialog.form.expires" :min="60" :max="86400" :step="600" />
        </el-form-item>
        <el-form-item :label="t('gbCascade.keepaliveInterval')">
          <el-input-number v-model="dialog.form.keepaliveInterval" :min="5" :max="600" />
        </el-form-item>
        <el-form-item :label="t('gbCascade.keepaliveMaxMisses')">
          <el-input-number v-model="dialog.form.keepaliveMaxMisses" :min="1" :max="10" />
        </el-form-item>
        <el-divider content-position="left" class="full">{{ t('gbCascade.section.catalog') }}</el-divider>
        <el-form-item :label="t('gbCascade.scope')" class="full">
          <VehicleScopeEditor v-model="dialog.form.scope" />
        </el-form-item>
        <el-form-item :label="t('gbCascade.catalogMode')">
          <el-radio-group v-model="dialog.form.catalogMode">
            <el-radio value="TREE">{{ t('gbCascade.mode.TREE') }}</el-radio>
            <el-radio value="FLAT">{{ t('gbCascade.mode.FLAT') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('gbCascade.rootName')">
          <el-input
            v-model="dialog.form.rootName"
            maxlength="64"
            :placeholder="t('gbCascade.rootNamePlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('gbCascade.subStream')">
          <el-switch v-model="dialog.form.subStream" />
          <span class="muted ml-6">{{ t('gbCascade.subStreamHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('gbCascade.advanced')" class="full">
          <el-switch v-model="advanced" />
          <span class="muted ml-6">{{ t('gbCascade.advancedHint') }}</span>
        </el-form-item>
        <template v-if="advanced">
          <el-form-item :label="t('gbCascade.codePrefix')" prop="codePrefix">
            <el-input
              v-model="dialog.form.codePrefix"
              maxlength="10"
              class="mono"
              :placeholder="t('gbCascade.codePrefixPlaceholder')"
            />
          </el-form-item>
          <el-form-item :label="t('gbCascade.catalogPerPacket')">
            <el-input-number v-model="dialog.form.catalogPerPacket" :min="1" :max="50" />
          </el-form-item>
          <el-form-item :label="t('gbCascade.groupType')">
            <el-input v-model="dialog.form.groupType" maxlength="3" class="mono type" />
          </el-form-item>
          <el-form-item :label="t('gbCascade.orgType')">
            <el-input v-model="dialog.form.orgType" maxlength="3" class="mono type" />
          </el-form-item>
          <el-form-item :label="t('gbCascade.channelType')">
            <el-input v-model="dialog.form.channelType" maxlength="3" class="mono type" />
          </el-form-item>
          <el-form-item class="full">
            <span class="muted">{{ t('gbCascade.codeRule') }}</span>
          </el-form-item>
        </template>
        <el-form-item :label="t('common.label.enabled')">
          <el-switch v-model="dialog.form.enabled" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')" class="full">
          <el-input v-model="dialog.form.remark" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="save">
          {{ t('common.action.save') }}
        </el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="drawer.visible" :title="drawer.row?.name" size="760px">
      <el-tabs v-model="drawer.tab" @tab-change="loadTab">
        <el-tab-pane :label="t('gbCascade.catalogBtn')" name="catalog">
          <div v-loading="drawer.loading">
            <p v-if="drawer.catalog" class="muted">
              {{
                t('gbCascade.catalogSummary', {
                  total: drawer.catalog.total,
                  channels: drawer.catalog.channels,
                })
              }}
            </p>
            <el-table :data="drawer.catalog?.items ?? []" size="small" max-height="640">
              <el-table-column :label="t('gbCascade.code')" width="200">
                <template #default="{ row }">
                  <span class="mono">{{ row.deviceId }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="name" :label="t('common.label.name')" min-width="150" />
              <el-table-column :label="t('gbCascade.parentId')" width="200">
                <template #default="{ row }">
                  <span class="mono muted">{{ row.parentId }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="status" :label="t('gbCascade.state')" width="70" />
            </el-table>
          </div>
        </el-tab-pane>
        <el-tab-pane :label="t('gbCascade.plays.title')" name="plays">
          <el-table v-loading="drawer.loading" :data="drawer.plays" size="small">
            <el-table-column :label="t('gbCascade.code')" width="200">
              <template #default="{ row }">
                <span class="mono">{{ row.channelCode }}</span>
              </template>
            </el-table-column>
            <el-table-column :label="t('gbCascade.plays.vehicle')" min-width="140">
              <template #default="{ row }">{{ row.plateNo }} · {{ row.channel }}</template>
            </el-table-column>
            <el-table-column prop="transport" :label="t('gbCascade.transport')" width="110" />
            <el-table-column :label="t('gbCascade.plays.since')" width="110">
              <template #default="{ row }">{{ formatRelative(row.since) }}</template>
            </el-table-column>
            <el-table-column v-if="can('gbcascade:manage')" width="80">
              <template #default="{ row }">
                <el-button link type="danger" @click="hangUp(row as GbCascadePlay)">
                  {{ t('gbCascade.plays.hangUp') }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane :label="t('gbCascade.sipBtn')" name="sip">
          <div class="vh-toolbar">
            <el-button size="small" @click="loadTab">{{ t('common.action.refresh') }}</el-button>
            <span class="muted">{{ t('gbCascade.sipHint') }}</span>
          </div>
          <el-table v-loading="drawer.loading" :data="drawer.sip" size="small" max-height="640">
            <el-table-column :label="t('gbCascade.sipTime')" width="170">
              <template #default="{ row }">{{ formatTime(row.at) }}</template>
            </el-table-column>
            <el-table-column width="50">
              <template #default="{ row }">{{ row.inbound ? '←' : '→' }}</template>
            </el-table-column>
            <el-table-column
              prop="firstLine"
              :label="t('gbCascade.sipLine')"
              min-width="260"
              show-overflow-tooltip
            />
            <el-table-column width="70">
              <template #default="{ row }">
                <el-button link type="primary" @click="sipDetail = row as GbCascadeSipLine">
                  {{ t('common.action.detail') }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-drawer>

    <el-dialog
      :model-value="sipDetail != null"
      width="760px"
      :title="sipDetail?.firstLine"
      @close="sipDetail = null"
    >
      <div class="muted">{{ sipDetail?.remote }} · {{ formatTime(sipDetail?.at) }}</div>
      <pre class="sip">{{ sipDetail?.text }}</pre>
    </el-dialog>
  </div>
</template>

<style scoped>
.runtime {
  padding: 0 48px;
}

.spacer {
  flex: 1;
}

.type {
  width: 90px;
}

.sip {
  max-height: 60vh;
  overflow: auto;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
