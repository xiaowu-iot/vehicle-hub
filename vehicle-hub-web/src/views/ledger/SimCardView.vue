<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { computed, ref } from 'vue'
import type { FormRules } from 'element-plus'
import { simCardApi } from '@/api/ledger'
import { useTable } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { useOrgStore } from '@/stores/org'
import type { SimForm, SimQuery, SimView } from '@/types/ledger'
import { simStatus } from '@/utils/dicts'
import { formatTime } from '@/utils/format'
import OrgTreeSelect from '@/components/common/OrgTreeSelect.vue'
import TablePager from '@/components/common/TablePager.vue'
import ImportDialog from '@/components/common/ImportDialog.vue'

const { t } = useI18n()

const org = useOrgStore()
const table = useTable((q) => simCardApi.page(q), {
  keyword: '',
  orgId: undefined,
  status: undefined,
} as SimQuery)
const dialog = useFormDialog<SimForm>({
  iccid: '',
  msisdn: '',
  carrier: '',
  planName: '',
  status: 'ACTIVE',
  activatedAt: null,
  expiresAt: null,
  orgId: '',
  remark: '',
})
const importVisible = ref(false)
const rules = computed<FormRules>(() => ({
  iccid: [
    { required: true, message: t('ledger.sim.iccidRequired') },
    { pattern: /^[0-9A-Za-z]+$/, message: t('ledger.rule.alnum') },
  ],
  msisdn: [{ pattern: /^\d*$/, message: t('ledger.sim.digitsOnly') }],
  orgId: [{ required: true, message: t('ledger.rule.orgRequired') }],
}))

// 后端按中文列名解析导入文件，列名必须保持中文
/** 导入的列名：后端中英文表头都认 */
const IMPORT_HEADERS = computed(() => t('ledger.import.headers.sim'))

/** 到期前 30 天标黄，过期标红 */
function expiryType(expiresAt: string | null) {
  if (!expiresAt) return undefined
  const days = (Date.parse(expiresAt) - Date.now()) / 86_400_000
  return days < 0 ? 'danger' : days < 30 ? 'warning' : undefined
}

function edit(row: SimView) {
  dialog.open(row.id, {
    ...row,
    msisdn: row.msisdn ?? '',
    carrier: row.carrier ?? '',
    planName: row.planName ?? '',
    remark: row.remark ?? '',
  })
}

async function save() {
  if (await dialog.submit((f, id) => (id ? simCardApi.update(id, f) : simCardApi.create(f))))
    void table.load()
}

async function remove(row: SimView) {
  if (
    await confirmAction(
      t('ledger.sim.confirmRemove', { iccid: row.iccid }),
      () => simCardApi.remove(row.id),
      { danger: true },
    )
  )
    void table.load()
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item>
          <el-input v-model="table.query.keyword" :placeholder="t('ledger.sim.keyword')" clearable />
        </el-form-item>
        <el-form-item><OrgTreeSelect v-model="table.query.orgId" /></el-form-item>
        <el-form-item>
          <el-select v-model="table.query.status" :placeholder="t('common.label.status')" clearable>
            <el-option v-for="o in simStatus.options" :key="o.value" :label="o.label" :value="o.value" />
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
          <el-button v-permission="'device:manage'" type="primary" @click="dialog.open()">
            <el-icon><Plus /></el-icon>
            {{ t('ledger.sim.add') }}
          </el-button>
          <el-button v-permission="'device:manage'" @click="importVisible = true">
            <el-icon><Upload /></el-icon>
            {{ t('common.action.import') }}
          </el-button>
          <el-button @click="simCardApi.export(table.query)">
            <el-icon><Download /></el-icon>
            {{ t('common.action.export') }}
          </el-button>
        </div>
      </div>
      <el-table v-loading="table.loading" :data="table.rows" row-key="id">
        <el-table-column label="ICCID" min-width="190">
          <template #default="{ row }">
            <span class="mono">{{ row.iccid }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="msisdn" :label="t('ledger.sim.msisdn')" width="140" />
        <el-table-column prop="carrier" :label="t('ledger.sim.carrier')" width="100" />
        <el-table-column prop="planName" :label="t('ledger.sim.plan')" min-width="120" />
        <el-table-column :label="t('common.label.status')" width="90">
          <template #default="{ row }">
            <el-tag :type="simStatus.type(row.status)" size="small">{{ simStatus.label(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.sim.activatedAt')" width="120">
          <template #default="{ row }">{{ formatTime(row.activatedAt, 'YYYY-MM-DD') }}</template>
        </el-table-column>
        <el-table-column :label="t('ledger.sim.expiresAt')" width="120">
          <template #default="{ row }">
            <el-text :type="expiryType(row.expiresAt)">{{ formatTime(row.expiresAt, 'YYYY-MM-DD') }}</el-text>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.org')" min-width="120">
          <template #default="{ row }">{{ org.nameOf(row.orgId) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="120" fixed="right">
          <template #default="{ row }">
            <el-button v-permission="'device:manage'" link type="primary" @click="edit(row as SimView)">
              {{ t('common.action.edit') }}
            </el-button>
            <el-button v-permission="'device:manage'" link type="danger" @click="remove(row as SimView)">
              {{ t('common.action.delete') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('ledger.sim.edit') : t('ledger.sim.add')"
      width="620px"
    >
      <el-form
        :ref="dialog.bindForm"
        :model="dialog.form"
        :rules="rules"
        label-width="90px"
        class="vh-grid-form"
      >
        <el-form-item label="ICCID" prop="iccid" class="full">
          <el-input v-model="dialog.form.iccid" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('ledger.sim.msisdn')" prop="msisdn">
          <el-input v-model="dialog.form.msisdn" maxlength="20" />
        </el-form-item>
        <el-form-item :label="t('ledger.sim.carrier')">
          <el-input v-model="dialog.form.carrier" maxlength="16" :placeholder="t('ledger.sim.carrierHint')" />
        </el-form-item>
        <el-form-item :label="t('ledger.sim.plan')">
          <el-input v-model="dialog.form.planName" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('common.label.status')">
          <el-select v-model="dialog.form.status">
            <el-option v-for="o in simStatus.options" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ledger.sim.activatedAt')">
          <el-date-picker
            v-model="dialog.form.activatedAt"
            type="date"
            value-format="YYYY-MM-DDTHH:mm:ss.SSSZ"
          />
        </el-form-item>
        <el-form-item :label="t('ledger.sim.expiresAt')">
          <el-date-picker
            v-model="dialog.form.expiresAt"
            type="date"
            value-format="YYYY-MM-DDTHH:mm:ss.SSSZ"
          />
        </el-form-item>
        <el-form-item :label="t('ledger.field.ownerOrg')" prop="orgId" class="full">
          <OrgTreeSelect v-model="dialog.form.orgId" :clearable="false" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')" class="full">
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

    <ImportDialog
      v-model="importVisible"
      :title="t('ledger.sim.importTitle')"
      :url="simCardApi.importUrl"
      :headers="IMPORT_HEADERS"
      @done="table.load()"
    />
  </div>
</template>
