<script setup lang="ts">
import { computed, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import type { FormRules } from 'element-plus'
import { forwardApi } from '@/api/integration'
import { useList } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { useOrgStore } from '@/stores/org'
import type {
  ForwardLinkState,
  ForwardLinkStatus,
  ForwardTargetForm,
  ForwardTargetView,
  ForwardVersion,
} from '@/types/integration'
import { allScope, FORWARD_LINK, scopeText } from '@/utils/integration'
import { formatRelative } from '@/utils/format'
import VehicleScopeEditor from '@/components/integration/VehicleScopeEditor.vue'

/** 808 转发（一车多平台）：平台代替终端向上游 808 平台注册、鉴权，原样转发上行数据，转回上游下发的指令 */
const versions = computed<Record<ForwardVersion, string>>(() => ({
  FOLLOW: t('integration.forward.versionFollow'),
  V2011: '2011',
  V2013: '2013',
  V2019: '2019',
}))

const { t } = useI18n()
const org = useOrgStore()
void org.load()
const list = useList(() => forwardApi.targets())
const dialog = useFormDialog<ForwardTargetForm>({
  name: '',
  host: '',
  port: 7808,
  protocolVersion: 'FOLLOW',
  scope: allScope(),
  heartbeatSeconds: 60,
  cacheLimit: 1000,
  enabled: true,
  remark: '',
})
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('integration.forward.rules.name') }],
  host: [{ required: true, message: t('integration.forward.rules.host') }],
}))
const links = reactive({ visible: false, target: null as ForwardTargetView | null, keyword: '' })
const linkRows = shallowRef<ForwardLinkStatus[]>([])
const linksLoading = ref(false)

function edit(row: ForwardTargetView) {
  dialog.open(row.id, { ...row, remark: row.remark ?? '' })
}

async function save() {
  if (await dialog.submit((f, id) => (id ? forwardApi.update(id, f) : forwardApi.create(f)))) void list.load()
}

async function toggle(row: ForwardTargetView) {
  await forwardApi.setEnabled(row.id, !row.enabled)
  void list.load()
}

async function remove(row: ForwardTargetView) {
  if (
    await confirmAction(
      t('integration.forward.confirmRemove', { name: row.name }),
      () => forwardApi.remove(row.id),
      { danger: true },
    )
  )
    void list.load()
}

async function loadLinks() {
  if (!links.target) return
  linksLoading.value = true
  try {
    linkRows.value = await forwardApi.links(links.target.id)
  } finally {
    linksLoading.value = false
  }
}

function openLinks(row: ForwardTargetView) {
  Object.assign(links, { visible: true, target: row, keyword: '' })
  void loadLinks()
}

async function reconnect(row: ForwardLinkStatus) {
  if (
    await confirmAction(t('integration.forward.confirmReconnect', { id: row.terminalId }), () =>
      forwardApi.reconnect(row.targetId, row.terminalId),
    )
  )
    void loadLinks()
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <el-button type="primary" @click="dialog.open()">
          <el-icon><Plus /></el-icon>
          {{ t('integration.forward.add') }}
        </el-button>
        <span class="muted">{{ t('integration.forward.intro') }}</span>
      </div>
      <el-table v-loading="list.loading" :data="list.rows" row-key="id">
        <el-table-column prop="name" :label="t('common.label.name')" min-width="140" />
        <el-table-column :label="t('integration.forward.col.upstream')" min-width="160">
          <template #default="{ row }">
            <span class="mono">{{ row.host }}:{{ row.port }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.forward.col.version')" width="100">
          <template #default="{ row }">{{ versions[row.protocolVersion as ForwardVersion] }}</template>
        </el-table-column>
        <el-table-column :label="t('integration.forward.col.scope')" min-width="140">
          <template #default="{ row }">{{ scopeText(row.scope, org.nameOf) }}</template>
        </el-table-column>
        <el-table-column :label="t('integration.forward.col.links')" width="140">
          <template #default="{ row }">
            {{ row.runtime ? `${row.runtime.online} / ${row.runtime.links}` : '—' }}
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.status')" width="80">
          <template #default="{ row }">
            <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
              {{ row.enabled ? t('common.state.enabled') : t('common.state.disabled') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="230" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openLinks(row as ForwardTargetView)">
              {{ t('integration.forward.linksBtn') }}
            </el-button>
            <el-button link type="primary" @click="edit(row as ForwardTargetView)">
              {{ t('common.action.edit') }}
            </el-button>
            <el-button link type="primary" @click="toggle(row as ForwardTargetView)">
              {{ row.enabled ? t('common.action.disable') : t('common.action.enable') }}
            </el-button>
            <el-button link type="danger" @click="remove(row as ForwardTargetView)">
              {{ t('common.action.delete') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('integration.forward.edit') : t('integration.forward.add')"
      width="620px"
    >
      <el-form :ref="dialog.bindForm" :model="dialog.form" :rules="rules" label-width="110px">
        <el-form-item :label="t('common.label.name')" prop="name">
          <el-input v-model="dialog.form.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('integration.forward.col.upstream')" prop="host">
          <el-input v-model="dialog.form.host" maxlength="128" style="width: 260px" />
          <span class="muted ml-6">{{ t('integration.forward.port') }}</span>
          <el-input-number v-model="dialog.form.port" :min="1" :max="65535" class="ml-6" />
        </el-form-item>
        <el-form-item :label="t('integration.forward.col.version')">
          <el-radio-group v-model="dialog.form.protocolVersion">
            <el-radio v-for="(n, v) in versions" :key="v" :value="v">{{ n }}</el-radio>
          </el-radio-group>
          <div class="muted hint">{{ t('integration.forward.versionHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('integration.forward.col.scope')">
          <VehicleScopeEditor v-model="dialog.form.scope" />
        </el-form-item>
        <el-form-item :label="t('integration.forward.heartbeat')">
          <el-input-number v-model="dialog.form.heartbeatSeconds" :min="10" :max="600" />
        </el-form-item>
        <el-form-item :label="t('integration.forward.cache')">
          <el-input-number v-model="dialog.form.cacheLimit" :min="0" :max="100000" />
          <span class="muted ml-6">{{ t('integration.forward.cacheHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('common.label.enabled')">
          <el-switch v-model="dialog.form.enabled" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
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

    <el-drawer
      v-model="links.visible"
      :title="t('integration.forward.linksTitle', { name: links.target?.name ?? '' })"
      size="980px"
    >
      <div class="vh-toolbar">
        <el-input
          v-model="links.keyword"
          :placeholder="t('integration.forward.filter')"
          clearable
          style="width: 220px"
        />
        <el-button @click="loadLinks">
          <el-icon><Refresh /></el-icon>
          {{ t('common.action.refresh') }}
        </el-button>
      </div>
      <el-table
        v-loading="linksLoading"
        :data="
          linkRows.filter(
            (l) =>
              !links.keyword ||
              l.terminalId.includes(links.keyword) ||
              (l.plateNo ?? '').includes(links.keyword),
          )
        "
        size="small"
        row-key="terminalId"
      >
        <el-table-column :label="t('integration.forward.col.terminal')" width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="plateNo" :label="t('integration.forward.col.plateNo')" width="100" />
        <el-table-column :label="t('common.label.status')" width="90">
          <template #default="{ row }">
            <el-tag :type="FORWARD_LINK[row.state as ForwardLinkState].type" size="small">
              {{ FORWARD_LINK[row.state as ForwardLinkState].label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.forward.col.onlineFor')" width="100">
          <template #default="{ row }">
            {{ row.onlineSince ? formatRelative(row.onlineSince) : '—' }}
          </template>
        </el-table-column>
        <el-table-column prop="forwarded" :label="t('integration.forward.col.forwarded')" width="80" />
        <el-table-column prop="replayed" :label="t('integration.forward.col.replayed')" width="70" />
        <el-table-column prop="dropped" :label="t('integration.forward.col.dropped')" width="70" />
        <el-table-column prop="commands" :label="t('integration.forward.col.commands')" width="80" />
        <el-table-column prop="cached" :label="t('integration.forward.col.cached')" width="70" />
        <el-table-column :label="t('integration.forward.col.lastError')" min-width="160">
          <template #default="{ row }">
            <span v-if="row.lastError" class="text-danger" :title="row.lastError">
              {{ formatRelative(row.lastErrorAt) }} {{ row.lastError }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="" width="70" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="reconnect(row as ForwardLinkStatus)">
              {{ t('integration.forward.reconnect') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-drawer>
  </div>
</template>

<style scoped>
.hint {
  width: 100%;
  font-size: 12px;
}
</style>
