<script setup lang="ts">
import { reactive, ref, shallowRef } from 'vue'
import type { UploadFile } from 'element-plus'
import { ElMessage } from 'element-plus'
import { otaApi } from '@/api/ops'
import { useTable } from '@/composables/useTable'
import { confirmAction } from '@/composables/useConfirm'
import type { Id } from '@/types/common'
import type { OtaItemStatus, OtaPackage, OtaTask, OtaTaskItem, OtaTaskStatus } from '@/types/ops'
import { formatBytes, formatTime } from '@/utils/format'
import { t } from '@/locales'
import TablePager from '@/components/common/TablePager.vue'
import VehicleSelect from '@/components/common/VehicleSelect.vue'

/** 远程升级：上传升级包 → 选车辆建升级任务（给主终端下发 0x8108，按并发数排队）→ 看每台的结果，失败的重试 */
type Tag = 'info' | 'primary' | 'success' | 'danger' | 'warning'
const TASK_STATUS: Record<OtaTaskStatus, { label: string; type: Tag }> = {
  RUNNING: {
    get label() {
      return t('system.ota.taskStatus.RUNNING')
    },
    type: 'primary',
  },
  COMPLETED: {
    get label() {
      return t('system.ota.taskStatus.COMPLETED')
    },
    type: 'success',
  },
  CANCELLED: {
    get label() {
      return t('system.ota.taskStatus.CANCELLED')
    },
    type: 'info',
  },
}
const ITEM_STATUS: Record<OtaItemStatus, { label: string; type: Tag }> = {
  WAITING: {
    get label() {
      return t('system.ota.itemStatus.WAITING')
    },
    type: 'info',
  },
  SENDING: {
    get label() {
      return t('system.ota.itemStatus.SENDING')
    },
    type: 'primary',
  },
  SUCCESS: {
    get label() {
      return t('system.ota.itemStatus.SUCCESS')
    },
    type: 'success',
  },
  // 终端报告升级成功（0x0108）
  UPGRADED: {
    get label() {
      return t('terminalOps.otaStatus.UPGRADED')
    },
    type: 'success',
  },
  FAILED: {
    get label() {
      return t('system.ota.itemStatus.FAILED')
    },
    type: 'danger',
  },
  OFFLINE: {
    get label() {
      return t('system.ota.itemStatus.OFFLINE')
    },
    type: 'warning',
  },
  CANCELLED: {
    get label() {
      return t('system.ota.itemStatus.CANCELLED')
    },
    type: 'info',
  },
}
const UPGRADE_TYPES: Record<number, string> = {
  get 0() {
    return t('system.ota.upgradeTypes.terminal')
  },
  get 12() {
    return t('system.ota.upgradeTypes.icReader')
  },
  get 52() {
    return t('system.ota.upgradeTypes.beidou')
  },
}

const tab = ref('tasks')
const packages = useTable((q) => otaApi.packages(q), { keyword: '' })
const tasks = useTable((q) => otaApi.tasks(q), {}, { refreshOnActivated: true })

const upload = reactive({
  visible: false,
  saving: false,
  file: null as File | null,
  name: '',
  upgradeType: 0,
  makerId: '',
  version: '',
  sha256: '',
  remark: '',
})
const create = reactive({
  visible: false,
  saving: false,
  pkg: null as OtaPackage | null,
  name: '',
  vehicleIds: [] as Id[],
  concurrency: 20,
})
const detail = reactive({
  visible: false,
  task: null as OtaTask | null,
  status: undefined as OtaItemStatus | undefined,
})
const items = shallowRef<OtaTaskItem[]>([])
const itemsLoading = ref(false)

function onFile(f: UploadFile) {
  upload.file = f.raw ?? null
  if (f.raw && !upload.name) upload.name = f.raw.name.replace(/\.[^.]+$/, '')
}

async function doUpload() {
  if (!upload.file || !upload.name.trim() || !upload.makerId.trim() || !upload.version.trim()) {
    ElMessage.warning(t('system.ota.uploadRequired'))
    return
  }
  upload.saving = true
  try {
    await otaApi.upload(upload.file, {
      name: upload.name.trim(),
      upgradeType: upload.upgradeType,
      makerId: upload.makerId.trim(),
      version: upload.version.trim(),
      sha256: upload.sha256.trim(),
      remark: upload.remark,
    })
    ElMessage.success(t('system.ota.uploaded'))
    upload.visible = false
    void packages.load()
  } finally {
    upload.saving = false
  }
}

function openCreate(pkg: OtaPackage) {
  Object.assign(create, {
    visible: true,
    pkg,
    name: `${pkg.name} ${pkg.version}`,
    vehicleIds: [],
    concurrency: 20,
  })
}

async function doCreate() {
  if (!create.pkg || !create.vehicleIds.length) {
    ElMessage.warning(t('ledger.terminal.selectVehicle'))
    return
  }
  create.saving = true
  try {
    await otaApi.createTask({
      name: create.name.trim() || create.pkg.name,
      packageId: create.pkg.id,
      vehicleIds: create.vehicleIds,
      concurrency: create.concurrency,
    })
    ElMessage.success(t('system.ota.created'))
    create.visible = false
    tab.value = 'tasks'
    void tasks.load()
  } finally {
    create.saving = false
  }
}

async function loadItems() {
  if (!detail.task) return
  itemsLoading.value = true
  try {
    items.value = (await otaApi.items(detail.task.id, { status: detail.status, page: 1, size: 500 })).items
  } finally {
    itemsLoading.value = false
  }
}

function openDetail(task: OtaTask) {
  Object.assign(detail, { visible: true, task, status: undefined })
  void loadItems()
}

async function cancel(task: OtaTask) {
  if (await confirmAction(t('system.ota.confirmCancel', { name: task.name }), () => otaApi.cancel(task.id)))
    void tasks.load()
}

async function retry(task: OtaTask) {
  const n = await otaApi.retry(task.id)
  ElMessage.success(t('system.ota.requeued', { n }))
  void tasks.load()
}

async function removePackage(pkg: OtaPackage) {
  if (
    await confirmAction(
      t('system.ota.confirmRemovePackage', { name: pkg.name }),
      () => otaApi.removePackage(pkg.id),
      { danger: true },
    )
  )
    void packages.load()
}

const done = (task: OtaTask) =>
  succeeded(task) +
  (task.progress.FAILED ?? 0) +
  (task.progress.OFFLINE ?? 0) +
  (task.progress.CANCELLED ?? 0)
/** 已收到升级包和已报告升级成功都算成功 */
const succeeded = (task: OtaTask) => (task.progress.SUCCESS ?? 0) + (task.progress.UPGRADED ?? 0)
</script>

<template>
  <div class="vh-page">
    <el-tabs v-model="tab" class="vh-card">
      <el-tab-pane :label="t('system.ota.tasks')" name="tasks">
        <el-table v-loading="tasks.loading" :data="tasks.rows" row-key="id">
          <el-table-column prop="name" :label="t('system.ota.task')" min-width="160" />
          <el-table-column :label="t('system.ota.package')" min-width="150">
            <template #default="{ row }">
              {{ row.packageName }}
              <span class="muted">{{ row.version }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('common.label.status')" width="90">
            <template #default="{ row }">
              <el-tag :type="TASK_STATUS[row.status as OtaTaskStatus].type" size="small">
                {{ TASK_STATUS[row.status as OtaTaskStatus].label }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('system.ota.progress')" min-width="220">
            <template #default="{ row }">
              <el-progress
                :percentage="row.total ? Math.round((done(row as OtaTask) / row.total) * 100) : 0"
                :stroke-width="10"
              />
              <div class="muted progress-text">
                {{
                  t('system.ota.progressText', {
                    ok: succeeded(row as OtaTask),
                    failed: row.progress.FAILED ?? 0,
                    offline: row.progress.OFFLINE ?? 0,
                    total: row.total,
                  })
                }}
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="concurrency" :label="t('system.ota.concurrencyShort')" width="70" />
          <el-table-column prop="createdBy" :label="t('system.ota.createdBy')" width="100" />
          <el-table-column :label="t('system.ota.startedAt')" width="170">
            <template #default="{ row }">{{ formatTime(row.startedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('common.label.actions')" width="170" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row as OtaTask)">
                {{ t('system.ota.details') }}
              </el-button>
              <el-button
                v-if="(row.progress.FAILED ?? 0) + (row.progress.OFFLINE ?? 0) > 0"
                link
                type="primary"
                @click="retry(row as OtaTask)"
              >
                {{ t('system.ota.retryFailed') }}
              </el-button>
              <el-button v-if="row.status === 'RUNNING'" link type="warning" @click="cancel(row as OtaTask)">
                {{ t('common.action.cancel') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <TablePager :table="tasks" />
      </el-tab-pane>

      <el-tab-pane :label="t('system.ota.package')" name="packages">
        <div class="vh-toolbar">
          <el-form class="vh-query" @submit.prevent="packages.search()">
            <el-form-item>
              <el-input v-model="packages.query.keyword" :placeholder="t('system.ota.keyword')" clearable />
            </el-form-item>
            <el-button type="primary" native-type="submit">
              <el-icon><Search /></el-icon>
              {{ t('common.action.search') }}
            </el-button>
          </el-form>
          <el-button type="primary" @click="upload.visible = true">
            <el-icon><Upload /></el-icon>
            {{ t('system.ota.uploadPackage') }}
          </el-button>
        </div>
        <el-table v-loading="packages.loading" :data="packages.rows" row-key="id">
          <el-table-column prop="name" :label="t('common.label.name')" min-width="150" />
          <el-table-column :label="t('common.label.type')" width="110">
            <template #default="{ row }">{{ UPGRADE_TYPES[row.upgradeType] ?? row.upgradeType }}</template>
          </el-table-column>
          <el-table-column prop="makerId" :label="t('ledger.terminal.makerId')" width="110" />
          <el-table-column prop="version" :label="t('ledger.registration.version')" width="120" />
          <el-table-column
            prop="fileName"
            :label="t('ledger.import.file')"
            min-width="150"
            show-overflow-tooltip
          />
          <el-table-column :label="t('system.ota.size')" width="100">
            <template #default="{ row }">{{ formatBytes(row.size) }}</template>
          </el-table-column>
          <el-table-column :label="t('system.ota.uploadedAt')" width="170">
            <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('common.label.actions')" width="150" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openCreate(row as OtaPackage)">
                {{ t('system.ota.createTask') }}
              </el-button>
              <el-button link type="danger" @click="removePackage(row as OtaPackage)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <TablePager :table="packages" />
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="upload.visible" :title="t('system.ota.uploadPackage')" width="520px">
      <el-form label-width="130px">
        <el-form-item :label="t('ledger.import.file')">
          <el-upload :auto-upload="false" :limit="1" :on-change="onFile">
            <el-button>
              <el-icon><Upload /></el-icon>
              {{ t('ledger.import.chooseFile') }}
            </el-button>
          </el-upload>
        </el-form-item>
        <el-form-item :label="t('common.label.name')">
          <el-input v-model="upload.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('system.ota.upgradeType')">
          <el-radio-group v-model="upload.upgradeType">
            <el-radio v-for="(label, value) in UPGRADE_TYPES" :key="value" :value="Number(value)">
              {{ label }}
            </el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('ledger.terminal.makerId')">
          <el-input v-model="upload.makerId" maxlength="16" />
        </el-form-item>
        <el-form-item :label="t('system.ota.versionNo')">
          <el-input v-model="upload.version" maxlength="64" />
        </el-form-item>
        <el-form-item label="SHA-256">
          <el-input v-model="upload.sha256" :placeholder="t('system.ota.sha256Hint')" class="mono" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="upload.remark" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="upload.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="upload.saving" @click="doUpload">
          {{ t('common.action.upload') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="create.visible"
      :title="
        t('system.ota.createTitle', { name: create.pkg?.name ?? '', version: create.pkg?.version ?? '' })
      "
      width="560px"
    >
      <el-form label-width="110px">
        <el-form-item :label="t('system.ota.taskName')">
          <el-input v-model="create.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('ledger.terminal.vehicle')">
          <VehicleSelect v-model="create.vehicleIds" multiple style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('system.ota.concurrency')">
          <el-input-number v-model="create.concurrency" :min="1" :max="1000" />
          <span class="muted ml-6">{{ t('system.ota.concurrencyHint') }}</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="create.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="create.saving" @click="doCreate">
          {{ t('system.ota.createAndStart') }}
        </el-button>
      </template>
    </el-dialog>

    <el-drawer
      v-model="detail.visible"
      :title="t('system.ota.detailTitle', { name: detail.task?.name ?? '' })"
      size="760px"
    >
      <el-radio-group v-model="detail.status" size="small" class="item-filter" @change="loadItems">
        <el-radio-button :value="undefined">{{ t('common.label.all') }}</el-radio-button>
        <el-radio-button v-for="(s, k) in ITEM_STATUS" :key="k" :value="k">{{ s.label }}</el-radio-button>
      </el-radio-group>
      <el-table v-loading="itemsLoading" :data="items" row-key="id" size="small">
        <el-table-column prop="plateNo" :label="t('ledger.field.plate')" width="110" />
        <el-table-column :label="t('ledger.field.terminal')" width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.status')" width="80">
          <template #default="{ row }">
            <el-tag :type="ITEM_STATUS[row.status as OtaItemStatus].type" size="small">
              {{ ITEM_STATUS[row.status as OtaItemStatus].label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="attempts" :label="t('system.ota.attempts')" width="60" />
        <el-table-column
          prop="error"
          :label="t('system.audit.reason')"
          min-width="150"
          show-overflow-tooltip
        />
        <el-table-column :label="t('system.ota.finishedAt')" width="150">
          <template #default="{ row }">{{ formatTime(row.finishedAt, 'MM-DD HH:mm:ss') }}</template>
        </el-table-column>
      </el-table>
    </el-drawer>
  </div>
</template>

<style scoped>
.progress-text {
  font-size: 12px;
}

.item-filter {
  margin-bottom: 10px;
}
</style>
