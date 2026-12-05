<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElNotification } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { jt809Api } from '@/api/integration'
import { aiApi } from '@/api/ai'
import { useTable } from '@/composables/useTable'
import { usePermission } from '@/composables/usePermission'
import { useInterval } from '@/composables/useInterval'
import type { Jt809Event, Jt809EventKind, Jt809EventRole, Jt809EventStatus } from '@/types/integration'
import { JT809_KINDS, JT809_STATUS } from '@/utils/integration'
import { formatTime } from '@/utils/format'
import CountdownTag from '@/components/common/CountdownTag.vue'
import JsonBlock from '@/components/common/JsonBlock.vue'
import TablePager from '@/components/common/TablePager.vue'

/**
 * 809 往来事件：查岗、督办、拍照、监听……
 * 查岗必须由值班人员回答（超时会被扣分），待处理的带倒计时，每 10 秒刷新；新查岗弹通知。
 */
const { t } = useI18n()
const { can } = usePermission()
const table = useTable(
  (q) => jt809Api.events(q),
  {
    role: undefined as Jt809EventRole | undefined,
    kind: undefined as Jt809EventKind | undefined,
    status: undefined as Jt809EventStatus | undefined,
  },
  { refreshOnActivated: true },
)
const answer = reactive({
  visible: false,
  event: null as Jt809Event | null,
  text: '',
  saving: false,
  drafting: false,
})
const supervision = reactive({
  visible: false,
  event: null as Jt809Event | null,
  result: 1,
  remark: '',
  saving: false,
})
const detail = ref<Jt809Event>()
const knownPending = new Set<string>()

/** 后台刷新：发现新的待处理查岗 / 督办就提醒 */
async function poll() {
  const page = await jt809Api.events({ status: 'PENDING', page: 1, size: 50 }).catch(() => null)
  if (!page) return
  for (const e of page.items) {
    if (!knownPending.has(e.id) && knownPending.size) {
      ElNotification({
        title: t('integration.event.received', { kind: JT809_KINDS[e.kind] }),
        message: e.content ?? '',
        type: 'warning',
        duration: 0,
      })
    }
  }
  page.items.forEach((e) => knownPending.add(e.id))
  if (knownPending.size === 0) knownPending.add('__init__')
  void table.load()
}
useInterval(() => void poll(), 10_000)

function openAnswer(e: Jt809Event) {
  Object.assign(answer, { visible: true, event: e, text: '', saving: false })
}

/** 让 AI 起草回答：生成待确认动作，把草稿填进输入框，值班员改好再提交 */
async function draft() {
  if (!answer.event) return
  answer.drafting = true
  try {
    const action = await aiApi.draftPostQueryAnswer(answer.event.id)
    const text = (action.payload as { answer?: string } | null)?.answer
    if (text) answer.text = text
    else ElMessage.info(t('integration.event.noDraft'))
  } finally {
    answer.drafting = false
  }
}

async function submitAnswer() {
  if (!answer.event || !answer.text.trim()) {
    ElMessage.warning(t('integration.event.fillAnswer'))
    return
  }
  answer.saving = true
  try {
    await jt809Api.answer(answer.event.id, answer.text.trim())
    ElMessage.success(t('integration.event.answered'))
    answer.visible = false
    void table.load()
  } finally {
    answer.saving = false
  }
}

async function submitSupervision() {
  if (!supervision.event) return
  supervision.saving = true
  try {
    await jt809Api.supervision(supervision.event.id, supervision.result, supervision.remark)
    ElMessage.success(t('integration.event.responded'))
    supervision.visible = false
    void table.load()
  } finally {
    supervision.saving = false
  }
}

onMounted(() => void poll())
onBeforeUnmount(() => knownPending.clear())
</script>

<template>
  <div class="vh-page">
    <div class="vh-card">
      <el-form class="vh-query" @submit.prevent="table.search()">
        <el-form-item>
          <el-select v-model="table.query.role" :placeholder="t('integration.event.roleLabel')" clearable>
            <el-option :label="t('integration.event.roleLower')" value="LOWER" />
            <el-option :label="t('integration.event.roleUpper')" value="UPPER" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select
            v-model="table.query.kind"
            :placeholder="t('integration.event.kind')"
            clearable
            filterable
          >
            <el-option v-for="(n, k) in JT809_KINDS" :key="k" :label="n" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select v-model="table.query.status" :placeholder="t('common.label.status')" clearable>
            <el-option v-for="(s, k) in JT809_STATUS" :key="k" :label="s.label" :value="k" />
          </el-select>
        </el-form-item>
        <el-button type="primary" native-type="submit">
          <el-icon><Search /></el-icon>
          {{ t('common.action.search') }}
        </el-button>
      </el-form>
    </div>
    <div class="vh-card vh-table-card">
      <el-table v-loading="table.loading && !table.rows.length" :data="table.rows" row-key="id">
        <el-table-column :label="t('common.label.time')" width="165">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('integration.event.role')" width="70">
          <template #default="{ row }">
            {{
              row.role === 'LOWER'
                ? t('integration.event.roleLowerShort')
                : t('integration.event.roleUpperShort')
            }}
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.event.kind')" width="120">
          <template #default="{ row }">{{ JT809_KINDS[row.kind as Jt809EventKind] }}</template>
        </el-table-column>
        <el-table-column prop="msgType" :label="t('integration.event.message')" width="90" />
        <el-table-column prop="plateNo" :label="t('integration.event.plateNo')" width="100" />
        <el-table-column
          prop="content"
          :label="t('integration.event.content')"
          min-width="220"
          show-overflow-tooltip
        />
        <el-table-column :label="t('common.label.status')" width="90">
          <template #default="{ row }">
            <el-tag :type="JT809_STATUS[row.status as Jt809EventStatus].type" size="small">
              {{ JT809_STATUS[row.status as Jt809EventStatus].label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.event.remaining')" width="100">
          <template #default="{ row }">
            <CountdownTag v-if="row.status === 'PENDING'" :deadline="row.deadlineAt" />
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.event.answer')" min-width="150">
          <template #default="{ row }">
            <span v-if="row.answer">
              {{ row.answer }}
              <span class="muted">({{ row.handledBy }})</span>
            </span>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="130" fixed="right">
          <template #default="{ row }">
            <template v-if="row.status === 'PENDING' && row.role === 'LOWER' && can('jt809:manage')">
              <el-button
                v-if="row.kind === 'POST_QUERY'"
                link
                type="danger"
                @click="openAnswer(row as Jt809Event)"
              >
                {{ t('integration.event.answerPost') }}
              </el-button>
              <el-button
                v-else-if="row.kind === 'URGE_TODO'"
                link
                type="danger"
                @click="Object.assign(supervision, { visible: true, event: row, result: 1, remark: '' })"
              >
                {{ t('integration.event.respondUrge') }}
              </el-button>
            </template>
            <el-button link type="primary" @click="detail = row as Jt809Event">
              {{ t('common.action.detail') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <TablePager :table="table" />
    </div>

    <el-dialog v-model="answer.visible" :title="t('integration.event.answerPost')" width="560px">
      <el-alert :title="answer.event?.content ?? ''" type="warning" :closable="false" show-icon>
        <template #default>
          {{ t('integration.event.remainingInline') }}
          <CountdownTag :deadline="answer.event?.deadlineAt" />
        </template>
      </el-alert>
      <el-input
        v-model="answer.text"
        type="textarea"
        :rows="4"
        maxlength="500"
        show-word-limit
        class="answer"
        :placeholder="t('integration.event.answerPlaceholder')"
      />
      <template #footer>
        <el-button v-if="can('ai:use')" :loading="answer.drafting" @click="draft">
          <el-icon><MagicStick /></el-icon>
          {{ t('integration.event.aiDraft') }}
        </el-button>
        <el-button @click="answer.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="answer.saving" @click="submitAnswer">
          {{ t('integration.event.submitAnswer') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="supervision.visible" :title="t('integration.event.supTitle')" width="520px">
      <el-descriptions :column="1" border size="small">
        <el-descriptions-item :label="t('integration.event.vehicle')">
          {{ supervision.event?.plateNo }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('integration.event.content')">
          {{ supervision.event?.content }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('integration.event.deadline')">
          <CountdownTag :deadline="supervision.event?.deadlineAt" />
        </el-descriptions-item>
      </el-descriptions>
      <el-form label-width="90px" class="answer">
        <el-form-item :label="t('integration.event.result')">
          <el-radio-group v-model="supervision.result">
            <el-radio :value="0">{{ t('integration.event.resultProcessing') }}</el-radio>
            <el-radio :value="1">{{ t('integration.event.resultDone') }}</el-radio>
            <el-radio :value="2">{{ t('integration.event.resultIgnore') }}</el-radio>
            <el-radio :value="3">{{ t('integration.event.resultLater') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('integration.event.explain')">
          <el-input v-model="supervision.remark" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="supervision.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="supervision.saving" @click="submitSupervision">
          {{ t('common.action.confirm') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      :model-value="!!detail"
      :title="t('integration.event.detailTitle')"
      width="620px"
      @close="detail = undefined"
    >
      <template v-if="detail">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item :label="t('integration.event.kind')">
            {{ JT809_KINDS[detail.kind] }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('integration.event.message')">
            {{ detail.msgType }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('integration.event.content')" :span="2">
            {{ detail.content }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('integration.event.handledBy')">
            {{ detail.handledBy ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('integration.event.handledAt')">
            {{ formatTime(detail.handledAt) }}
          </el-descriptions-item>
        </el-descriptions>
        <JsonBlock :value="detail.detail" class="answer" />
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.answer {
  margin-top: 12px;
}
</style>
