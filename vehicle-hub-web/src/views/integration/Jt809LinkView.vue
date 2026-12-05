<script setup lang="ts">
import { computed, reactive } from 'vue'
import { useI18n } from 'vue-i18n'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { jt809Api } from '@/api/integration'
import { useList } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { usePermission } from '@/composables/usePermission'
import { useInterval } from '@/composables/useInterval'
import { useOrgStore } from '@/stores/org'
import type { Jt809LinkForm, Jt809LinkView } from '@/types/integration'
import { allScope, scopeText } from '@/utils/integration'
import { formatRelative, formatTime } from '@/utils/format'
import { plateColorOptions } from '@/utils/jt808'
import { rangeParams } from '@/utils/dates'
import VehicleScopeEditor from '@/components/integration/VehicleScopeEditor.vue'

/** 809 上报链路（我方是下级）：向监管平台上报定位、报警，响应查岗督办 */
const { t } = useI18n()
const org = useOrgStore()
void org.load()
const { can } = usePermission()
const list = useList(() => jt809Api.links())
useInterval(
  () =>
    void jt809Api
      .links()
      .then((r) => (list.rows = r))
      .catch(() => undefined),
  15_000,
)

const dialog = useFormDialog<Jt809LinkForm>({
  name: '',
  upperHost: '',
  upperPort: 7813,
  userId: 0,
  password: '',
  accessCode: 0,
  standard: '2011',
  protocolVersion: '1.0.0',
  encrypt: false,
  m1: null,
  ia1: null,
  ic1: null,
  downLinkIp: '',
  downLinkPort: 7812,
  downLinkBind: '',
  linkTestSeconds: 60,
  platformId: '',
  scope: allScope(),
  enabled: true,
  remark: '',
})
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('integration.link809.rules.name') }],
  upperHost: [{ required: true, message: t('integration.link809.rules.host') }],
}))
const exchange = reactive({
  visible: false,
  link: null as Jt809LinkView | null,
  subType: 0x1209,
  plateNo: '',
  plateColor: 2,
  range: null as [Date, Date] | null,
})

function edit(row: Jt809LinkView) {
  dialog.open(row.id, {
    ...row,
    userId: Number(row.userId),
    password: '',
    m1: null,
    ia1: null,
    ic1: null,
    downLinkIp: row.downLinkIp ?? '',
    downLinkBind: row.downLinkBind ?? '',
    platformId: row.platformId ?? '',
    remark: row.remark ?? '',
  })
}

async function save() {
  if (await dialog.submit((f, id) => (id ? jt809Api.updateLink(id, f) : jt809Api.createLink(f))))
    void list.load()
}

async function toggle(row: Jt809LinkView) {
  const ok = await confirmAction(
    row.enabled
      ? t('integration.link809.confirmDisable', { name: row.name })
      : t('integration.link809.confirmEnable', { name: row.name }),
    () => jt809Api.setLinkEnabled(row.id, !row.enabled),
  )
  if (ok) void list.load()
}

async function remove(row: Jt809LinkView) {
  if (
    await confirmAction(
      t('integration.link809.confirmRemove', { name: row.name }),
      () => jt809Api.removeLink(row.id),
      { danger: true },
    )
  )
    void list.load()
}

async function doExchange() {
  if (!exchange.link || !exchange.plateNo.trim()) {
    ElMessage.warning(t('integration.link809.fillPlate'))
    return
  }
  await jt809Api.exchange(exchange.link.id, {
    subType: exchange.subType,
    plateNo: exchange.plateNo.trim(),
    plateColor: exchange.plateColor,
    ...rangeParams(exchange.range),
  })
  ElMessage.success(t('integration.link809.sent'))
  exchange.visible = false
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <el-button v-if="can('jt809:manage')" type="primary" @click="dialog.open()">
          <el-icon><Plus /></el-icon>
          {{ t('integration.link809.add') }}
        </el-button>
        <span class="muted">{{ t('integration.link809.intro') }}</span>
      </div>
      <el-table v-loading="list.loading" :data="list.rows" row-key="id">
        <el-table-column type="expand">
          <template #default="{ row }">
            <el-descriptions v-if="row.runtime" :column="4" size="small" border class="runtime">
              <el-descriptions-item :label="t('integration.link809.loggedInAt')">
                {{ formatTime(row.runtime.link?.loggedInAt) }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('integration.link809.sentLocations')">
                {{ row.runtime.link?.sentLocations ?? row.runtime.locations }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('integration.link809.resent')">
                {{ row.runtime.link?.resent ?? 0 }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('integration.link809.buffered')">
                {{ row.runtime.link?.buffered ?? 0 }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('integration.link809.warns')">
                {{ row.runtime.warns }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('integration.link809.skipped')">
                {{ row.runtime.skipped }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('integration.link809.reconnects')">
                {{ row.runtime.link?.reconnects ?? 0 }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('integration.link809.registered')">
                {{ row.runtime.registered }}
              </el-descriptions-item>
              <el-descriptions-item :label="t('integration.link809.lastReconcile')" :span="4">
                {{ row.runtime.link?.lastReconcile ?? '—' }}
              </el-descriptions-item>
              <el-descriptions-item
                v-if="row.runtime.link?.lastError || row.runtime.startError"
                :label="t('integration.link809.lastError')"
                :span="4"
              >
                <span class="text-danger">
                  {{ row.runtime.startError ?? row.runtime.link?.lastError }} ({{
                    formatRelative(row.runtime.link?.lastErrorAt)
                  }})
                </span>
              </el-descriptions-item>
            </el-descriptions>
          </template>
        </el-table-column>
        <el-table-column prop="name" :label="t('common.label.name')" min-width="130" />
        <el-table-column :label="t('integration.link809.upper')" min-width="160">
          <template #default="{ row }">
            <span class="mono">{{ row.upperHost }}:{{ row.upperPort }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.link809.version')" width="90">
          <template #default="{ row }">{{ row.standard }}</template>
        </el-table-column>
        <el-table-column prop="accessCode" :label="t('integration.link809.accessCode')" width="110" />
        <el-table-column :label="t('integration.link809.scope')" min-width="130">
          <template #default="{ row }">{{ scopeText(row.scope, org.nameOf) }}</template>
        </el-table-column>
        <el-table-column :label="t('integration.link809.mainLink')" width="90">
          <template #default="{ row }">
            <el-tag v-if="!row.enabled" type="info" size="small">{{ t('common.state.disabled') }}</el-tag>
            <el-tag v-else :type="row.runtime?.link?.loggedIn ? 'success' : 'danger'" size="small">
              {{
                row.runtime?.link?.loggedIn
                  ? t('integration.link809.loggedIn')
                  : t('integration.link809.notConnected')
              }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.link809.subLink')" width="90">
          <template #default="{ row }">
            <el-tag
              v-if="row.enabled"
              :type="row.runtime?.link?.downLinkConnected ? 'success' : 'warning'"
              size="small"
            >
              {{
                row.runtime?.link?.downLinkConnected
                  ? t('integration.link809.connected')
                  : t('integration.link809.notConnected')
              }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="250" fixed="right">
          <template #default="{ row }">
            <template v-if="can('jt809:manage')">
              <el-button
                link
                type="primary"
                @click="Object.assign(exchange, { visible: true, link: row, plateNo: '', range: null })"
              >
                {{ t('integration.link809.exchangeBtn') }}
              </el-button>
              <el-button link type="primary" @click="edit(row as Jt809LinkView)">
                {{ t('common.action.edit') }}
              </el-button>
              <el-button link type="primary" @click="toggle(row as Jt809LinkView)">
                {{ row.enabled ? t('common.action.disable') : t('common.action.enable') }}
              </el-button>
              <el-button link type="danger" @click="remove(row as Jt809LinkView)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('integration.link809.edit') : t('integration.link809.add')"
      width="760px"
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
        <el-form-item :label="t('integration.link809.upperHost')" prop="upperHost">
          <el-input v-model="dialog.form.upperHost" />
        </el-form-item>
        <el-form-item :label="t('integration.link809.upperPort')">
          <el-input-number v-model="dialog.form.upperPort" :min="1" :max="65535" />
        </el-form-item>
        <el-form-item :label="t('integration.link809.userId')">
          <el-input-number v-model="dialog.form.userId" :min="0" :controls="false" style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('integration.link809.password')">
          <el-input
            v-model="dialog.form.password"
            type="password"
            show-password
            maxlength="8"
            :placeholder="dialog.editing ? t('integration.link809.keepBlank') : ''"
          />
        </el-form-item>
        <el-form-item :label="t('integration.link809.accessCode')">
          <el-input-number v-model="dialog.form.accessCode" :min="0" :controls="false" style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('integration.link809.platformId')">
          <el-input v-model="dialog.form.platformId" maxlength="11" />
        </el-form-item>
        <el-form-item :label="t('integration.link809.standard')">
          <el-radio-group v-model="dialog.form.standard">
            <el-radio value="2011">2011</el-radio>
            <el-radio value="2019">2019</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('integration.link809.protocolVersion')">
          <el-input v-model="dialog.form.protocolVersion" placeholder="1.0.0" />
        </el-form-item>
        <el-form-item :label="t('integration.link809.encrypt')" class="full">
          <el-switch v-model="dialog.form.encrypt" />
          <template v-if="dialog.form.encrypt">
            <el-input-number v-model="dialog.form.m1" :controls="false" placeholder="M1" class="ml-6 key" />
            <el-input-number v-model="dialog.form.ia1" :controls="false" placeholder="IA1" class="ml-6 key" />
            <el-input-number v-model="dialog.form.ic1" :controls="false" placeholder="IC1" class="ml-6 key" />
            <span class="muted ml-6">{{ t('integration.link809.keysHint') }}</span>
          </template>
        </el-form-item>
        <el-form-item :label="t('integration.link809.downIp')">
          <el-input
            v-model="dialog.form.downLinkIp"
            :placeholder="t('integration.link809.downIpPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('integration.link809.downPort')">
          <el-input-number v-model="dialog.form.downLinkPort" :min="1" :max="65535" />
        </el-form-item>
        <el-form-item :label="t('integration.link809.downBind')">
          <el-input
            v-model="dialog.form.downLinkBind"
            :placeholder="t('integration.link809.downBindPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('integration.link809.keepalive')">
          <el-input-number v-model="dialog.form.linkTestSeconds" :min="10" :max="600" />
        </el-form-item>
        <el-form-item :label="t('integration.link809.reportScope')" class="full">
          <VehicleScopeEditor v-model="dialog.form.scope" />
        </el-form-item>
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

    <el-dialog v-model="exchange.visible" :title="t('integration.link809.exchangeTitle')" width="520px">
      <el-form label-width="100px">
        <el-form-item :label="t('integration.link809.exchangeType')">
          <el-radio-group v-model="exchange.subType">
            <el-radio :value="0x1207">{{ t('integration.link809.exchangeApply') }}</el-radio>
            <el-radio :value="0x1208">{{ t('integration.link809.exchangeCancel') }}</el-radio>
            <el-radio :value="0x1209">{{ t('integration.link809.exchangeResend') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('integration.link809.plateNo')">
          <el-input v-model="exchange.plateNo" style="width: 180px" />
          <el-select v-model="exchange.plateColor" class="ml-6" style="width: 100px">
            <el-option v-for="c in plateColorOptions" :key="c.value" :label="c.label" :value="c.value" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('integration.link809.period')">
          <el-date-picker
            v-model="exchange.range"
            type="datetimerange"
            :start-placeholder="t('integration.link809.start')"
            :end-placeholder="t('integration.link809.end')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="exchange.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" @click="doExchange">{{ t('common.action.send') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.runtime {
  padding: 0 48px;
}

.key {
  width: 110px;
}
</style>
