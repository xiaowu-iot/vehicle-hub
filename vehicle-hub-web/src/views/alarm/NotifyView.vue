<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { alarmApi, notifyApi } from '@/api/alarm'
import { useList, useTable } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { useOrgStore } from '@/stores/org'
import type { Id } from '@/types/common'
import type {
  AlarmTypeInfo,
  ChannelConfig,
  NotifyChannelForm,
  NotifyChannelType,
  NotifyChannelView,
  NotifyPolicyForm,
  NotifyPolicyView,
} from '@/types/alarm'
import { ALARM_LEVELS } from '@/utils/alarm'
import { deepClone } from '@/utils/clone'
import { formatTime } from '@/utils/format'
import TablePager from '@/components/common/TablePager.vue'

/** 通知是发给人看的（钉钉、企业微信、飞书、邮件、Webhook），和发给系统用的「数据推送」分开 */
const CHANNEL_TYPE_KEYS: NotifyChannelType[] = ['DINGTALK', 'WECOM', 'FEISHU', 'EMAIL', 'WEBHOOK']
const EMPTY_CONFIG: { [K in NotifyChannelType]: Extract<ChannelConfig, { type: K }> } = {
  DINGTALK: { type: 'DINGTALK', webhook: '', secret: '', atMobiles: [], atAll: false },
  WECOM: { type: 'WECOM', webhook: '', mentionedMobiles: [] },
  FEISHU: { type: 'FEISHU', webhook: '', secret: '' },
  EMAIL: { type: 'EMAIL', recipients: [] },
  WEBHOOK: { type: 'WEBHOOK', url: '', secret: '', headers: {} },
}
const PLACEHOLDERS =
  '{plateNo} {terminalId} {typeName} {levelName} {source} {time} {endTime} {detail} {lng} {lat} {speed} {event} {status}'

const { t } = useI18n()
const CHANNEL_TYPES = computed(
  () =>
    Object.fromEntries(CHANNEL_TYPE_KEYS.map((k) => [k, t(`alarm.notify.channelType.${k}`)])) as Record<
      NotifyChannelType,
      string
    >,
)
const org = useOrgStore()
const tab = ref('channels')
const alarmTypes = shallowRef<AlarmTypeInfo[]>([])
const channels = useList(() => notifyApi.channels())
const policies = useList(() => notifyApi.policies())
const records = useTable(
  (q) => notifyApi.records(q),
  { status: undefined as string | undefined },
  { immediate: false },
)

// ---------------- 渠道 ----------------
const channelDialog = useFormDialog<NotifyChannelForm>({
  name: '',
  config: { ...EMPTY_CONFIG.DINGTALK },
  enabled: true,
  remark: '',
})
const channelRules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('alarm.notify.nameRequired') }],
}))
/** 手机号、收件人在表单里用逗号分隔的文本编辑 */
const listText = (list: string[] | undefined) => (list ?? []).join(',')
const parseList = (text: string) => text.split(/[,，\s]+/).filter(Boolean) // i18n-ignore
const headersText = ref('')

function changeChannelType(type: NotifyChannelType) {
  channelDialog.form.config = deepClone(EMPTY_CONFIG[type])
}

function editChannel(row: NotifyChannelView) {
  channelDialog.open(row.id, {
    name: row.name,
    config: row.config,
    enabled: row.enabled,
    remark: row.remark ?? '',
  })
  headersText.value =
    row.config.type === 'WEBHOOK'
      ? Object.entries(row.config.headers ?? {})
          .map(([k, v]) => `${k}: ${v}`)
          .join('\n')
      : ''
}

function createChannel() {
  channelDialog.open()
  headersText.value = ''
}

async function saveChannel() {
  const c = channelDialog.form.config
  if (c.type === 'WEBHOOK') {
    c.headers = Object.fromEntries(
      headersText.value
        .split('\n')
        .map((l) => l.split(':'))
        .filter((p) => p.length >= 2 && p[0]!.trim())
        .map(([k, ...v]) => [k!.trim(), v.join(':').trim()]),
    )
  }
  if (
    await channelDialog.submit((f, id) => (id ? notifyApi.updateChannel(id, f) : notifyApi.createChannel(f)))
  )
    void channels.load()
}

async function testChannel(row: NotifyChannelView) {
  const r = await notifyApi.testChannel(row.id)
  if (r.success) ElMessage.success(t('alarm.notify.sendOk', { n: r.attempts }))
  else ElMessage.error(t('alarm.notify.sendFail', { error: r.error ?? '' }))
}

async function removeChannel(row: NotifyChannelView) {
  if (
    await confirmAction(
      t('alarm.notify.confirmDeleteChannel', { name: row.name }),
      () => notifyApi.removeChannel(row.id),
      { danger: true },
    )
  )
    void channels.load()
}

// ---------------- 策略 ----------------
const policyDialog = useFormDialog<NotifyPolicyForm>({
  name: '',
  alarmTypes: [],
  minLevel: 2,
  orgIds: [],
  channelIds: [],
  quietStart: null,
  quietEnd: null,
  quietBypassLevel: 4,
  throttleMinutes: 10,
  titleTemplate: '',
  contentTemplate: '',
  notifyClosed: false,
  enabled: true,
  remark: '',
})
const policyRules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('alarm.notify.nameRequired') }],
  channelIds: [{ type: 'array', required: true, min: 1, message: t('alarm.notify.channelMin') }],
}))
const channelName = (id: Id) => channels.rows.find((c) => c.id === id)?.name ?? id
const typeName = (code: string) => alarmTypes.value.find((a) => a.code === code)?.name ?? code
const quiet = computed({
  get: () =>
    policyDialog.form.quietStart && policyDialog.form.quietEnd
      ? [policyDialog.form.quietStart, policyDialog.form.quietEnd]
      : null,
  set: (v: string[] | null) => {
    policyDialog.form.quietStart = v?.[0] ?? null
    policyDialog.form.quietEnd = v?.[1] ?? null
  },
})

function editPolicy(row: NotifyPolicyView) {
  policyDialog.open(row.id, {
    ...row,
    titleTemplate: row.titleTemplate ?? '',
    contentTemplate: row.contentTemplate ?? '',
    remark: row.remark ?? '',
  })
}

async function savePolicy() {
  if (await policyDialog.submit((f, id) => (id ? notifyApi.updatePolicy(id, f) : notifyApi.createPolicy(f))))
    void policies.load()
}

async function removePolicy(row: NotifyPolicyView) {
  if (
    await confirmAction(
      t('alarm.notify.confirmDeletePolicy', { name: row.name }),
      () => notifyApi.removePolicy(row.id),
      {
        danger: true,
      },
    )
  )
    void policies.load()
}

onMounted(async () => {
  void org.load()
  alarmTypes.value = await alarmApi.types().catch(() => [])
})
</script>

<template>
  <div class="vh-page">
    <el-tabs
      v-model="tab"
      class="vh-card"
      @tab-change="(name: string | number) => name === 'records' && records.load()"
    >
      <el-tab-pane :label="t('alarm.notify.tabChannels')" name="channels">
        <div class="vh-toolbar">
          <el-button type="primary" @click="createChannel">
            <el-icon><Plus /></el-icon>
            {{ t('alarm.notify.addChannel') }}
          </el-button>
        </div>
        <el-table v-loading="channels.loading" :data="channels.rows" row-key="id">
          <el-table-column prop="name" :label="t('common.label.name')" min-width="140" />
          <el-table-column :label="t('common.label.type')" width="140">
            <template #default="{ row }">{{ CHANNEL_TYPES[row.channelType as NotifyChannelType] }}</template>
          </el-table-column>
          <el-table-column :label="t('alarm.notify.colTarget')" min-width="260">
            <template #default="{ row }">
              <span class="mono ellipsis">
                {{ row.config.webhook ?? row.config.url ?? listText(row.config.recipients) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column :label="t('common.label.enabled')" width="70">
            <template #default="{ row }">
              <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
                {{ row.enabled ? t('common.state.yes') : t('common.state.no') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('common.label.actions')" width="170" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="testChannel(row as NotifyChannelView)">
                {{ t('common.action.test') }}
              </el-button>
              <el-button link type="primary" @click="editChannel(row as NotifyChannelView)">
                {{ t('common.action.edit') }}
              </el-button>
              <el-button link type="danger" @click="removeChannel(row as NotifyChannelView)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane :label="t('alarm.notify.tabPolicies')" name="policies">
        <div class="vh-toolbar">
          <el-button type="primary" :disabled="!channels.rows.length" @click="policyDialog.open()">
            <el-icon><Plus /></el-icon>
            {{ t('alarm.notify.addPolicy') }}
          </el-button>
          <span v-if="!channels.rows.length" class="muted">{{ t('alarm.notify.needChannel') }}</span>
        </div>
        <el-table v-loading="policies.loading" :data="policies.rows" row-key="id">
          <el-table-column prop="name" :label="t('common.label.name')" min-width="140" />
          <el-table-column :label="t('alarm.notify.colAlarmTypes')" min-width="200">
            <template #default="{ row }">
              {{
                row.alarmTypes.length
                  ? row.alarmTypes.map(typeName).join(t('alarm.notify.sep'))
                  : t('alarm.notify.all')
              }}
            </template>
          </el-table-column>
          <el-table-column :label="t('alarm.notify.colMinLevel')" width="90">
            <template #default="{ row }">
              {{ ALARM_LEVELS[row.minLevel as 1 | 2 | 3 | 4]?.label ?? row.minLevel }}
            </template>
          </el-table-column>
          <el-table-column :label="t('common.label.org')" min-width="120">
            <template #default="{ row }">
              {{
                row.orgIds.length
                  ? row.orgIds.map(org.nameOf).join(t('alarm.notify.sep'))
                  : t('alarm.notify.all')
              }}
            </template>
          </el-table-column>
          <el-table-column :label="t('alarm.notify.colChannels')" min-width="140">
            <template #default="{ row }">
              {{ row.channelIds.map(channelName).join(t('alarm.notify.sep')) }}
            </template>
          </el-table-column>
          <el-table-column :label="t('alarm.notify.colQuiet')" width="110">
            <template #default="{ row }">
              {{ row.quietStart ? `${row.quietStart}~${row.quietEnd}` : '—' }}
            </template>
          </el-table-column>
          <el-table-column :label="t('common.label.enabled')" width="70">
            <template #default="{ row }">
              <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
                {{ row.enabled ? t('common.state.yes') : t('common.state.no') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('common.label.actions')" width="120" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="editPolicy(row as NotifyPolicyView)">
                {{ t('common.action.edit') }}
              </el-button>
              <el-button link type="danger" @click="removePolicy(row as NotifyPolicyView)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane :label="t('alarm.notify.tabRecords')" name="records">
        <div class="vh-query">
          <el-select
            v-model="records.query.status"
            :placeholder="t('alarm.notify.resultPh')"
            clearable
            @change="records.search()"
          >
            <el-option :label="t('alarm.notify.success')" value="SUCCESS" />
            <el-option :label="t('alarm.notify.failed')" value="FAILED" />
          </el-select>
        </div>
        <el-table v-loading="records.loading" :data="records.rows" row-key="id" style="margin-top: 10px">
          <el-table-column :label="t('common.label.time')" width="170">
            <template #default="{ row }">{{ formatTime(row.sentAt) }}</template>
          </el-table-column>
          <el-table-column prop="channelName" :label="t('alarm.notify.colChannels')" width="140" />
          <el-table-column prop="plateNo" :label="t('alarm.col.vehicle')" width="110" />
          <el-table-column
            prop="title"
            :label="t('alarm.notify.colTitle')"
            min-width="180"
            show-overflow-tooltip
          />
          <el-table-column
            prop="content"
            :label="t('alarm.notify.colContent')"
            min-width="240"
            show-overflow-tooltip
          />
          <el-table-column :label="t('alarm.result.label')" width="80">
            <template #default="{ row }">
              <el-tag :type="row.status === 'SUCCESS' ? 'success' : 'danger'" size="small">
                {{ row.status === 'SUCCESS' ? t('alarm.notify.success') : t('alarm.notify.failed') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            prop="error"
            :label="t('alarm.notify.colReason')"
            min-width="150"
            show-overflow-tooltip
          />
        </el-table>
        <TablePager :table="records" />
      </el-tab-pane>
    </el-tabs>

    <el-dialog
      v-model="channelDialog.visible"
      :title="channelDialog.editing ? t('alarm.notify.editChannel') : t('alarm.notify.addChannel')"
      width="580px"
    >
      <el-form
        :ref="channelDialog.bindForm"
        :model="channelDialog.form"
        :rules="channelRules"
        label-width="100px"
      >
        <el-form-item :label="t('common.label.name')" prop="name">
          <el-input v-model="channelDialog.form.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('common.label.type')">
          <el-select
            :model-value="channelDialog.form.config.type"
            :disabled="channelDialog.editing"
            @change="changeChannelType"
          >
            <el-option v-for="(n, k) in CHANNEL_TYPES" :key="k" :label="n" :value="k" />
          </el-select>
        </el-form-item>
        <template v-if="channelDialog.form.config.type === 'DINGTALK'">
          <el-form-item label="Webhook">
            <el-input
              v-model="channelDialog.form.config.webhook"
              :placeholder="t('alarm.notify.webhookPh')"
            />
          </el-form-item>
          <el-form-item :label="t('alarm.notify.signSecret')">
            <el-input
              v-model="channelDialog.form.config.secret"
              :placeholder="t('alarm.notify.signSecretPh')"
            />
          </el-form-item>
          <el-form-item :label="t('alarm.notify.atMobiles')">
            <el-input
              :model-value="listText(channelDialog.form.config.atMobiles)"
              :placeholder="t('alarm.notify.commaPh')"
              @update:model-value="
                (v: string) =>
                  channelDialog.form.config.type === 'DINGTALK' &&
                  (channelDialog.form.config.atMobiles = parseList(v))
              "
            />
          </el-form-item>
          <el-form-item :label="t('alarm.notify.atAll')">
            <el-switch v-model="channelDialog.form.config.atAll" />
          </el-form-item>
        </template>
        <template v-else-if="channelDialog.form.config.type === 'WECOM'">
          <el-form-item label="Webhook">
            <el-input v-model="channelDialog.form.config.webhook" />
          </el-form-item>
          <el-form-item :label="t('alarm.notify.atMobiles')">
            <el-input
              :model-value="listText(channelDialog.form.config.mentionedMobiles)"
              :placeholder="t('alarm.notify.commaPh')"
              @update:model-value="
                (v: string) =>
                  channelDialog.form.config.type === 'WECOM' &&
                  (channelDialog.form.config.mentionedMobiles = parseList(v))
              "
            />
          </el-form-item>
        </template>
        <template v-else-if="channelDialog.form.config.type === 'FEISHU'">
          <el-form-item label="Webhook">
            <el-input v-model="channelDialog.form.config.webhook" />
          </el-form-item>
          <el-form-item :label="t('alarm.notify.signKey')">
            <el-input v-model="channelDialog.form.config.secret" />
          </el-form-item>
        </template>
        <template v-else-if="channelDialog.form.config.type === 'EMAIL'">
          <el-form-item :label="t('alarm.notify.recipients')">
            <el-input
              :model-value="listText(channelDialog.form.config.recipients)"
              type="textarea"
              :placeholder="t('alarm.notify.recipientsPh')"
              @update:model-value="
                (v: string) =>
                  channelDialog.form.config.type === 'EMAIL' &&
                  (channelDialog.form.config.recipients = parseList(v))
              "
            />
          </el-form-item>
        </template>
        <template v-else-if="channelDialog.form.config.type === 'WEBHOOK'">
          <el-form-item :label="t('alarm.notify.url')">
            <el-input v-model="channelDialog.form.config.url" />
          </el-form-item>
          <el-form-item :label="t('alarm.notify.signKey')">
            <el-input v-model="channelDialog.form.config.secret" />
          </el-form-item>
          <el-form-item :label="t('alarm.notify.headers')">
            <el-input
              v-model="headersText"
              type="textarea"
              :rows="3"
              :placeholder="t('alarm.notify.headersPh')"
            />
          </el-form-item>
        </template>
        <el-form-item :label="t('common.label.enabled')">
          <el-switch v-model="channelDialog.form.enabled" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="channelDialog.form.remark" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="channelDialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="channelDialog.saving" @click="saveChannel">
          {{ t('common.action.save') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="policyDialog.visible"
      :title="policyDialog.editing ? t('alarm.notify.editPolicy') : t('alarm.notify.addPolicy')"
      width="680px"
      top="6vh"
    >
      <el-form
        :ref="policyDialog.bindForm"
        :model="policyDialog.form"
        :rules="policyRules"
        label-width="110px"
      >
        <el-form-item :label="t('common.label.name')" prop="name">
          <el-input v-model="policyDialog.form.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('alarm.notify.colAlarmTypes')">
          <el-select
            v-model="policyDialog.form.alarmTypes"
            multiple
            filterable
            collapse-tags
            collapse-tags-tooltip
            :placeholder="t('alarm.notify.selectNonAll')"
            style="width: 100%"
          >
            <el-option v-for="a in alarmTypes" :key="a.code" :label="a.name" :value="a.code" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('alarm.notify.colMinLevel')">
          <el-select v-model="policyDialog.form.minLevel">
            <el-option
              v-for="(l, k) in ALARM_LEVELS"
              :key="k"
              :label="t('alarm.list.levelAndAbove', { level: l.label })"
              :value="Number(k)"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('common.label.org')">
          <el-tree-select
            v-model="policyDialog.form.orgIds"
            :data="org.tree"
            :props="{ label: 'name', children: 'children' }"
            node-key="id"
            multiple
            check-strictly
            show-checkbox
            default-expand-all
            :placeholder="t('alarm.notify.selectNonAll')"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item :label="t('alarm.notify.sendChannels')" prop="channelIds">
          <el-select v-model="policyDialog.form.channelIds" multiple style="width: 100%">
            <el-option v-for="c in channels.rows" :key="c.id" :label="c.name" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('alarm.notify.quietPeriod')">
          <el-time-picker
            v-model="quiet"
            is-range
            format="HH:mm"
            value-format="HH:mm"
            :range-separator="t('alarm.notify.rangeTo')"
            :start-placeholder="t('alarm.list.rangeStart')"
            :end-placeholder="t('alarm.list.rangeEnd')"
          />
        </el-form-item>
        <el-form-item :label="t('alarm.notify.quietBypass')">
          <el-select v-model="policyDialog.form.quietBypassLevel">
            <el-option :label="t('alarm.notify.noneSent')" :value="0" />
            <el-option
              v-for="(l, k) in ALARM_LEVELS"
              :key="k"
              :label="t('alarm.list.levelAndAbove', { level: l.label })"
              :value="Number(k)"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('alarm.notify.throttle')">
          <el-input-number v-model="policyDialog.form.throttleMinutes" :min="0" :max="1440" />
          <span class="muted ml-6">{{ t('alarm.notify.throttleHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('alarm.notify.notifyClosed')">
          <el-switch v-model="policyDialog.form.notifyClosed" />
        </el-form-item>
        <el-form-item :label="t('alarm.notify.titleTpl')">
          <el-input
            v-model="policyDialog.form.titleTemplate"
            maxlength="255"
            :placeholder="t('alarm.notify.tplPh')"
          />
        </el-form-item>
        <el-form-item :label="t('alarm.notify.contentTpl')">
          <el-input
            v-model="policyDialog.form.contentTemplate"
            type="textarea"
            :rows="3"
            maxlength="2000"
            :placeholder="t('alarm.notify.tplPh')"
          />
          <div class="muted mono hint">{{ t('alarm.notify.placeholders', { list: PLACEHOLDERS }) }}</div>
        </el-form-item>
        <el-form-item :label="t('common.label.enabled')">
          <el-switch v-model="policyDialog.form.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="policyDialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="policyDialog.saving" @click="savePolicy">
          {{ t('common.action.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.hint {
  font-size: 12px;
  line-height: 1.5;
}
</style>
