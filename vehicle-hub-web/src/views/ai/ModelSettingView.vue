<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { aiApi } from '@/api/ai'
import { useList, useTable } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { usePermission } from '@/composables/usePermission'
import { useAiStore } from '@/stores/ai'
import type { ModelExample, ModelForm, ModelView } from '@/types/ai'
import { formatTime } from '@/utils/format'
import AiDisabledAlert from '@/components/ai/AiDisabledAlert.vue'
import TablePager from '@/components/common/TablePager.vue'

/**
 * 模型设置：OpenAI 兼容接口（含国内各家、本地 Ollama / vLLM）和 Claude。key 加密存库，接口只返回打码值。
 * 「用于对话」的模型跑平台助手、报文解读、诊断；「用于看图」的模型做报警复核。
 */
const { t } = useI18n()
const { can } = usePermission()
const ai = useAiStore()
const tab = ref('models')
const list = useList(() => aiApi.models())
const examples = shallowRef<ModelExample[]>([])
const callLogs = useTable(
  (q) => aiApi.callLogs(q),
  { success: undefined as boolean | undefined },
  { immediate: false },
)
const toolLogs = useTable((q) => aiApi.toolLogs(q), { tool: '' }, { immediate: false })
const dialog = useFormDialog<ModelForm>({
  name: '',
  protocol: 'OPENAI',
  baseUrl: '',
  apiKey: '',
  model: '',
  temperature: 0.2,
  timeoutSeconds: 60,
  maxTokens: 4096,
  useForChat: true,
  useForVision: false,
  enabled: true,
  remark: '',
})
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('ai.model.nameRequired') }],
  model: [{ required: true, message: t('ai.model.modelRequired') }],
}))
const testing = ref<string | null>(null)
const exampleModels = computed(() => examples.value.filter((e) => e.protocol === dialog.form.protocol))

function applyExample(e: ModelExample) {
  Object.assign(dialog.form, {
    protocol: e.protocol,
    baseUrl: e.baseUrl,
    model: e.models[0] ?? '',
    useForVision: e.vision,
  })
  if (!dialog.form.name) dialog.form.name = e.provider
}

function edit(row: ModelView) {
  dialog.open(row.id, {
    ...row,
    temperature: row.temperature ?? 0.2,
    baseUrl: row.baseUrl ?? '',
    apiKey: row.apiKey ?? '',
    remark: row.remark ?? '',
  })
}

async function save() {
  if (await dialog.submit((f, id) => (id ? aiApi.updateModel(id, f) : aiApi.createModel(f)))) {
    void list.load()
    void ai.loadStatus(true)
  }
}

async function test(row: ModelView) {
  testing.value = row.id
  try {
    const r = await aiApi.testModel(row.id)
    if (r.success) ElMessage.success(t('ai.model.testOk', { ms: r.latencyMs, reply: r.reply ?? '' }))
    else ElMessage.error(t('ai.model.testFailed', { error: r.error ?? '' }))
  } finally {
    testing.value = null
  }
}

async function remove(row: ModelView) {
  if (
    await confirmAction(t('ai.model.confirmDelete', { name: row.name }), () => aiApi.removeModel(row.id), {
      danger: true,
    })
  )
    void list.load()
}

function onTab(name: string | number) {
  if (name === 'calls' && !callLogs.rows.length) void callLogs.load()
  if (name === 'tools' && !toolLogs.rows.length) void toolLogs.load()
}

onMounted(async () => {
  examples.value = await aiApi.modelExamples().catch(() => [])
})
</script>

<template>
  <div class="vh-page">
    <AiDisabledAlert />
    <el-tabs v-model="tab" class="vh-card" @tab-change="onTab">
      <el-tab-pane :label="t('ai.model.modelsTab')" name="models">
        <div class="vh-toolbar">
          <el-button type="primary" @click="dialog.open()">
            <el-icon><Plus /></el-icon>
            {{ t('ai.model.add') }}
          </el-button>
          <span v-if="ai.status" class="muted">
            {{
              t('ai.model.statusLine', {
                chat: ai.status.chatReady ? t('ai.model.ready') : t('ai.model.notConfigured'),
                vision: ai.status.visionReady ? t('ai.model.ready') : t('ai.model.notConfigured'),
                mcp: ai.status.mcpEnabled
                  ? t('ai.model.mcpOn', { version: ai.status.mcpVersion })
                  : t('ai.model.mcpOff'),
              })
            }}
          </span>
        </div>
        <el-table v-loading="list.loading" :data="list.rows" row-key="id">
          <el-table-column prop="name" :label="t('common.label.name')" min-width="130" />
          <el-table-column prop="protocol" :label="t('ai.model.protocol')" width="100" />
          <el-table-column prop="model" :label="t('ai.model.model')" min-width="160" />
          <el-table-column
            prop="baseUrl"
            :label="t('ai.model.baseUrl')"
            min-width="200"
            show-overflow-tooltip
          />
          <el-table-column label="Key" width="80">
            <template #default="{ row }">
              {{ row.apiKeyConfigured ? t('ai.model.configured') : '—' }}
            </template>
          </el-table-column>
          <el-table-column :label="t('ai.model.usage')" width="120">
            <template #default="{ row }">
              <el-tag v-if="row.useForChat" size="small" class="tag">{{ t('ai.model.chat') }}</el-tag>
              <el-tag v-if="row.useForVision" size="small" type="warning" class="tag">
                {{ t('ai.model.vision') }}
              </el-tag>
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
              <el-button link type="primary" :loading="testing === row.id" @click="test(row as ModelView)">
                {{ t('common.action.test') }}
              </el-button>
              <el-button link type="primary" @click="edit(row as ModelView)">
                {{ t('common.action.edit') }}
              </el-button>
              <el-button link type="danger" @click="remove(row as ModelView)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane :label="t('ai.model.callsTab')" name="calls">
        <el-select
          v-model="callLogs.query.success"
          :placeholder="t('ai.model.result')"
          clearable
          @change="callLogs.search()"
        >
          <el-option :label="t('ai.model.success')" :value="true" />
          <el-option :label="t('ai.model.failure')" :value="false" />
        </el-select>
        <el-table v-loading="callLogs.loading" :data="callLogs.rows" row-key="id" style="margin-top: 10px">
          <el-table-column :label="t('common.label.time')" width="170">
            <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
          </el-table-column>
          <el-table-column prop="purpose" :label="t('ai.model.usage')" width="110" />
          <el-table-column prop="model" :label="t('ai.model.model')" min-width="150" />
          <el-table-column :label="t('ai.model.result')" width="70">
            <template #default="{ row }">
              <el-tag :type="row.success ? 'success' : 'danger'" size="small">
                {{ row.success ? t('ai.model.success') : t('ai.model.failure') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('ai.model.duration')" width="90">
            <template #default="{ row }">{{ row.durationMs }} ms</template>
          </el-table-column>
          <el-table-column :label="t('ai.model.tokens')" width="140">
            <template #default="{ row }">{{ row.inputTokens }} / {{ row.outputTokens }}</template>
          </el-table-column>
          <el-table-column prop="error" :label="t('ai.model.error')" min-width="200" show-overflow-tooltip />
        </el-table>
        <TablePager :table="callLogs" />
      </el-tab-pane>

      <el-tab-pane v-if="can('agent:manage')" :label="t('ai.model.toolsTab')" name="tools">
        <el-input
          v-model="toolLogs.query.tool"
          :placeholder="t('ai.model.toolName')"
          clearable
          style="width: 200px"
          @change="toolLogs.search()"
        />
        <el-table v-loading="toolLogs.loading" :data="toolLogs.rows" row-key="id" style="margin-top: 10px">
          <el-table-column :label="t('common.label.time')" width="170">
            <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
          </el-table-column>
          <el-table-column prop="source" :label="t('ai.model.source')" width="80" />
          <el-table-column prop="username" :label="t('ai.model.user')" width="100" />
          <el-table-column :label="t('ai.model.tool')" width="180">
            <template #default="{ row }">
              <span class="mono">{{ row.tool }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="outcome" :label="t('ai.model.result')" width="80" />
          <el-table-column
            prop="summary"
            :label="t('ai.model.summary')"
            min-width="200"
            show-overflow-tooltip
          />
          <el-table-column
            prop="arguments"
            :label="t('ai.model.arguments')"
            min-width="200"
            show-overflow-tooltip
          />
          <el-table-column :label="t('ai.model.duration')" width="80">
            <template #default="{ row }">{{ row.durationMs }} ms</template>
          </el-table-column>
        </el-table>
        <TablePager :table="toolLogs" />
      </el-tab-pane>
    </el-tabs>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('ai.model.editTitle') : t('ai.model.add')"
      width="640px"
    >
      <div v-if="!dialog.editing && examples.length" class="examples">
        <span class="muted">{{ t('ai.model.quickFill') }}</span>
        <el-button v-for="e in examples" :key="e.provider" size="small" @click="applyExample(e)">
          {{ e.provider }}
        </el-button>
      </div>
      <el-form :ref="dialog.bindForm" :model="dialog.form" :rules="rules" label-width="100px">
        <el-form-item :label="t('common.label.name')" prop="name">
          <el-input v-model="dialog.form.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('ai.model.protocol')">
          <el-radio-group v-model="dialog.form.protocol">
            <el-radio value="OPENAI">{{ t('ai.model.openaiCompatible') }}</el-radio>
            <el-radio value="ANTHROPIC">Anthropic</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('ai.model.baseUrl')">
          <el-input v-model="dialog.form.baseUrl" :placeholder="t('ai.model.baseUrlPlaceholder')" />
        </el-form-item>
        <el-form-item label="API Key">
          <el-input
            v-model="dialog.form.apiKey"
            type="password"
            show-password
            :placeholder="dialog.editing ? t('ai.model.apiKeyKeep') : t('ai.model.apiKeyOptional')"
          />
        </el-form-item>
        <el-form-item :label="t('ai.model.modelName')" prop="model">
          <el-select
            v-model="dialog.form.model"
            filterable
            allow-create
            default-first-option
            style="width: 100%"
          >
            <el-option v-for="m in exampleModels.flatMap((e) => e.models)" :key="m" :label="m" :value="m" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ai.model.temperature')">
          <el-slider
            v-model="dialog.form.temperature"
            :min="0"
            :max="2"
            :step="0.1"
            show-input
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item :label="t('ai.model.timeoutSeconds')">
          <el-input-number v-model="dialog.form.timeoutSeconds" :min="5" :max="600" />
        </el-form-item>
        <el-form-item :label="t('ai.model.maxTokens')">
          <el-input-number v-model="dialog.form.maxTokens" :min="64" :max="128000" :step="512" />
          <span class="muted ml-6">token</span>
        </el-form-item>
        <el-form-item :label="t('ai.model.usage')">
          <el-checkbox v-model="dialog.form.useForChat">{{ t('ai.model.useForChat') }}</el-checkbox>
          <el-checkbox v-model="dialog.form.useForVision">{{ t('ai.model.useForVision') }}</el-checkbox>
        </el-form-item>
        <el-form-item :label="t('common.label.enabled')">
          <el-switch v-model="dialog.form.enabled" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="dialog.form.remark" maxlength="255" />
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
.tag {
  margin-right: 4px;
}

.examples {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
  margin-bottom: 14px;
}

.examples .el-button {
  margin: 0;
}
</style>
