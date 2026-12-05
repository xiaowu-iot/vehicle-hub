<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { monitorApi } from '@/api/monitor'
import type { RawMessage } from '@/types/monitor'
import { formatTime, hex4, spacedHex } from '@/utils/format'

/** 报文监视：终端最近的上下行原始报文，开着时每 3 秒刷新 */
const { t } = useI18n()
const props = defineProps<{ terminalId: string | null | undefined }>()
const visible = defineModel<boolean>({ default: false })
const rows = ref<RawMessage[]>([])
const loading = ref(false)
const auto = ref(true)
let timer: ReturnType<typeof setInterval> | undefined

async function load() {
  if (!props.terminalId) return
  loading.value = true
  try {
    rows.value = await monitorApi.raw(props.terminalId, 200)
  } finally {
    loading.value = false
  }
}

function copy(hex: string) {
  void navigator.clipboard?.writeText(hex)
}

watch([visible, auto], ([v, a]) => {
  clearInterval(timer)
  if (v) {
    void load()
    if (a) timer = setInterval(() => void load(), 3000)
  }
})
onBeforeUnmount(() => clearInterval(timer))
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="t('monitor.raw.title', { terminal: terminalId ?? '' })"
    width="960px"
    append-to-body
    @closed="rows = []"
  >
    <div class="vh-toolbar">
      <div class="vh-toolbar__left">
        <el-switch v-model="auto" :active-text="t('monitor.raw.autoRefresh')" />
        <el-button :loading="loading" @click="load">
          <el-icon><Refresh /></el-icon>
          {{ t('common.action.refresh') }}
        </el-button>
      </div>
      <span class="muted">{{ t('monitor.raw.recent', { n: rows.length }) }}</span>
    </div>
    <el-table :data="rows" height="520" size="small" row-key="time">
      <el-table-column :label="t('common.label.time')" width="170">
        <template #default="{ row }">{{ formatTime(row.time, 'MM-DD HH:mm:ss.SSS') }}</template>
      </el-table-column>
      <el-table-column :label="t('monitor.raw.direction')" width="70">
        <template #default="{ row }">
          <el-tag :type="row.direction === 'UP' ? 'success' : 'primary'" size="small">
            {{ row.direction === 'UP' ? t('monitor.raw.up') : t('monitor.raw.down') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="t('monitor.raw.message')" width="90">
        <template #default="{ row }">
          <span class="mono">{{ hex4(row.messageId) }}</span>
        </template>
      </el-table-column>
      <el-table-column :label="t('monitor.raw.hex')">
        <template #default="{ row }">
          <div class="raw">
            <span class="mono raw__hex">{{ spacedHex(row.hex) }}</span>
            <el-button text size="small" @click="copy(row.hex)">
              <el-icon><CopyDocument /></el-icon>
            </el-button>
          </div>
          <div v-if="row.problem" class="raw__problem">{{ row.problem }}</div>
        </template>
      </el-table-column>
    </el-table>
  </el-dialog>
</template>

<style scoped>
.raw {
  display: flex;
  gap: 4px;
  align-items: flex-start;
}

.raw__hex {
  flex: 1;
  word-break: break-all;
}

.raw__problem {
  font-size: 12px;
  color: var(--el-color-danger);
}
</style>
