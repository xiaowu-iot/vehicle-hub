<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { ref } from 'vue'
import { archiveApi } from '@/api/archive'
import { downloadFile } from '@/api/http'
import { useTable } from '@/composables/useTable'
import type { Id } from '@/types/common'
import type { MediaFileView } from '@/types/archive'
import { rangeParams } from '@/utils/dates'
import { formatTime } from '@/utils/format'
import { MEDIA_EVENTS, MEDIA_FORMATS, MEDIA_TYPES } from '@/utils/jt808'
import AuthImage from '@/components/common/AuthImage.vue'
import TablePager from '@/components/common/TablePager.vue'
import RecordFilter from './RecordFilter.vue'

const { t } = useI18n()

const range = ref<[Date, Date] | null>(null)
const mode = ref<'grid' | 'table'>('grid')
const table = useTable(
  (q) => archiveApi.mediaFiles({ ...q, ...rangeParams(range.value) }),
  { vehicleId: undefined as Id | undefined, terminalId: '' },
  { pageSize: 24 },
)

function download(row: MediaFileView) {
  void downloadFile(archiveApi.mediaContentUrl(row.id), undefined, `media-${row.mediaId}`)
}

function reset() {
  range.value = null
  void table.reset()
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <RecordFilter
        v-model:vehicle-id="table.query.vehicleId"
        v-model:terminal-id="table.query.terminalId"
        v-model:range="range"
        @search="table.search()"
        @reset="reset"
      />
    </div>
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <span class="muted">{{ t('device.media.hint') }}</span>
        <el-radio-group v-model="mode" size="small">
          <el-radio-button value="grid">{{ t('device.media.thumbnails') }}</el-radio-button>
          <el-radio-button value="table">{{ t('device.media.list') }}</el-radio-button>
        </el-radio-group>
      </div>
      <div v-if="mode === 'grid'" v-loading="table.loading" class="media-grid">
        <div v-for="m in table.rows" :key="m.id" class="media-grid__item">
          <AuthImage
            v-if="m.mediaType === 0"
            :src="archiveApi.mediaContentUrl(m.id)"
            class="media-grid__thumb"
          />
          <div v-else class="media-grid__thumb media-grid__other" @click="download(m)">
            <el-icon :size="28">
              <Headset v-if="m.mediaType === 1" />
              <VideoCamera v-else />
            </el-icon>
            <span>{{ t('device.media.clickDownload', { type: MEDIA_TYPES[m.mediaType] }) }}</span>
          </div>
          <div class="media-grid__meta">
            <span class="mono">{{ m.terminalId }}</span>
            <span>
              {{
                t('device.media.channelEvent', {
                  channel: m.channel,
                  event: MEDIA_EVENTS[m.eventCode] ?? t('device.media.eventCode', { code: m.eventCode }),
                })
              }}
            </span>
            <span class="muted">{{ formatTime(m.occurredAt) }}</span>
          </div>
        </div>
        <el-empty v-if="!table.rows.length && !table.loading" :description="t('device.media.empty')" />
      </div>
      <el-table v-else v-loading="table.loading" :data="table.rows" row-key="id">
        <el-table-column :label="t('ledger.field.terminalNo')" min-width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="mediaId" :label="t('device.media.mediaId')" width="100" />
        <el-table-column :label="t('common.label.type')" width="80">
          <template #default="{ row }">{{ MEDIA_TYPES[row.mediaType] }}</template>
        </el-table-column>
        <el-table-column :label="t('device.media.format')" width="80">
          <template #default="{ row }">{{ MEDIA_FORMATS[row.format] ?? row.format }}</template>
        </el-table-column>
        <el-table-column :label="t('device.media.event')" width="120">
          <template #default="{ row }">{{ MEDIA_EVENTS[row.eventCode] ?? row.eventCode }}</template>
        </el-table-column>
        <el-table-column prop="channel" :label="t('device.media.channel')" width="70" />
        <el-table-column :label="t('device.media.location')" min-width="160">
          <template #default="{ row }">
            <span class="mono">{{ row.lng?.toFixed(5) ?? '—' }}, {{ row.lat?.toFixed(5) ?? '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.time')" width="170">
          <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="80" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="download(row as MediaFileView)">
              {{ t('common.action.download') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" :sizes="[24, 48, 96]" />
    </div>
  </div>
</template>

<style scoped lang="scss">
.media-grid {
  display: grid;
  flex: 1;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 12px;
  align-content: start;
  min-height: 200px;

  &__item {
    overflow: hidden;
    border: 1px solid var(--vh-border);
    border-radius: 6px;
  }

  &__thumb {
    width: 100%;
    height: 140px;
  }

  &__other {
    display: flex;
    flex-direction: column;
    gap: 6px;
    align-items: center;
    justify-content: center;
    font-size: 12px;
    color: var(--el-text-color-secondary);
    cursor: pointer;
    background: var(--el-fill-color-light);
  }

  &__meta {
    display: flex;
    flex-direction: column;
    gap: 2px;
    padding: 6px 8px;
    font-size: 12px;
  }
}
</style>
