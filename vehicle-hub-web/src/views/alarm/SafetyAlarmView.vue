<script setup lang="ts">
import { reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { archiveApi } from '@/api/archive'
import { aiApi } from '@/api/ai'
import { useTable } from '@/composables/useTable'
import { usePermission } from '@/composables/usePermission'
import type { Id } from '@/types/common'
import type { AttachmentView, SafetyAlarmRecord } from '@/types/archive'
import type { AlarmReview } from '@/types/ai'
import type { SafetyCategory } from '@/types/monitor'
import { rangeParams, rangeShortcuts } from '@/utils/dates'
import { formatBytes, formatTime, prettyJson } from '@/utils/format'
import { SAFETY_CATEGORIES } from '@/utils/jt808'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import AuthImage from '@/components/common/AuthImage.vue'
import AuthVideo from '@/components/common/AuthVideo.vue'
import TablePager from '@/components/common/TablePager.vue'

/** 主动安全原始记录（终端上报的 ADAS / DSM / TPMS / BSD 报警）和附件；平台报警与处置在「报警列表」 */
const { t } = useI18n()
const { can } = usePermission()
const range = ref<[Date, Date] | null>(null)
const table = useTable((q) => archiveApi.safetyAlarms({ ...q, ...rangeParams(range.value) }), {
  vehicleId: undefined as Id | undefined,
  terminalId: '',
  category: undefined as SafetyCategory | undefined,
})
const drawer = reactive({ visible: false, row: null as SafetyAlarmRecord | null })
const attachments = shallowRef<AttachmentView[]>([])
const review = shallowRef<AlarmReview | null>(null)
const reviewing = ref(false)

const isImage = (a: AttachmentView) => /\.(jpe?g|png|bmp)$/i.test(a.fileName)
const isVideo = (a: AttachmentView) => /\.(mp4|h264|264|avi)$/i.test(a.fileName)

async function open(row: SafetyAlarmRecord) {
  Object.assign(drawer, { visible: true, row })
  attachments.value = []
  review.value = null
  attachments.value = await archiveApi.safetyAlarmAttachments(row.id).catch(() => [])
  if (row.alarmKey && can('ai:use')) review.value = await aiApi.review(row.alarmKey).catch(() => null)
}

async function rerun() {
  if (!drawer.row?.alarmKey) return
  reviewing.value = true
  try {
    review.value = await aiApi.rerunReview(drawer.row.alarmKey)
  } finally {
    reviewing.value = false
  }
}

function reset() {
  range.value = null
  void table.reset()
}
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item><VehicleSelect v-model="table.query.vehicleId" /></el-form-item>
        <el-form-item>
          <el-input v-model="table.query.terminalId" :placeholder="t('alarm.safety.terminalPh')" clearable />
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.category" :placeholder="t('alarm.safety.categoryPh')" clearable>
            <el-option v-for="(label, k) in SAFETY_CATEGORIES" :key="k" :label="`${k} ${label}`" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-date-picker
            v-model="range"
            type="datetimerange"
            :shortcuts="rangeShortcuts"
            :start-placeholder="t('alarm.list.rangeStart')"
            :end-placeholder="t('alarm.list.rangeEnd')"
            style="width: 340px"
          />
        </el-form-item>
        <el-button type="primary" native-type="submit">
          <el-icon><Search /></el-icon>
          {{ t('common.action.search') }}
        </el-button>
        <el-button @click="reset">{{ t('common.action.reset') }}</el-button>
      </el-form>
    </div>
    <div class="vh-card vh-table-card">
      <el-table v-loading="table.loading" :data="table.rows" row-key="id" @row-click="open">
        <el-table-column :label="t('alarm.safety.colCategory')" width="80">
          <template #default="{ row }">
            <el-tag size="small">{{ row.category }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="typeName" :label="t('alarm.col.type')" min-width="140" />
        <el-table-column :label="t('alarm.col.level')" width="70">
          <template #default="{ row }">
            {{ row.level ? t('alarm.safety.levelN', { n: row.level }) : '—' }}
          </template>
        </el-table-column>
        <el-table-column :label="t('alarm.safety.colTerminal')" min-width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.terminalId }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('alarm.col.speed')" width="80">
          <template #default="{ row }">{{ row.speed ?? '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('alarm.safety.colAttachments')" width="70">
          <template #default="{ row }">{{ row.attachmentCount }}</template>
        </el-table-column>
        <el-table-column prop="dialect" :label="t('alarm.safety.colDialect')" width="70" />
        <el-table-column :label="t('common.label.time')" width="170">
          <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="80" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="open(row as SafetyAlarmRecord)">
              {{ t('common.action.detail') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>

    <el-drawer
      v-model="drawer.visible"
      :title="drawer.row ? `${drawer.row.typeName} · ${drawer.row.terminalId}` : ''"
      size="640px"
    >
      <template v-if="drawer.row">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item :label="t('alarm.safety.colCategory')">
            {{ SAFETY_CATEGORIES[drawer.row.category] }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.safety.level')">
            {{ drawer.row.level || '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.safety.alarmKey')" :span="2">
            <span class="mono">{{ drawer.row.alarmKey ?? '—' }}</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('alarm.safety.position')" :span="2">
            <span class="mono">{{ drawer.row.lng }}, {{ drawer.row.lat }}</span>
          </el-descriptions-item>
        </el-descriptions>
        <pre v-if="drawer.row.details" class="code-block section">{{ prettyJson(drawer.row.details) }}</pre>
        <h4>{{ t('alarm.drawer.attachments', { n: attachments.length }) }}</h4>
        <div class="attachments">
          <template v-for="a in attachments" :key="a.id">
            <AuthImage
              v-if="isImage(a)"
              :src="archiveApi.attachmentContentUrl(a.id)"
              class="attachments__img"
            />
          </template>
        </div>
        <div v-for="a in attachments.filter(isVideo)" :key="a.id" class="section">
          <AuthVideo :src="archiveApi.attachmentContentUrl(a.id)" :name="a.fileName" />
        </div>
        <div v-for="a in attachments.filter((x) => !isImage(x) && !isVideo(x))" :key="a.id" class="muted">
          {{ a.fileName }} · {{ formatBytes(a.size) }}
        </div>
        <template v-if="drawer.row.alarmKey && can('ai:use')">
          <h4>
            {{ t('alarm.review.title') }}
            <el-button size="small" :loading="reviewing" @click="rerun">
              {{ review ? t('alarm.review.rerun') : t('alarm.review.run') }}
            </el-button>
          </h4>
          <el-alert
            v-if="review?.status === 'DONE'"
            :type="
              review.verdict === 'REAL' ? 'error' : review.verdict === 'FALSE_ALARM' ? 'success' : 'info'
            "
            :closable="false"
          >
            <template #title>
              {{
                review.verdict === 'REAL'
                  ? t('alarm.review.realShort')
                  : review.verdict === 'FALSE_ALARM'
                    ? t('alarm.result.FALSE_ALARM')
                    : t('alarm.review.unknown')
              }}
              <span v-if="review.confidence != null">
                {{ t('alarm.review.confShort', { n: Math.round(review.confidence * 100) }) }}
              </span>
            </template>
            {{ review.reason }}
          </el-alert>
          <el-alert
            v-else-if="review"
            type="warning"
            :closable="false"
            :title="review.error || t('alarm.review.skipped')"
          />
        </template>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped lang="scss">
h4 {
  display: flex;
  gap: 10px;
  align-items: center;
  margin: 16px 0 8px;
}

.section {
  margin-top: 10px;
}

.attachments {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;

  &__img {
    height: 120px;
    border-radius: 4px;
  }
}
</style>
