<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { otaApi } from '@/api/ops'
import type { Id } from '@/types/common'
import type { OtaItemStatus, OtaPackage, OtaTerminalItem } from '@/types/ops'
import { formatBytes, formatTime } from '@/utils/format'
import { useTerminalOps } from './context'

/**
 * 升级：从升级包里选一个，给这台终端建一个只有它的升级任务（0x8108，终端没绑车也可以）；
 * 下面是这台终端的升级记录，有在进行中的就每 5 秒刷新一次，直到终端报告结果（0x0108）。
 */
const { t } = useI18n()
const ops = useTerminalOps()

const UPGRADE_TYPES = [0, 12, 52]
type Tag = 'info' | 'primary' | 'success' | 'danger' | 'warning'
const STATUS_TAG: Record<OtaItemStatus, Tag> = {
  WAITING: 'info',
  SENDING: 'primary',
  SUCCESS: 'primary',
  UPGRADED: 'success',
  FAILED: 'danger',
  OFFLINE: 'warning',
  CANCELLED: 'info',
}
/** 进度条：排队 → 下发中 → 终端已收到 → 升级完成 */
const STEP: Record<OtaItemStatus, number> = {
  WAITING: 0,
  SENDING: 1,
  SUCCESS: 2,
  UPGRADED: 4,
  FAILED: 1,
  OFFLINE: 1,
  CANCELLED: 0,
}
/** 这些状态还会变：排队、下发中、等终端报告结果 */
const ACTIVE: OtaItemStatus[] = ['WAITING', 'SENDING', 'SUCCESS']

const packages = shallowRef<OtaPackage[]>([])
const packageId = ref<Id>()
const keyword = ref('')
const items = shallowRef<OtaTerminalItem[]>([])
const loading = ref(false)
const starting = ref(false)
let timer: ReturnType<typeof setInterval> | undefined

const selected = computed(() => packages.value.find((p) => p.id === packageId.value))
const latest = computed(() => items.value[0])
const makerMismatch = computed(
  () => !!selected.value && !!ops.makerId.value && selected.value.makerId !== ops.makerId.value,
)

async function searchPackages(kw = keyword.value) {
  keyword.value = kw
  packages.value = (await otaApi.packages({ keyword: kw || undefined, page: 1, size: 50 })).items
}

async function loadItems() {
  loading.value = true
  try {
    items.value = (await otaApi.terminalItems(ops.terminalId.value, { page: 1, size: 20 })).items
  } finally {
    loading.value = false
  }
}

/** 有进行中的升级时轮询 */
watch(items, (list) => {
  const active = list.some((i) => ACTIVE.includes(i.status))
  if (active && !timer) timer = setInterval(() => void loadItems(), 5000)
  if (!active && timer) {
    clearInterval(timer)
    timer = undefined
  }
})

async function start() {
  const pkg = selected.value
  if (!pkg) return
  try {
    await ElMessageBox.confirm(
      t('terminalOps.upgrade.confirm', {
        name: pkg.name,
        version: pkg.version,
        terminal: ops.terminalId.value,
      }),
      t('terminalOps.upgrade.start'),
      {
        type: 'warning',
        confirmButtonText: t('terminalOps.upgrade.start'),
        cancelButtonText: t('common.action.cancel'),
      },
    )
  } catch {
    return
  }
  starting.value = true
  try {
    await otaApi.createTask({
      name: `${pkg.name} ${pkg.version} · ${ops.terminalId.value}`,
      packageId: pkg.id,
      terminalIds: [ops.terminalId.value],
      concurrency: 1,
    })
    ElMessage.success(t('terminalOps.upgrade.started'))
    await loadItems()
  } finally {
    starting.value = false
  }
}

const statusLabel = (s: OtaItemStatus) => t(`terminalOps.otaStatus.${s}`)
const stepStatus = (item: OtaTerminalItem) =>
  item.status === 'FAILED' || item.status === 'OFFLINE'
    ? 'error'
    : item.status === 'UPGRADED'
      ? 'success'
      : 'process'

onMounted(() => {
  void searchPackages()
  void loadItems()
})
onBeforeUnmount(() => clearInterval(timer))
</script>

<template>
  <div class="ops-upgrade">
    <section class="ops-upgrade__start">
      <h4 class="ops-section__sub">
        {{ t('terminalOps.upgrade.title') }}
        <span class="mono muted">0x8108 → 0x0108</span>
      </h4>
      <div class="ops-upgrade__pick">
        <el-select
          v-model="packageId"
          filterable
          remote
          :remote-method="searchPackages"
          :placeholder="t('terminalOps.upgrade.pickPackage')"
          class="ops-upgrade__select"
        >
          <el-option v-for="p in packages" :key="p.id" :value="p.id" :label="`${p.name} ${p.version}`">
            <span>{{ p.name }}</span>
            <span class="muted ops-upgrade__opt">{{ p.version }} · {{ p.makerId }}</span>
          </el-option>
        </el-select>
        <el-button
          type="primary"
          :disabled="!selected || !ops.online.value"
          :loading="starting"
          @click="start"
        >
          <el-icon><Upload /></el-icon>
          {{ t('terminalOps.upgrade.start') }}
        </el-button>
        <router-link to="/ota" class="ops-upgrade__link">{{ t('terminalOps.upgrade.manage') }}</router-link>
      </div>
      <el-descriptions v-if="selected" :column="2" size="small" border class="ops-upgrade__pkg">
        <el-descriptions-item :label="t('terminalOps.upgrade.type')">
          {{
            UPGRADE_TYPES.includes(selected.upgradeType)
              ? t(`terminalOps.upgrade.types.${selected.upgradeType}`)
              : selected.upgradeType
          }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('terminalOps.upgrade.version')">
          {{ selected.version }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('terminalOps.upgrade.makerId')">
          {{ selected.makerId }}
          <el-tag v-if="makerMismatch" type="warning" size="small" class="ml-6">
            {{ t('terminalOps.upgrade.makerMismatch', { maker: ops.makerId.value }) }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item :label="t('terminalOps.upgrade.size')">
          {{ formatBytes(selected.size) }}
        </el-descriptions-item>
      </el-descriptions>
      <p v-else-if="!packages.length" class="muted ops-upgrade__empty">
        {{ t('terminalOps.upgrade.noPackage') }}
      </p>
    </section>

    <section>
      <div class="ops-section__head">
        <span class="ops-section__title">{{ t('terminalOps.upgrade.history') }}</span>
        <el-button size="small" :loading="loading" @click="loadItems">
          <el-icon><Refresh /></el-icon>
          {{ t('common.action.refresh') }}
        </el-button>
      </div>

      <div v-if="latest" class="ops-upgrade__latest">
        <div class="ops-upgrade__latest-head">
          <b>{{ latest.taskName }}</b>
          <el-tag :type="STATUS_TAG[latest.status]" size="small">{{ statusLabel(latest.status) }}</el-tag>
        </div>
        <el-steps
          :active="STEP[latest.status]"
          :process-status="stepStatus(latest)"
          finish-status="success"
          simple
        >
          <el-step :title="t('terminalOps.upgrade.step.queued')" />
          <el-step :title="t('terminalOps.upgrade.step.sending')" />
          <el-step :title="t('terminalOps.upgrade.step.received')" />
          <el-step :title="t('terminalOps.upgrade.step.upgraded')" />
        </el-steps>
        <p v-if="latest.status === 'SUCCESS'" class="muted ops-upgrade__note">
          {{ t('terminalOps.upgrade.waitingResult') }}
        </p>
        <p v-if="latest.error" class="text-danger ops-upgrade__note">{{ latest.error }}</p>
      </div>

      <el-table
        v-loading="loading"
        :data="items"
        size="small"
        :empty-text="t('terminalOps.upgrade.noHistory')"
      >
        <el-table-column :label="t('terminalOps.upgrade.task')" min-width="160" show-overflow-tooltip>
          <template #default="{ row }">{{ row.taskName }}</template>
        </el-table-column>
        <el-table-column :label="t('terminalOps.upgrade.version')" width="110">
          <template #default="{ row }">{{ row.version ?? '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.status')" width="120">
          <template #default="{ row }">
            <el-tag :type="STATUS_TAG[row.status as OtaItemStatus]" size="small">
              {{ statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('terminalOps.upgrade.attempts')" width="70" prop="attempts" />
        <el-table-column
          :label="t('terminalOps.upgrade.reason')"
          min-width="140"
          show-overflow-tooltip
          prop="error"
        />
        <el-table-column :label="t('terminalOps.upgrade.sentAt')" width="150">
          <template #default="{ row }">{{ formatTime(row.sentAt, 'MM-DD HH:mm:ss') }}</template>
        </el-table-column>
        <el-table-column :label="t('terminalOps.upgrade.finishedAt')" width="150">
          <template #default="{ row }">{{ formatTime(row.finishedAt, 'MM-DD HH:mm:ss') }}</template>
        </el-table-column>
      </el-table>
    </section>
  </div>
</template>

<style scoped lang="scss">
.ops-upgrade {
  display: flex;
  flex-direction: column;
  gap: 18px;

  &__start {
    padding: 14px 16px;
    border: 1px solid var(--vh-border);
    border-radius: 6px;
  }

  &__pick {
    display: flex;
    gap: 10px;
    align-items: center;
  }

  &__select {
    width: 360px;
  }

  &__opt {
    float: right;
    margin-left: 16px;
    font-size: 12px;
  }

  &__link {
    margin-left: auto;
    color: var(--el-color-primary);
    font-size: 13px;
    text-decoration: none;
  }

  &__pkg {
    margin-top: 12px;
  }

  &__empty {
    margin: 10px 0 0;
    font-size: 13px;
  }

  &__latest {
    margin-bottom: 12px;
    padding: 12px 14px;
    background: var(--el-fill-color-lighter);
    border-radius: 6px;
  }

  &__latest-head {
    display: flex;
    gap: 8px;
    align-items: center;
    margin-bottom: 10px;
  }

  &__note {
    margin: 8px 0 0;
    font-size: 12.5px;
  }
}
</style>
