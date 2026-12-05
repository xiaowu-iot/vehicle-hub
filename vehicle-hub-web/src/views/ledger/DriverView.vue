<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { computed, ref } from 'vue'
import type { FormRules } from 'element-plus'
import { driverApi } from '@/api/ledger'
import { useTable } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { usePermission } from '@/composables/usePermission'
import { useOrgStore } from '@/stores/org'
import type { DriverForm, DriverQuery, DriverView } from '@/types/ledger'
import OrgTreeSelect from '@/components/common/OrgTreeSelect.vue'
import TablePager from '@/components/common/TablePager.vue'
import ImportDialog from '@/components/common/ImportDialog.vue'

const { t } = useI18n()

const org = useOrgStore()
const { can } = usePermission()
const table = useTable((q) => driverApi.page(q), { keyword: '', orgId: undefined } as DriverQuery)
const dialog = useFormDialog<DriverForm>({
  name: '',
  phone: '',
  idCardNo: '',
  licenseNo: '',
  licenseClass: '',
  licenseExpiry: '',
  certificateNo: '',
  orgId: '',
  remark: '',
})
const importVisible = ref(false)
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('ledger.driver.nameRequired') }],
  orgId: [{ required: true, message: t('ledger.rule.orgRequired') }],
}))

// 后端按中文列名解析导入文件，列名必须保持中文
/** 导入的列名：后端中英文表头都认 */
const IMPORT_HEADERS = computed(() => t('ledger.import.headers.driver'))

/** 列表里身份证号是脱敏的，编辑时取详情拿完整号码 */
async function edit(row: DriverView) {
  const full = can('vehicle:manage') ? await driverApi.get(row.id).catch(() => row) : row
  dialog.open(row.id, {
    name: full.name,
    phone: full.phone ?? '',
    idCardNo: full.idCardNo ?? '',
    licenseNo: full.licenseNo ?? '',
    licenseClass: full.licenseClass ?? '',
    licenseExpiry: full.licenseExpiry ?? '',
    certificateNo: full.certificateNo ?? '',
    orgId: full.orgId,
    remark: full.remark ?? '',
  })
}

async function save() {
  if (await dialog.submit((f, id) => (id ? driverApi.update(id, f) : driverApi.create(f)))) void table.load()
}

async function remove(row: DriverView) {
  if (
    await confirmAction(
      t('ledger.driver.confirmRemove', { name: row.name }),
      () => driverApi.remove(row.id),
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
          <el-input v-model="table.query.keyword" :placeholder="t('ledger.driver.keyword')" clearable />
        </el-form-item>
        <el-form-item><OrgTreeSelect v-model="table.query.orgId" /></el-form-item>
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
          <el-button v-permission="'vehicle:manage'" type="primary" @click="dialog.open()">
            <el-icon><Plus /></el-icon>
            {{ t('ledger.driver.add') }}
          </el-button>
          <el-button v-permission="'vehicle:manage'" @click="importVisible = true">
            <el-icon><Upload /></el-icon>
            {{ t('common.action.import') }}
          </el-button>
          <el-button @click="driverApi.export(table.query)">
            <el-icon><Download /></el-icon>
            {{ t('common.action.export') }}
          </el-button>
        </div>
      </div>
      <el-table v-loading="table.loading" :data="table.rows" row-key="id">
        <el-table-column prop="name" :label="t('ledger.driver.name')" width="100" />
        <el-table-column prop="phone" :label="t('ledger.driver.phone')" width="130" />
        <el-table-column prop="idCardNo" :label="t('ledger.driver.idCardNo')" width="180" />
        <el-table-column prop="certificateNo" :label="t('ledger.driver.certificateNo')" min-width="160" />
        <el-table-column prop="licenseNo" :label="t('ledger.driver.licenseNo')" min-width="160" />
        <el-table-column prop="licenseClass" :label="t('ledger.driver.licenseClass')" width="90" />
        <el-table-column prop="licenseExpiry" :label="t('ledger.driver.licenseExpiry')" width="120" />
        <el-table-column :label="t('common.label.org')" min-width="120">
          <template #default="{ row }">{{ org.nameOf(row.orgId) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="120" fixed="right">
          <template #default="{ row }">
            <el-button v-permission="'vehicle:manage'" link type="primary" @click="edit(row as DriverView)">
              {{ t('common.action.edit') }}
            </el-button>
            <el-button v-permission="'vehicle:manage'" link type="danger" @click="remove(row as DriverView)">
              {{ t('common.action.delete') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('ledger.driver.edit') : t('ledger.driver.add')"
      width="620px"
    >
      <el-form
        :ref="dialog.bindForm"
        :model="dialog.form"
        :rules="rules"
        label-width="110px"
        class="vh-grid-form"
      >
        <el-form-item :label="t('ledger.driver.name')" prop="name">
          <el-input v-model="dialog.form.name" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('ledger.driver.phone')">
          <el-input v-model="dialog.form.phone" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('ledger.driver.idCardNo')">
          <el-input v-model="dialog.form.idCardNo" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('ledger.driver.certificateNo')">
          <el-input v-model="dialog.form.certificateNo" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('ledger.driver.licenseNo')">
          <el-input v-model="dialog.form.licenseNo" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('ledger.driver.licenseClass')">
          <el-input v-model="dialog.form.licenseClass" maxlength="8" placeholder="A1, B2…" />
        </el-form-item>
        <el-form-item :label="t('ledger.driver.licenseExpiry')">
          <el-date-picker v-model="dialog.form.licenseExpiry" type="date" value-format="YYYY-MM-DD" />
        </el-form-item>
        <el-form-item :label="t('ledger.field.ownerOrg')" prop="orgId">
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
      :title="t('ledger.driver.importTitle')"
      :url="driverApi.importUrl"
      :headers="IMPORT_HEADERS"
      @done="table.load()"
    />
  </div>
</template>
