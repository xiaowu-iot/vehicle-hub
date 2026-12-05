<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { computed, ref } from 'vue'
import type { FormRules } from 'element-plus'
import { vehicleApi } from '@/api/ledger'
import { useTable } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { useOrgStore } from '@/stores/org'
import type { VehicleForm, VehicleQuery, VehicleView } from '@/types/ledger'
import { plateColorOptions } from '@/utils/jt808'
import { formatTime } from '@/utils/format'
import OrgTreeSelect from '@/components/common/OrgTreeSelect.vue'
import PlateTag from '@/components/common/PlateTag.vue'
import TablePager from '@/components/common/TablePager.vue'
import ImportDialog from '@/components/common/ImportDialog.vue'
import VehicleIconPicker from '@/components/common/VehicleIconPicker.vue'
import { iconLabel, vehicleSvg } from '@/components/map/vehicleIcons'
import { STATUS_COLORS } from '@/composables/useVehicleColors'

const { t } = useI18n()

const org = useOrgStore()
const table = useTable((q) => vehicleApi.page(q), {
  keyword: '',
  orgId: undefined,
  vehicleType: '',
} as VehicleQuery)
const dialog = useFormDialog<VehicleForm>({
  plateNo: '',
  plateColor: 2,
  vin: '',
  vehicleType: '',
  icon: null,
  orgId: '',
  remark: '',
})
const importVisible = ref(false)
const iconPopover = ref(false)
/** 车标预览：列表和表单里用行驶状态的颜色画 */
const iconSvg = (code: string | null, size: number) => vehicleSvg(code, STATUS_COLORS.driving, size)

const rules = computed<FormRules>(() => ({
  plateNo: [{ required: true, message: t('ledger.vehicle.plateNoRequired') }],
  plateColor: [{ required: true, message: t('ledger.vehicle.plateColorRequired') }],
  vin: [{ pattern: /^[A-HJ-NPR-Z0-9]*$/, message: t('ledger.vehicle.vinPattern') }],
  orgId: [{ required: true, message: t('ledger.rule.orgRequired') }],
}))

// 后端按中文列名解析导入文件，列名必须保持中文
/** 导入的列名：后端中英文表头都认 */
const IMPORT_HEADERS = computed(() => t('ledger.import.headers.vehicle'))

function edit(row: VehicleView) {
  dialog.open(row.id, {
    ...row,
    vin: row.vin ?? '',
    vehicleType: row.vehicleType ?? '',
    icon: row.icon,
    remark: row.remark ?? '',
  })
}

async function save() {
  if (await dialog.submit((form, id) => (id ? vehicleApi.update(id, form) : vehicleApi.create(form))))
    void table.load()
}

async function remove(row: VehicleView) {
  if (
    await confirmAction(
      t('ledger.vehicle.confirmRemove', { plate: row.plateNo }),
      () => vehicleApi.remove(row.id),
      {
        danger: true,
      },
    )
  ) {
    void table.load()
  }
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item>
          <el-input v-model="table.query.keyword" :placeholder="t('ledger.vehicle.keyword')" clearable />
        </el-form-item>
        <el-form-item><OrgTreeSelect v-model="table.query.orgId" /></el-form-item>
        <el-form-item>
          <el-input v-model="table.query.vehicleType" :placeholder="t('ledger.vehicle.type')" clearable />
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
          <el-button v-permission="'vehicle:manage'" type="primary" @click="dialog.open()">
            <el-icon><Plus /></el-icon>
            {{ t('ledger.vehicle.add') }}
          </el-button>
          <el-button v-permission="'vehicle:manage'" @click="importVisible = true">
            <el-icon><Upload /></el-icon>
            {{ t('common.action.import') }}
          </el-button>
          <el-button @click="vehicleApi.export(table.query)">
            <el-icon><Download /></el-icon>
            {{ t('common.action.export') }}
          </el-button>
        </div>
      </div>
      <el-table v-loading="table.loading" :data="table.rows" row-key="id">
        <el-table-column :label="t('ledger.vehicle.icon')" width="64" align="center">
          <template #default="{ row }">
            <!-- eslint-disable-next-line vue/no-v-html -->
            <span class="icon-cell" :title="iconLabel(row.icon)" v-html="iconSvg(row.icon, 28)" />
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.field.plate')" width="130">
          <template #default="{ row }"><PlateTag :plate="row.plateNo" :color="row.plateColor" /></template>
        </el-table-column>
        <el-table-column prop="vin" label="VIN" min-width="170" />
        <el-table-column prop="vehicleType" :label="t('ledger.vehicle.type')" width="120" />
        <el-table-column :label="t('common.label.org')" min-width="140">
          <template #default="{ row }">{{ org.nameOf(row.orgId) }}</template>
        </el-table-column>
        <el-table-column :label="t('ledger.field.terminal')" min-width="150">
          <template #default="{ row }">
            <span v-if="!row.terminalIds.length" class="muted">{{ t('ledger.field.unbound') }}</span>
            <span v-else class="mono">{{ row.terminalIds.join(', ') }}</span>
          </template>
        </el-table-column>
        <el-table-column
          prop="remark"
          :label="t('common.label.remark')"
          min-width="120"
          show-overflow-tooltip
        />
        <el-table-column :label="t('common.label.createdAt')" width="170">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="200" fixed="right">
          <template #default="{ row }">
            <router-link
              v-permission="'monitor:view'"
              :to="{ name: 'monitor', query: { vehicleId: row.id } }"
              class="vh-op-link"
            >
              {{ t('ledger.vehicle.locate') }}
            </router-link>
            <router-link
              v-permission="'track:view'"
              :to="{ name: 'track', query: { vehicleId: row.id } }"
              class="vh-op-link"
            >
              {{ t('ledger.vehicle.track') }}
            </router-link>
            <el-button v-permission="'vehicle:manage'" link type="primary" @click="edit(row as VehicleView)">
              {{ t('common.action.edit') }}
            </el-button>
            <el-button v-permission="'vehicle:manage'" link type="danger" @click="remove(row as VehicleView)">
              {{ t('common.action.delete') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('ledger.vehicle.edit') : t('ledger.vehicle.add')"
      width="520px"
    >
      <el-form :ref="dialog.bindForm" :model="dialog.form" :rules="rules" label-width="90px">
        <el-form-item :label="t('ledger.vehicle.plateNo')" prop="plateNo">
          <el-input v-model="dialog.form.plateNo" maxlength="16" />
        </el-form-item>
        <el-form-item :label="t('ledger.vehicle.plateColor')" prop="plateColor">
          <el-select v-model="dialog.form.plateColor">
            <el-option v-for="c in plateColorOptions" :key="c.value" :label="c.label" :value="c.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="VIN" prop="vin">
          <el-input v-model="dialog.form.vin" maxlength="17" />
        </el-form-item>
        <el-form-item :label="t('ledger.vehicle.type')">
          <el-input
            v-model="dialog.form.vehicleType"
            maxlength="32"
            :placeholder="t('ledger.vehicle.typeHint')"
          />
        </el-form-item>
        <el-form-item :label="t('ledger.vehicle.mapIcon')">
          <el-popover v-model:visible="iconPopover" trigger="click" placement="bottom-start" :width="600">
            <template #reference>
              <button type="button" class="icon-current">
                <!-- eslint-disable-next-line vue/no-v-html -->
                <span class="icon-current__svg" v-html="iconSvg(dialog.form.icon, 32)" />
                <span>{{ iconLabel(dialog.form.icon) }}</span>
                <el-icon class="icon-current__arrow"><ArrowDown /></el-icon>
              </button>
            </template>
            <VehicleIconPicker v-model="dialog.form.icon" @update:model-value="iconPopover = false" />
          </el-popover>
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

    <ImportDialog
      v-model="importVisible"
      :title="t('ledger.vehicle.importTitle')"
      :url="vehicleApi.importUrl"
      :headers="IMPORT_HEADERS"
      @done="table.load()"
    />
  </div>
</template>

<style scoped lang="scss">
.icon-cell {
  display: inline-flex;
  vertical-align: middle;
}

.icon-current {
  display: inline-flex;
  gap: 8px;
  align-items: center;
  height: 40px;
  padding: 0 10px 0 6px;
  font-size: 14px;
  color: var(--el-text-color-regular);
  cursor: pointer;
  background: var(--el-fill-color-blank);
  border: 1px solid var(--el-border-color);
  border-radius: var(--el-border-radius-base);

  &:hover {
    border-color: var(--el-color-primary-light-5);
  }

  &__svg {
    display: inline-flex;
  }

  &__arrow {
    color: var(--el-text-color-placeholder);
  }
}
</style>
