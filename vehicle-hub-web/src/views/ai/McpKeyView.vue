<script setup lang="ts">
import { reactive, ref, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { aiApi } from '@/api/ai'
import { userApi } from '@/api/system'
import { useList } from '@/composables/useTable'
import { confirmAction } from '@/composables/useConfirm'
import { useAiStore } from '@/stores/ai'
import { useAuthStore } from '@/stores/auth'
import type { Id } from '@/types/common'
import type { McpKeyView } from '@/types/ai'
import type { UserView } from '@/types/system'
import { formatRelative, formatTime } from '@/utils/format'
import { backendUrl } from '@/utils/url'
import AiDisabledAlert from '@/components/ai/AiDisabledAlert.vue'

/**
 * MCP 密钥：外部 Agent（Claude、Cursor、行业 Agent）通过 MCP 调用平台的查询和指令工具。
 * 每把钥匙绑定一个用户，按这个用户的权限和数据范围访问；写操作默认关闭，打开后也要在平台上确认。
 */
const { t } = useI18n()
const ai = useAiStore()
const auth = useAuthStore()
const list = useList(() => aiApi.mcpKeys())
const form = reactive({
  visible: false,
  saving: false,
  name: '',
  userId: undefined as Id | undefined,
  allowWrite: false,
  expiresAt: null as string | null,
  remark: '',
})
const users = shallowRef<UserView[]>([])
const created = ref<string>()
const endpoint = `${window.location.origin}${backendUrl('/mcp')}`

async function searchUsers(keyword: string) {
  users.value =
    (await userApi.page({ keyword: keyword || undefined, page: 1, size: 20 }).catch(() => null))?.items ?? []
}

async function create() {
  if (!form.name.trim()) {
    ElMessage.warning(t('ai.mcp.nameRequired'))
    return
  }
  form.saving = true
  try {
    const r = await aiApi.createMcpKey({
      name: form.name.trim(),
      userId: form.userId ?? null,
      allowWrite: form.allowWrite,
      expiresAt: form.expiresAt,
      remark: form.remark,
    })
    created.value = r.key
    form.visible = false
    void list.load()
  } finally {
    form.saving = false
  }
}

async function toggle(row: McpKeyView) {
  await aiApi.setMcpKeyEnabled(row.id, !row.enabled)
  void list.load()
}

async function remove(row: McpKeyView) {
  if (
    await confirmAction(t('ai.mcp.confirmDelete', { name: row.name }), () => aiApi.removeMcpKey(row.id), {
      danger: true,
    })
  )
    void list.load()
}

function copy(text: string) {
  void navigator.clipboard?.writeText(text)
  ElMessage.success(t('common.message.copied'))
}

void ai.loadStatus()
</script>

<template>
  <div class="vh-page">
    <AiDisabledAlert />
    <el-alert
      v-if="ai.status && ai.status.enabled && !ai.status.mcpEnabled"
      type="warning"
      :closable="false"
      show-icon
      :title="t('ai.mcp.mcpDisabled')"
    />
    <div class="vh-card">
      <h3 class="vh-card__title">{{ t('ai.mcp.endpoint') }}</h3>
      <div class="endpoint">
        <span class="mono">{{ endpoint }}</span>
        <el-button size="small" @click="copy(endpoint)">
          <el-icon><CopyDocument /></el-icon>
          {{ t('common.action.copy') }}
        </el-button>
      </div>
      <p class="muted">
        {{ t('ai.mcp.endpointHint', { n: ai.status?.tools.length ?? 0 }) }}
      </p>
    </div>
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <el-button
          type="primary"
          @click="
            Object.assign(form, {
              visible: true,
              name: '',
              userId: undefined,
              allowWrite: false,
              expiresAt: null,
              remark: '',
            })
          "
        >
          <el-icon><Plus /></el-icon>
          {{ t('ai.mcp.create') }}
        </el-button>
      </div>
      <el-table v-loading="list.loading" :data="list.rows" row-key="id">
        <el-table-column prop="name" :label="t('ai.mcp.name')" min-width="140" />
        <el-table-column :label="t('ai.mcp.key')" width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.keyPrefix }}…</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('ai.mcp.identity')" width="120">
          <template #default="{ row }">{{ row.username ?? row.userId }}</template>
        </el-table-column>
        <el-table-column :label="t('ai.mcp.write')" width="90">
          <template #default="{ row }">
            <el-tag :type="row.allowWrite ? 'warning' : 'info'" size="small">
              {{ row.allowWrite ? t('ai.mcp.writeAllowed') : t('ai.mcp.readOnly') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('ai.mcp.expires')" width="120">
          <template #default="{ row }">
            {{ row.expiresAt ? formatTime(row.expiresAt, 'YYYY-MM-DD') : t('ai.mcp.permanent') }}
          </template>
        </el-table-column>
        <el-table-column :label="t('ai.mcp.lastUsed')" width="120">
          <template #default="{ row }">{{ formatRelative(row.lastUsedAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.label.status')" width="70">
          <template #default="{ row }">
            <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
              {{ row.enabled ? t('common.action.enable') : t('common.action.disable') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.label.actions')" width="120" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="toggle(row as McpKeyView)">
              {{ row.enabled ? t('common.action.disable') : t('common.action.enable') }}
            </el-button>
            <el-button link type="danger" @click="remove(row as McpKeyView)">
              {{ t('common.action.delete') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="form.visible" :title="t('ai.mcp.createTitle')" width="520px">
      <el-form label-width="90px">
        <el-form-item :label="t('ai.mcp.name')">
          <el-input v-model="form.name" maxlength="64" :placeholder="t('ai.mcp.namePlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('ai.mcp.identity')">
          <el-select
            v-model="form.userId"
            filterable
            remote
            clearable
            :remote-method="searchUsers"
            :placeholder="t('ai.mcp.identityPlaceholder', { name: auth.user?.username ?? '' })"
            style="width: 100%"
          >
            <el-option
              v-for="u in users"
              :key="u.id"
              :label="`${u.displayName} (${u.username})`"
              :value="u.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ai.mcp.write')">
          <el-switch v-model="form.allowWrite" />
          <span class="muted ml-6">{{ t('ai.mcp.writeHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('ai.mcp.expiresAt')">
          <el-date-picker
            v-model="form.expiresAt"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss.SSSZ"
            :placeholder="t('ai.mcp.expiresPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="form.remark" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="form.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="form.saving" @click="create">
          {{ t('ai.mcp.createButton') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      :model-value="!!created"
      :title="t('ai.mcp.createdTitle')"
      width="560px"
      :close-on-click-modal="false"
      @close="created = undefined"
    >
      <el-alert type="warning" :closable="false" show-icon :title="t('ai.mcp.createdHint')" />
      <div class="endpoint">
        <span class="mono">{{ created }}</span>
        <el-button size="small" @click="copy(created ?? '')">
          <el-icon><CopyDocument /></el-icon>
          {{ t('common.action.copy') }}
        </el-button>
      </div>
      <template #footer>
        <el-button type="primary" @click="created = undefined">{{ t('ai.mcp.saved') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.endpoint {
  display: flex;
  gap: 10px;
  align-items: center;
  padding: 10px 12px;
  margin-top: 10px;
  word-break: break-all;
  background: var(--el-fill-color-light);
  border-radius: 4px;
}
</style>
