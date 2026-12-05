<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { deepClone } from '@/utils/clone'
import { pushApi } from '@/api/integration'
import { useList } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { usePermission } from '@/composables/usePermission'
import { useInterval } from '@/composables/useInterval'
import type {
  BreakerState,
  KafkaConfig,
  MqttConfig,
  PushTargetConfig,
  PushTargetForm,
  PushTargetType,
  PushTargetView,
  PushTestResult,
  WebhookConfig,
} from '@/types/integration'
import { BREAKER } from '@/utils/integration'
import { formatNumber, formatRelative } from '@/utils/format'
import KeyValueEditor from '@/components/integration/KeyValueEditor.vue'

/** 推送目标：新增 → 测试连通 → 保存；列表带实时运行状态（积压、熔断、成功失败、耗时），10 秒刷新 */
const TYPES: Record<PushTargetType, string> = { webhook: 'HTTP Webhook', mqtt: 'MQTT', kafka: 'Kafka' }

interface ConfigDrafts {
  webhook: WebhookConfig
  mqtt: MqttConfig
  kafka: KafkaConfig
}

const emptyDrafts = (): ConfigDrafts => ({
  webhook: {
    type: 'webhook',
    url: '',
    headers: {},
    secret: '',
    timeoutMs: 5000,
    batch: false,
    batchSize: 50,
  },
  mqtt: {
    type: 'mqtt',
    brokerUrl: 'tcp://',
    clientId: '',
    username: '',
    password: '',
    topicTemplate: 'vh/{terminalId}/{type}',
    qos: 1,
    retained: false,
    timeoutMs: 10000,
  },
  kafka: { type: 'kafka', bootstrapServers: '', topic: '', properties: {}, timeoutMs: 15000 },
})

const { t } = useI18n()
const { can } = usePermission()
const list = useList(() => pushApi.targets())
const dialog = useFormDialog<Omit<PushTargetForm, 'config'>>({
  name: '',
  enabled: true,
  rateLimit: 0,
  maxAttempts: 10,
  remark: '',
})
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('integration.target.ruleName') }],
}))
const testing = ref(false)
const testResult = ref<PushTestResult>()
// 带 // 的地址不要写成模板里的静态属性：vue-tsc 生成代码时会把它当成注释开头
const HINTS = { webhook: 'https://example.com/vh/push', mqtt: 'tcp://broker:1883' }
const topicHint = computed(() =>
  t('integration.target.topicHint', { a: '{terminalId}', b: '{type}', c: '{vehicleId}' }),
)

/**
 * 三种目标的配置各存一份草稿，切换类型时互不覆盖；保存、测试时取当前类型那份。
 * （不直接编辑联合类型的 config：模板里按类型绑定字段时类型收窄不可靠）
 */
const configType = ref<PushTargetType>('webhook')
const configs = reactive<ConfigDrafts>(emptyDrafts())
const targetForm = dialog.form
const currentConfig = (): PushTargetConfig => deepClone(configs[configType.value])

useInterval(() => {
  if (!list.loading)
    void pushApi
      .targets()
      .then((rows) => (list.rows = rows))
      .catch(() => undefined)
}, 10_000)

function changeType(value: string | number | boolean | undefined) {
  configType.value = value as PushTargetType
  testResult.value = undefined
}

function resetConfigs(config?: PushTargetConfig) {
  Object.assign(configs, emptyDrafts())
  if (config) {
    configType.value = config.type
    Object.assign(configs[config.type], deepClone(config))
  } else {
    configType.value = 'webhook'
  }
  testResult.value = undefined
}

function create() {
  dialog.open()
  resetConfigs()
}

function edit(row: PushTargetView) {
  dialog.open(row.id, {
    name: row.name,
    enabled: row.enabled,
    rateLimit: row.rateLimit,
    maxAttempts: row.maxAttempts,
    remark: row.remark ?? '',
  })
  resetConfigs(row.config)
}

async function test() {
  testing.value = true
  try {
    testResult.value = await pushApi.testConfig(currentConfig(), dialog.editingId ?? undefined)
  } finally {
    testing.value = false
  }
}

async function testSaved(row: PushTargetView) {
  const r = await pushApi.testTarget(row.id)
  if (r.success) ElMessage.success(t('integration.target.pingOk', { ms: r.latencyMs }))
  else ElMessage.error(t('integration.target.pingFail', { detail: r.detail ?? '' }))
}

async function save() {
  const ok = await dialog.submit((f, id) => {
    const form: PushTargetForm = { ...f, config: currentConfig() }
    return id ? pushApi.updateTarget(id, form) : pushApi.createTarget(form)
  })
  if (ok) void list.load()
}

async function toggle(row: PushTargetView) {
  await pushApi.setTargetEnabled(row.id, !row.enabled)
  void list.load()
}

async function remove(row: PushTargetView) {
  if (
    await confirmAction(
      t('integration.target.confirmRemove', { name: row.name }),
      () => pushApi.removeTarget(row.id),
      { danger: true },
    )
  ) {
    void list.load()
  }
}

const address = (c: PushTargetConfig) =>
  c.type === 'webhook'
    ? c.url
    : c.type === 'mqtt'
      ? `${c.brokerUrl} · ${c.topicTemplate}`
      : `${c.bootstrapServers} · ${c.topic}`
</script>

<template>
  <div class="vh-page">
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <div class="vh-toolbar__left">
          <el-button v-if="can('push:manage')" type="primary" @click="create">
            <el-icon><Plus /></el-icon>
            {{ t('integration.target.add') }}
          </el-button>
          <el-button @click="list.load()">
            <el-icon><Refresh /></el-icon>
            {{ t('common.action.refresh') }}
          </el-button>
        </div>
        <span class="muted">{{ t('integration.target.intro') }}</span>
      </div>
      <el-table v-loading="list.loading" :data="list.rows" row-key="id">
        <el-table-column prop="name" :label="t('common.label.name')" min-width="130" />
        <el-table-column :label="t('integration.target.type')" width="110">
          <template #default="{ row }">{{ TYPES[row.type as PushTargetType] }}</template>
        </el-table-column>
        <el-table-column :label="t('integration.target.address')" min-width="220">
          <template #default="{ row }">
            <span class="mono ellipsis">{{ address(row.config) }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.target.subscriptions')" width="70" prop="subscriptions" />
        <el-table-column :label="t('common.label.status')" width="100">
          <template #default="{ row }">
            <el-tag v-if="!row.enabled" type="info" size="small">
              {{ t('integration.target.disabled') }}
            </el-tag>
            <el-tag
              v-else-if="row.runtime"
              :type="BREAKER[row.runtime.breaker as BreakerState].type"
              size="small"
            >
              {{ BREAKER[row.runtime.breaker as BreakerState].label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.target.backlog')" width="90">
          <template #default="{ row }">
            {{ row.runtime ? row.runtime.queued + row.runtime.outboxPending : '—' }}
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.target.counts')" width="190">
          <template #default="{ row }">
            <template v-if="row.runtime">
              <span>{{ row.runtime.success }}</span>
              /
              <span class="text-danger">{{ row.runtime.failure }}</span>
              /
              <span class="text-danger">{{ row.runtime.deadLetters }}</span>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.target.avgLatency')" width="110">
          <template #default="{ row }">
            {{ row.runtime ? `${formatNumber(row.runtime.avgLatencyMs, 0)} ms` : '—' }}
          </template>
        </el-table-column>
        <el-table-column :label="t('integration.target.lastError')" min-width="180">
          <template #default="{ row }">
            <el-tooltip v-if="row.runtime?.lastError" :content="row.runtime.lastError" placement="top">
              <span class="text-danger ellipsis">
                {{ formatRelative(row.runtime.lastErrorAt) }} {{ row.runtime.lastError }}
              </span>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="280" fixed="right">
          <template #default="{ row }">
            <router-link :to="{ name: 'push-deliveries', query: { targetId: row.id } }" class="vh-op-link">
              {{ t('integration.target.stats') }}
            </router-link>
            <template v-if="can('push:manage')">
              <el-button link type="primary" @click="testSaved(row as PushTargetView)">
                {{ t('common.action.test') }}
              </el-button>
              <el-button link type="primary" @click="edit(row as PushTargetView)">
                {{ t('common.action.edit') }}
              </el-button>
              <el-button link type="primary" @click="toggle(row as PushTargetView)">
                {{ row.enabled ? t('common.action.disable') : t('common.action.enable') }}
              </el-button>
              <el-button link type="danger" @click="remove(row as PushTargetView)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('integration.target.editTitle') : t('integration.target.title')"
      width="660px"
      top="6vh"
    >
      <el-steps
        v-if="!dialog.editing"
        :active="testResult?.success ? 2 : 1"
        finish-status="success"
        simple
        class="steps"
      >
        <el-step :title="t('integration.target.step1')" />
        <el-step :title="t('integration.target.step2')" />
        <el-step :title="t('integration.target.step3')" />
      </el-steps>
      <el-form :ref="dialog.bindForm" :model="targetForm" :rules="rules" label-width="140px">
        <el-form-item :label="t('common.label.name')" prop="name">
          <el-input v-model="targetForm.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('integration.target.type')">
          <el-radio-group :model-value="configType" :disabled="dialog.editing" @change="changeType">
            <el-radio-button v-for="(n, k) in TYPES" :key="k" :value="k">{{ n }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <template v-if="configType === 'webhook'">
          <el-form-item :label="t('integration.target.url')">
            <el-input v-model="configs.webhook.url" :placeholder="HINTS.webhook" />
          </el-form-item>
          <el-form-item :label="t('integration.target.secret')">
            <el-input
              v-model="configs.webhook.secret"
              :placeholder="t('integration.target.secretPlaceholder')"
            />
          </el-form-item>
          <el-form-item :label="t('integration.target.headers')">
            <KeyValueEditor v-model="configs.webhook.headers" />
          </el-form-item>
          <el-form-item :label="t('integration.target.batch')">
            <el-switch v-model="configs.webhook.batch" />
            <span v-if="configs.webhook.batch">
              <span class="muted ml-6">{{ t('integration.target.batchMax') }}</span>
              <el-input-number
                v-model="configs.webhook.batchSize"
                :min="1"
                :max="1000"
                size="small"
                class="ml-6"
              />
              <span class="muted ml-6">{{ t('integration.target.batchUnit') }}</span>
            </span>
          </el-form-item>
        </template>
        <template v-else-if="configType === 'mqtt'">
          <el-form-item :label="t('integration.target.brokerUrl')">
            <el-input v-model="configs.mqtt.brokerUrl" :placeholder="HINTS.mqtt" />
          </el-form-item>
          <el-form-item :label="t('integration.target.topicTemplate')">
            <el-input v-model="configs.mqtt.topicTemplate" />
            <div class="muted hint">{{ topicHint }}</div>
          </el-form-item>
          <el-form-item :label="t('integration.target.clientId')">
            <el-input
              v-model="configs.mqtt.clientId"
              :placeholder="t('integration.target.clientIdPlaceholder')"
            />
          </el-form-item>
          <el-form-item :label="t('integration.target.username')">
            <el-input v-model="configs.mqtt.username" />
          </el-form-item>
          <el-form-item :label="t('integration.target.password')">
            <el-input v-model="configs.mqtt.password" type="password" show-password />
          </el-form-item>
          <el-form-item label="QoS">
            <el-radio-group v-model="configs.mqtt.qos">
              <el-radio :value="0">0</el-radio>
              <el-radio :value="1">1</el-radio>
              <el-radio :value="2">2</el-radio>
            </el-radio-group>
            <el-checkbox v-model="configs.mqtt.retained" class="ml-6">
              {{ t('integration.target.retained') }}
            </el-checkbox>
          </el-form-item>
        </template>
        <template v-else>
          <el-form-item label="Bootstrap">
            <el-input v-model="configs.kafka.bootstrapServers" placeholder="host1:9092,host2:9092" />
          </el-form-item>
          <el-form-item :label="t('integration.target.topic')">
            <el-input v-model="configs.kafka.topic" />
          </el-form-item>
          <el-form-item :label="t('integration.target.producerProps')">
            <KeyValueEditor
              v-model="configs.kafka.properties"
              :key-placeholder="t('integration.target.propKeyPlaceholder')"
            />
          </el-form-item>
        </template>
        <el-form-item :label="t('integration.target.timeout')">
          <el-input-number v-model="configs[configType].timeoutMs" :min="500" :max="120000" :step="500" />
        </el-form-item>
        <el-form-item :label="t('integration.target.rateLimit')">
          <el-input-number v-model="targetForm.rateLimit" :min="0" :max="100000" />
          <span class="muted ml-6">{{ t('integration.target.unlimited') }}</span>
        </el-form-item>
        <el-form-item :label="t('integration.target.maxAttempts')">
          <el-input-number v-model="targetForm.maxAttempts" :min="1" :max="100" />
          <span class="muted ml-6">{{ t('integration.target.deadAfter') }}</span>
        </el-form-item>
        <el-form-item :label="t('common.label.enabled')">
          <el-switch v-model="targetForm.enabled" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="targetForm.remark" maxlength="255" />
        </el-form-item>
        <el-form-item :label="t('integration.target.connTest')">
          <el-button :loading="testing" @click="test">
            <el-icon><Connection /></el-icon>
            {{ t('integration.target.sendTest') }}
          </el-button>
          <el-alert
            v-if="testResult"
            class="test-result"
            :type="testResult.success ? 'success' : 'error'"
            :closable="false"
            show-icon
            :title="
              testResult.success
                ? t('integration.target.pingOk', { ms: testResult.latencyMs })
                : t('integration.target.testFail')
            "
            :description="testResult.detail ?? ''"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="save">
          {{ t('common.action.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.steps {
  margin-bottom: 16px;
}

.hint {
  font-size: 12px;
}

.test-result {
  margin-top: 8px;
}
</style>
