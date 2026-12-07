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

/** 国标 SIP 报文是文本，按 UTF-8 还原显示（截断的末尾带 ...） */
const isSip = (row: RawMessage) => row.protocol === 'GB28181'
const decoder = new TextDecoder('utf-8')
function sipText(hex: string): string {
  const truncated = hex.endsWith('...')
  const clean = (truncated ? hex.slice(0, -3) : hex).replace(/\s+/g, '')
  const bytes = new Uint8Array(clean.length / 2)
  for (let i = 0; i < bytes.length; i++) bytes[i] = parseInt(clean.substring(i * 2, i * 2 + 2), 16)
  return decoder.decode(bytes) + (truncated ? '\n...' : '')
}
const startLine = (hex: string) => sipText(hex.slice(0, 400)).split(/\r?\n/)[0]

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
          <span v-if="isSip(row as RawMessage)" class="mono">
            {{ row.messageId > 0 ? row.messageId : 'SIP' }}
          </span>
          <span v-else class="mono">{{ hex4(row.messageId) }}</span>
        </template>
      </el-table-column>
      <el-table-column :label="t('monitor.raw.hex')">
        <template #default="{ row }">
          <div v-if="isSip(row as RawMessage)" class="raw">
            <details class="raw__sip">
              <summary class="mono">{{ startLine(row.hex) }}</summary>
              <pre class="mono">{{ sipText(row.hex) }}</pre>
            </details>
            <el-button text size="small" @click="copy(sipText(row.hex))">
              <el-icon><CopyDocument /></el-icon>
            </el-button>
          </div>
          <div v-else class="raw">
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

.raw__sip {
  flex: 1;
  min-width: 0;

  summary {
    cursor: pointer;
  }

  pre {
    max-height: 320px;
    margin: 4px 0 0;
    overflow: auto;
    font-size: 12px;
    white-space: pre-wrap;
    word-break: break-all;
  }
}

.raw__problem {
  font-size: 12px;
  color: var(--el-color-danger);
}
</style>
