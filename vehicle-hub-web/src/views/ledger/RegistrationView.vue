<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { reactive } from 'vue'
import { ElMessage } from 'element-plus'
import { registrationApi } from '@/api/ledger'
import { useTable } from '@/composables/useTable'
import { confirmAction } from '@/composables/useConfirm'
import type { Id } from '@/types/common'
import type { PendingRegistration, RegistrationStatus } from '@/types/ledger'
import { registrationStatus } from '@/utils/dicts'
import { formatTime } from '@/utils/format'
import OrgTreeSelect from '@/components/common/OrgTreeSelect.vue'
import PlateTag from '@/components/common/PlateTag.vue'
import TablePager from '@/components/common/TablePager.vue'

const { t } = useI18n()

const table = useTable((q) => registrationApi.page(q), {
  keyword: '',
  status: 'PENDING' as RegistrationStatus | undefined,
})
const approve = reactive({
  visible: false,
  row: null as PendingRegistration | null,
  orgId: undefined as Id | undefined,
  createVehicle: true,
  saving: false,
})

function openApprove(row: PendingRegistration) {
  Object.assign(approve, { visible: true, row, orgId: undefined, createVehicle: !!row.plateNo })
}

async function doApprove() {
  if (!approve.row || !approve.orgId) {
    ElMessage.warning(t('ledger.rule.orgRequired'))
    return
  }
  approve.saving = true
  try {
    await registrationApi.approve(approve.row.id, approve.orgId, approve.createVehicle)
    ElMessage.success(t('ledger.registration.approved'))
    approve.visible = false
    void table.load()
  } finally {
    approve.saving = false
  }
}

async function reject(row: PendingRegistration) {
  if (
    await confirmAction(t('ledger.registration.confirmReject', { id: row.terminalId }), () =>
      registrationApi.reject(row.id),
    )
  )
    void table.load()
}

async function remove(row: PendingRegistration) {
  if (
    await confirmAction(t('ledger.registration.confirmRemove'), () => registrationApi.remove(row.id), {
      danger: true,
    })
  )
    void table.load()
}
</script>

<template>
  <div class="vh-page">
    <el-alert type="info" :closable="false" show-icon>
      <template #title>
        {{ t('ledger.registration.alert') }}
      </template>
    </el-alert>
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item>
          <el-input v-model="table.query.keyword" :placeholder="t('ledger.registration.keyword')" clearable />
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.status" :placeholder="t('common.label.status')" clearable>
            <el-option
              v-for="o in registrationStatus.options"
              :key="o.value"
              :label="o.label"
              :value="o.value"
            />
          </el-select>
        </el-form-item>
        <el-button type="primary" native-type="submit">
          <el-icon><Search /></el-icon>
          {{ t('common.action.search') }}
        </el-button>
      </el-form>
    </div>
    <div class="vh-card vh-table-card">
      <el-table v-loading="table.loading" :data="table.rows" row-key="id">
        <el-table-column :label="t('ledger.field.terminalNo')" min-width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.field.plate')" width="130">
          <template #default="{ row }">
            <PlateTag v-if="row.plateNo" :plate="row.plateNo" :color="row.plateColor" />
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column prop="protocolVersion" :label="t('ledger.registration.version')" width="80" />
        <el-table-column prop="makerId" :label="t('ledger.registration.maker')" width="100" />
        <el-table-column prop="model" :label="t('ledger.field.model')" min-width="110" />
        <el-table-column prop="deviceNo" :label="t('ledger.field.deviceNo')" min-width="110" />
        <el-table-column
          prop="remoteAddress"
          :label="t('ledger.registration.remoteAddress')"
          min-width="150"
        />
        <el-table-column prop="attempts" :label="t('ledger.registration.attempts')" width="90" />
        <el-table-column :label="t('ledger.registration.lastAttempt')" width="160">
          <template #default="{ row }">{{ formatTime(row.lastAttemptAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.status')" width="90">
          <template #default="{ row }">
            <el-tag :type="registrationStatus.type(row.status)" size="small">
              {{ registrationStatus.label(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="160" fixed="right">
          <template #default="{ row }">
            <template v-if="row.status === 'PENDING'">
              <el-button link type="primary" @click="openApprove(row as PendingRegistration)">
                {{ t('ledger.registration.approve') }}
              </el-button>
              <el-button link type="warning" @click="reject(row as PendingRegistration)">
                {{ t('ledger.registration.reject') }}
              </el-button>
            </template>
            <el-button link type="danger" @click="remove(row as PendingRegistration)">
              {{ t('common.action.delete') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>

    <el-dialog
      v-model="approve.visible"
      :title="t('ledger.registration.approveTitle', { id: approve.row?.terminalId ?? '' })"
      width="460px"
    >
      <el-form label-width="90px">
        <el-form-item :label="t('ledger.field.ownerOrg')">
          <OrgTreeSelect v-model="approve.orgId" />
        </el-form-item>
        <el-form-item :label="t('ledger.registration.createVehicle')">
          <el-switch v-model="approve.createVehicle" :disabled="!approve.row?.plateNo" />
          <span class="muted ml-6">
            {{
              approve.row?.plateNo
                ? t('ledger.registration.byPlate', { plate: approve.row.plateNo })
                : t('ledger.registration.noPlate')
            }}
          </span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="approve.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="approve.saving" @click="doApprove">
          {{ t('ledger.registration.approve') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
