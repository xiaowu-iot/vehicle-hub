<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { gbChannelApi, gbDeviceApi } from '@/api/gb28181'
import { useTable } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { usePermission } from '@/composables/usePermission'
import { useOrgStore } from '@/stores/org'
import type { Id } from '@/types/common'
import type {
  GbChannelView,
  GbDeviceForm,
  GbDeviceQuery,
  GbDeviceView,
  GbServerStatus,
} from '@/types/gb28181'
import type { CellSource } from '@/types/video'
import { deviceStatus } from '@/utils/dicts'
import { formatTime } from '@/utils/format'
import OrgTreeSelect from '@/components/common/OrgTreeSelect.vue'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import TablePager from '@/components/common/TablePager.vue'
import RawMessageDialog from '@/components/monitor/RawMessageDialog.vue'
import VideoCell from '@/components/video/VideoCell.vue'
import PtzPanel from '@/components/video/PtzPanel.vue'

/**
 * 国标设备：车载云台、球机、NVR 注册上来后自动登记（或先在这里登记好、设单独密码）。
 * 通道来自设备上报的目录，绑定车辆后在车辆的视频页里和 1078 通道一起显示。
 */
const { t } = useI18n()
const org = useOrgStore()
const { can } = usePermission()
const server = shallowRef<GbServerStatus | null>(null)

const table = useTable((q) => gbDeviceApi.page(q), {
  keyword: '',
  orgId: undefined,
  status: undefined,
  online: undefined,
} as GbDeviceQuery)

const dialog = useFormDialog<GbDeviceForm>({
  deviceId: '',
  name: '',
  password: '',
  clearPassword: false,
  status: 'ACTIVE',
  orgId: '',
  remark: '',
})
const editingRow = ref<GbDeviceView | null>(null)
const rules = computed<FormRules>(() => ({
  deviceId: [
    { required: true, message: t('gb28181.device.idRequired') },
    { pattern: /^\d{20}$/, message: t('gb28181.device.idInvalid') },
  ],
  password: [{ pattern: /^\S*$/, message: t('gb28181.device.passwordInvalid') }],
  orgId: [{ required: true, message: t('ledger.rule.orgRequired') }],
}))

const drawer = reactive({
  visible: false,
  device: null as GbDeviceView | null,
  channels: [] as GbChannelView[],
  loading: false,
})
const bind = reactive({
  visible: false,
  channel: null as GbChannelView | null,
  vehicleId: undefined as Id | undefined,
  saving: false,
})
const preview = reactive({
  visible: false,
  source: null as CellSource | null,
  channel: null as GbChannelView | null,
})
const raw = reactive({ visible: false, deviceId: null as string | null })
const refreshing = ref<Id | null>(null)

function edit(row: GbDeviceView) {
  editingRow.value = row
  dialog.open(row.id, {
    deviceId: row.deviceId,
    name: row.name ?? '',
    password: '',
    clearPassword: false,
    status: row.status,
    orgId: row.orgId,
    remark: row.remark ?? '',
  })
}

function add() {
  editingRow.value = null
  dialog.open()
}

async function save() {
  if (await dialog.submit((form, id) => (id ? gbDeviceApi.update(id, form) : gbDeviceApi.create(form))))
    void table.load()
}

async function remove(row: GbDeviceView) {
  if (
    await confirmAction(
      t('gb28181.device.confirmRemove', { id: row.deviceId }),
      () => gbDeviceApi.remove(row.id),
      { danger: true },
    )
  )
    void table.load()
}

async function refresh(row: GbDeviceView) {
  refreshing.value = row.id
  try {
    await gbDeviceApi.refresh(row.id)
    ElMessage.success(t('gb28181.device.refreshSent'))
    // 目录是设备异步上报的，等一会儿再刷新
    setTimeout(() => {
      void table.load()
      if (drawer.visible && drawer.device?.id === row.id) void loadChannels()
    }, 3000)
  } finally {
    refreshing.value = null
  }
}

async function openChannels(row: GbDeviceView) {
  Object.assign(drawer, { visible: true, device: row, channels: [] })
  await loadChannels()
}

async function loadChannels() {
  if (!drawer.device) return
  drawer.loading = true
  try {
    drawer.channels = await gbDeviceApi.channels(drawer.device.id)
  } finally {
    drawer.loading = false
  }
}

function openBind(ch: GbChannelView) {
  Object.assign(bind, { visible: true, channel: ch, vehicleId: undefined })
}

async function doBind() {
  if (!bind.channel || !bind.vehicleId) {
    ElMessage.warning(t('ledger.terminal.selectVehicle'))
    return
  }
  bind.saving = true
  try {
    await gbChannelApi.bind(bind.channel.id, bind.vehicleId)
    ElMessage.success(t('gb28181.channel.bindSuccess'))
    bind.visible = false
    await loadChannels()
  } finally {
    bind.saving = false
  }
}

async function unbind(ch: GbChannelView) {
  if (
    await confirmAction(
      t('gb28181.channel.confirmUnbind', { channel: ch.name || ch.channelId, plate: ch.plateNo }),
      () => gbChannelApi.unbind(ch.id),
    )
  )
    await loadChannels()
}

function play(ch: GbChannelView) {
  preview.channel = ch
  preview.source = {
    key: `gb-${ch.deviceId}-${ch.channelId}-${Date.now()}`,
    title: ch.name || ch.channelId,
    channel: 0,
    mode: 'live',
    gb: { deviceId: ch.deviceId, channelId: ch.channelId, channelRowId: ch.id, ptz: ch.ptz },
  }
  preview.visible = true
}

function closePreview() {
  preview.source = null
}

function showRaw(row: GbDeviceView) {
  Object.assign(raw, { visible: true, deviceId: row.deviceId })
}

const ptzTypeLabel = (n: number | null) => (n ? t(`gb28181.channel.ptzType.${n}`) : '—')

onMounted(async () => {
  if (can('setting:manage') || can('device:view')) server.value = await gbDeviceApi.server().catch(() => null)
})
</script>

<template>
  <div class="vh-page">
    <el-alert v-if="server" type="info" :closable="false" class="gb-server">
      <template #title>
        <span>{{ t('gb28181.device.serverHint') }}</span>
        <span class="mono gb-server__item">{{ t('gb28181.server.serverId') }} {{ server.serverId }}</span>
        <span class="mono gb-server__item">{{ t('gb28181.server.domain') }} {{ server.domain }}</span>
        <span class="mono gb-server__item">
          {{ t('gb28181.server.address') }} {{ server.host }}:{{ server.port || '—' }}
        </span>
        <el-tag v-if="!server.running" type="danger" size="small">{{ t('gb28181.server.stopped') }}</el-tag>
      </template>
    </el-alert>
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item>
          <el-input v-model="table.query.keyword" :placeholder="t('gb28181.device.keyword')" clearable />
        </el-form-item>
        <el-form-item><OrgTreeSelect v-model="table.query.orgId" /></el-form-item>
        <el-form-item>
          <el-select v-model="table.query.online" :placeholder="t('gb28181.device.onlineState')" clearable>
            <el-option :label="t('gb28181.device.online')" :value="true" />
            <el-option :label="t('gb28181.device.offline')" :value="false" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.status" :placeholder="t('common.label.status')" clearable>
            <el-option v-for="o in deviceStatus.options" :key="o.value" :label="o.label" :value="o.value" />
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
          <el-button v-permission="'device:manage'" type="primary" @click="add">
            <el-icon><Plus /></el-icon>
            {{ t('gb28181.device.add') }}
          </el-button>
        </div>
      </div>
      <el-table v-loading="table.loading" :data="table.rows" row-key="id">
        <el-table-column :label="t('gb28181.device.deviceId')" min-width="190">
          <template #default="{ row }">
            <div class="mono">{{ row.deviceId }}</div>
            <div v-if="row.name" class="muted ellipsis">{{ row.name }}</div>
          </template>
        </el-table-column>
        <el-table-column :label="t('gb28181.device.onlineState')" width="90">
          <template #default="{ row }">
            <el-tag :type="row.online ? 'success' : 'info'" size="small">
              {{ row.online ? t('gb28181.device.online') : t('gb28181.device.offline') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('gb28181.device.vendor')" min-width="150">
          <template #default="{ row }">
            <span v-if="row.manufacturer || row.model">{{ row.manufacturer }} {{ row.model }}</span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('gb28181.device.access')" width="140">
          <template #default="{ row }">
            <span v-if="row.transport">{{ row.transport }}</span>
            <span v-if="row.gbVersion" class="muted">/ {{ row.gbVersion }}</span>
            <div v-if="row.remoteAddress" class="muted mono">{{ row.remoteAddress }}</div>
          </template>
        </el-table-column>
        <el-table-column :label="t('gb28181.device.channels')" width="80">
          <template #default="{ row }">
            <el-button link type="primary" @click="openChannels(row as GbDeviceView)">
              {{ row.channelCount }}
            </el-button>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.org')" min-width="110">
          <template #default="{ row }">{{ org.nameOf(row.orgId) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.status')" width="80">
          <template #default="{ row }">
            <el-tag :type="deviceStatus.type(row.status)" size="small">
              {{ deviceStatus.label(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('gb28181.device.lastOnline')" width="160">
          <template #default="{ row }">{{ formatTime(row.lastOnlineAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="250" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openChannels(row as GbDeviceView)">
              {{ t('gb28181.device.channelList') }}
            </el-button>
            <el-button v-permission="'device:manage'" link type="primary" @click="edit(row as GbDeviceView)">
              {{ t('common.action.edit') }}
            </el-button>
            <el-button
              link
              type="primary"
              :disabled="!row.online"
              :loading="refreshing === row.id"
              @click="refresh(row as GbDeviceView)"
            >
              {{ t('gb28181.device.refresh') }}
            </el-button>
            <el-dropdown trigger="click">
              <el-button link type="primary">
                {{ t('common.action.more') }}
                <el-icon><ArrowDown /></el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item @click="showRaw(row as GbDeviceView)">
                    {{ t('gb28181.device.rawMessages') }}
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-permission="'device:manage'"
                    divided
                    @click="remove(row as GbDeviceView)"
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
      :title="dialog.editing ? t('gb28181.device.edit') : t('gb28181.device.add')"
      width="560px"
    >
      <el-form :ref="dialog.bindForm" :model="dialog.form" :rules="rules" label-width="100px">
        <el-form-item :label="t('gb28181.device.deviceId')" prop="deviceId">
          <el-input
            v-model="dialog.form.deviceId"
            maxlength="20"
            :disabled="dialog.editing"
            :placeholder="t('gb28181.device.idHint')"
          />
        </el-form-item>
        <el-form-item :label="t('gb28181.device.name')">
          <el-input v-model="dialog.form.name" maxlength="128" :placeholder="t('gb28181.device.nameHint')" />
        </el-form-item>
        <el-form-item :label="t('gb28181.device.password')" prop="password">
          <el-input
            v-model="dialog.form.password"
            type="password"
            show-password
            maxlength="64"
            autocomplete="new-password"
            :disabled="dialog.form.clearPassword"
            :placeholder="
              dialog.editing && editingRow?.passwordSet
                ? t('gb28181.device.passwordKeep')
                : t('gb28181.device.passwordDefault')
            "
          />
          <el-checkbox
            v-if="dialog.editing && editingRow?.passwordSet"
            v-model="dialog.form.clearPassword"
            class="mt-4"
          >
            {{ t('gb28181.device.clearPassword') }}
          </el-checkbox>
        </el-form-item>
        <el-form-item :label="t('common.label.status')">
          <el-select v-model="dialog.form.status">
            <el-option
              v-for="o in deviceStatus.options.filter((x) => x.value !== 'RETIRED')"
              :key="o.value"
              :label="o.label"
              :value="o.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ledger.field.ownerOrg')" prop="orgId">
          <OrgTreeSelect v-model="dialog.form.orgId" :clearable="false" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="dialog.form.remark" type="textarea" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="save">
          {{ t('common.action.save') }}
        </el-button>
      </template>
    </el-dialog>

    <el-drawer
      v-model="drawer.visible"
      :title="t('gb28181.channel.title', { id: drawer.device?.name || drawer.device?.deviceId || '' })"
      size="760px"
    >
      <div class="vh-toolbar">
        <span class="muted">{{ t('gb28181.channel.hint') }}</span>
        <el-button size="small" :loading="drawer.loading" @click="loadChannels">
          <el-icon><Refresh /></el-icon>
          {{ t('common.action.refresh') }}
        </el-button>
      </div>
      <el-table v-loading="drawer.loading" :data="drawer.channels" row-key="id" size="small">
        <el-table-column :label="t('gb28181.channel.channelId')" min-width="180">
          <template #default="{ row }">
            <div class="mono">{{ row.channelId }}</div>
            <div v-if="row.name" class="muted ellipsis">{{ row.name }}</div>
          </template>
        </el-table-column>
        <el-table-column :label="t('gb28181.device.onlineState')" width="80">
          <template #default="{ row }">
            <el-tag :type="row.online ? 'success' : 'info'" size="small">
              {{ row.online ? t('gb28181.device.online') : t('gb28181.device.offline') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('gb28181.channel.ptzTypeLabel')" width="90">
          <template #default="{ row }">{{ ptzTypeLabel(row.ptzType) }}</template>
        </el-table-column>
        <el-table-column :label="t('gb28181.channel.vehicle')" width="120">
          <template #default="{ row }">
            <span v-if="row.plateNo">{{ row.plateNo }}</span>
            <span v-else class="muted">{{ t('ledger.field.unbound') }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="170" fixed="right">
          <template #default="{ row }">
            <el-button
              v-permission="'video:live'"
              link
              type="primary"
              :disabled="!row.online"
              @click="play(row as GbChannelView)"
            >
              {{ t('gb28181.channel.play') }}
            </el-button>
            <el-button
              v-if="row.vehicleId"
              v-permission="['device:manage', 'vehicle:manage']"
              link
              type="primary"
              @click="unbind(row as GbChannelView)"
            >
              {{ t('ledger.terminal.unbind') }}
            </el-button>
            <el-button
              v-else
              v-permission="['device:manage', 'vehicle:manage']"
              link
              type="primary"
              @click="openBind(row as GbChannelView)"
            >
              {{ t('ledger.terminal.bindVehicle') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!drawer.loading && !drawer.channels.length" :description="t('gb28181.channel.empty')" />
    </el-drawer>

    <el-dialog
      v-model="bind.visible"
      :title="
        t('gb28181.channel.bindTitle', { channel: bind.channel?.name || bind.channel?.channelId || '' })
      "
      width="440px"
    >
      <el-form label-width="80px">
        <el-form-item :label="t('ledger.terminal.vehicle')">
          <VehicleSelect v-model="bind.vehicleId" />
        </el-form-item>
      </el-form>
      <div class="muted">{{ t('gb28181.channel.bindHint') }}</div>
      <template #footer>
        <el-button @click="bind.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="bind.saving" @click="doBind">
          {{ t('ledger.terminal.bind') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="preview.visible"
      :title="preview.source?.title"
      width="900px"
      destroy-on-close
      @closed="closePreview"
    >
      <div class="gb-preview">
        <VideoCell :source="preview.source" class="gb-preview__video" @close="preview.visible = false" />
        <PtzPanel v-if="preview.channel?.ptz" :channel-id="preview.channel.id" class="gb-preview__ptz" />
      </div>
    </el-dialog>

    <RawMessageDialog v-model="raw.visible" :terminal-id="raw.deviceId" />
  </div>
</template>

<style scoped lang="scss">
.gb-server {
  margin-bottom: 10px;

  &__item {
    margin-left: 14px;
  }
}

.mt-4 {
  margin-top: 4px;
}

.gb-preview {
  display: flex;
  gap: 10px;
  height: 420px;

  &__video {
    flex: 1;
  }

  &__ptz {
    flex: none;
    align-self: flex-start;
    width: 190px;
  }
}
</style>
