<script setup lang="ts">
import { computed, reactive, ref, shallowRef } from 'vue'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { jt809Api } from '@/api/integration'
import { useList } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { usePermission } from '@/composables/usePermission'
import { useInterval } from '@/composables/useInterval'
import type {
  Jt809Session,
  Jt809SubordinateForm,
  Jt809SubordinateView,
  MockUpperStatus,
} from '@/types/integration'
import { formatRelative } from '@/utils/format'
import { plateColorOptions } from '@/utils/jt808'

/**
 * 809 下级平台（我方是上级）：下级平台台账、在线会话、对下级查岗 / 下发报文 / 督办 / 拍照。
 * 另有「模拟上级」：联调我方作为下级的上报链路时，不用真的上级平台。
 */
type Action = 'post-query' | 'info' | 'urge' | 'photo'
const ACTIONS: Action[] = ['post-query', 'info', 'urge', 'photo']

const { t } = useI18n()
const actionTitles = computed(
  () =>
    Object.fromEntries(ACTIONS.map((k) => [k, t(`integration.subord.actions.${k}`)])) as Record<
      Action,
      string
    >,
)
const { can } = usePermission()
const tab = ref('subordinates')
const list = useList(() => jt809Api.subordinates())
const sessions = shallowRef<Jt809Session[]>([])
const mock = shallowRef<MockUpperStatus | null>(null)

async function refreshLive() {
  sessions.value = await jt809Api.sessions().catch(() => [])
  if (tab.value === 'mock') mock.value = await jt809Api.mockStatus().catch(() => null)
}
useInterval(() => void refreshLive(), 10_000, { immediate: true })

const sessionOf = (id: string) => sessions.value.find((s) => s.subordinateId === id)

const dialog = useFormDialog<Jt809SubordinateForm>({
  name: '',
  accessCode: 0,
  userId: 0,
  password: '',
  standard: '2011',
  protocolVersion: '1.0.0',
  encrypt: false,
  m1: null,
  ia1: null,
  ic1: null,
  ipWhitelist: '',
  downLinkHost: '',
  enabled: true,
  remark: '',
})
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('integration.subord.ruleName') }],
}))

const action = reactive({
  visible: false,
  kind: 'post-query' as Action,
  target: null as Jt809SubordinateView | null,
  mock: false,
  question: '',
  objectType: 1,
  content: '',
  plateNo: '',
  plateColor: 2,
  warnType: 1,
  deadlineMinutes: 30,
  level: 1,
  lensId: 1,
  size: 1,
  saving: false,
})
const actionTitle = computed(
  () => (action.mock ? t('integration.subord.mockPrefix') : '') + actionTitles.value[action.kind],
)

function edit(row: Jt809SubordinateView) {
  dialog.open(row.id, {
    ...row,
    userId: Number(row.userId),
    password: '',
    m1: null,
    ia1: null,
    ic1: null,
    ipWhitelist: row.ipWhitelist ?? '',
    downLinkHost: row.downLinkHost ?? '',
    remark: row.remark ?? '',
  })
}

async function save() {
  if (
    await dialog.submit((f, id) => (id ? jt809Api.updateSubordinate(id, f) : jt809Api.createSubordinate(f)))
  )
    void list.load()
}

async function toggle(row: Jt809SubordinateView) {
  await jt809Api.setSubordinateEnabled(row.id, !row.enabled)
  void list.load()
}

async function remove(row: Jt809SubordinateView) {
  if (
    await confirmAction(
      t('integration.subord.confirmRemove', { name: row.name }),
      () => jt809Api.removeSubordinate(row.id),
      {
        danger: true,
      },
    )
  )
    void list.load()
}

function openAction(kind: Action, target: Jt809SubordinateView | null) {
  Object.assign(action, {
    visible: true,
    kind,
    target,
    mock: target == null,
    question: '',
    content: '',
    plateNo: '',
    saving: false,
  })
}

async function submitAction() {
  action.saving = true
  try {
    const id = action.target?.id
    const vehicle = { plateNo: action.plateNo.trim(), plateColor: action.plateColor }
    switch (action.kind) {
      case 'post-query':
        await (id
          ? jt809Api.postQuery(id, action.question, action.objectType)
          : jt809Api.mockPostQuery(action.question))
        break
      case 'info':
        await jt809Api.sendInfo(id!, action.content)
        break
      case 'urge':
        await (id
          ? jt809Api.urgeTodo(id, {
              ...vehicle,
              warnType: action.warnType,
              deadlineMinutes: action.deadlineMinutes,
              level: action.level,
            })
          : jt809Api.mockUrge({
              ...vehicle,
              warnType: action.warnType,
              deadlineMinutes: action.deadlineMinutes,
            }))
        break
      case 'photo':
        await jt809Api.takePhoto(id!, { ...vehicle, lensId: action.lensId, size: action.size })
        break
    }
    ElMessage.success(t('integration.subord.sent'))
    action.visible = false
  } finally {
    action.saving = false
  }
}
</script>

<template>
  <div class="vh-page">
    <el-tabs v-model="tab" class="vh-card" @tab-change="refreshLive">
      <el-tab-pane :label="t('integration.subord.tabSub')" name="subordinates">
        <div class="vh-toolbar">
          <el-button v-if="can('jt809:manage')" type="primary" @click="dialog.open()">
            <el-icon><Plus /></el-icon>
            {{ t('integration.subord.add') }}
          </el-button>
          <span class="muted">{{ t('integration.subord.intro') }}</span>
        </div>
        <el-table v-loading="list.loading" :data="list.rows" row-key="id">
          <el-table-column prop="name" :label="t('common.label.name')" min-width="140" />
          <el-table-column prop="accessCode" :label="t('integration.subord.accessCode')" width="110" />
          <el-table-column prop="userId" :label="t('integration.subord.userName')" width="110" />
          <el-table-column prop="standard" :label="t('integration.subord.version')" width="70" />
          <el-table-column :label="t('integration.subord.online')" width="190">
            <template #default="{ row }">
              <template v-if="sessionOf(row.id)">
                <el-tag type="success" size="small">{{ t('common.state.online') }}</el-tag>
                <span class="muted ml-6">{{ sessionOf(row.id)!.remoteAddress }}</span>
              </template>
              <el-tag v-else type="info" size="small">{{ t('common.state.offline') }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('integration.subord.locations')" width="130">
            <template #default="{ row }">{{ sessionOf(row.id)?.locations ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('integration.subord.lastActive')" width="120">
            <template #default="{ row }">{{ formatRelative(sessionOf(row.id)?.lastActiveAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('common.label.status')" width="90">
            <template #default="{ row }">
              <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
                {{ row.enabled ? t('common.state.enabled') : t('common.state.disabled') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('common.label.actions')" width="320" fixed="right">
            <template #default="{ row }">
              <template v-if="can('jt809:manage')">
                <el-dropdown
                  trigger="click"
                  @command="(k: Action) => openAction(k, row as Jt809SubordinateView)"
                >
                  <el-button link type="primary">
                    {{ t('integration.subord.supervise') }}
                    <el-icon><ArrowDown /></el-icon>
                  </el-button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item v-for="(title, k) in actionTitles" :key="k" :command="k">
                        {{ title }}
                      </el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
                <el-button link type="primary" class="ml-6" @click="edit(row as Jt809SubordinateView)">
                  {{ t('common.action.edit') }}
                </el-button>
                <el-button link type="primary" @click="toggle(row as Jt809SubordinateView)">
                  {{ row.enabled ? t('common.action.disable') : t('common.action.enable') }}
                </el-button>
                <el-button link type="danger" @click="remove(row as Jt809SubordinateView)">
                  {{ t('common.action.delete') }}
                </el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane :label="t('integration.subord.tabMock')" name="mock">
        <el-alert type="info" :closable="false" show-icon class="mock-hint">
          <template #title>{{ t('integration.subord.mockHint') }}</template>
        </el-alert>
        <template v-if="mock">
          <el-descriptions :column="4" border size="small">
            <el-descriptions-item :label="t('integration.subord.port')">{{ mock.port }}</el-descriptions-item>
            <el-descriptions-item :label="t('integration.subord.userName')">
              {{ mock.userId }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('integration.subord.accessCode')">
              {{ mock.accessCode }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('integration.subord.subLink')">
              {{
                mock.downLinkConnected
                  ? t('integration.subord.connected')
                  : t('integration.subord.notConnected')
              }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('integration.subord.realtime')">
              {{ mock.realtimePoints }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('integration.subord.history')">
              {{ mock.historyPoints }}
            </el-descriptions-item>
          </el-descriptions>
          <div v-if="can('jt809:manage')" class="mock-actions">
            <el-button @click="openAction('post-query', null)">
              {{ t('integration.subord.mockPost') }}
            </el-button>
            <el-button @click="openAction('urge', null)">{{ t('integration.subord.mockUrge') }}</el-button>
          </div>
          <div class="mock-grid">
            <div>
              <b>{{ t('integration.subord.recent') }}</b>
              <pre class="code-block">{{
                mock.recentLocations.join('\n') || t('integration.subord.none')
              }}</pre>
            </div>
            <div>
              <b>{{ t('integration.subord.answers') }}</b>
              <pre class="code-block">{{ mock.answers.join('\n') || t('integration.subord.none') }}</pre>
            </div>
            <div>
              <b>{{ t('integration.subord.received') }}</b>
              <pre class="code-block">{{ mock.received.join('\n') || t('integration.subord.none') }}</pre>
            </div>
          </div>
        </template>
        <el-empty v-else :description="t('integration.subord.mockOff')" :image-size="60" />
      </el-tab-pane>
    </el-tabs>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('integration.subord.edit') : t('integration.subord.add')"
      width="700px"
    >
      <el-form
        :ref="dialog.bindForm"
        :model="dialog.form"
        :rules="rules"
        label-width="150px"
        class="vh-grid-form"
      >
        <el-form-item :label="t('common.label.name')" prop="name" class="full">
          <el-input v-model="dialog.form.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('integration.subord.accessCode')">
          <el-input-number v-model="dialog.form.accessCode" :min="0" :controls="false" style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('integration.subord.userId')">
          <el-input-number v-model="dialog.form.userId" :min="0" :controls="false" style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('integration.subord.password')">
          <el-input
            v-model="dialog.form.password"
            type="password"
            show-password
            maxlength="8"
            :placeholder="dialog.editing ? t('integration.subord.keepBlank') : ''"
          />
        </el-form-item>
        <el-form-item :label="t('integration.subord.standard')">
          <el-radio-group v-model="dialog.form.standard">
            <el-radio value="2011">2011</el-radio>
            <el-radio value="2019">2019</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('integration.subord.protocolVersion')">
          <el-input v-model="dialog.form.protocolVersion" />
        </el-form-item>
        <el-form-item :label="t('integration.subord.encrypt')">
          <el-switch v-model="dialog.form.encrypt" />
        </el-form-item>
        <el-form-item v-if="dialog.form.encrypt" label="M1 / IA1 / IC1" class="full">
          <el-input-number v-model="dialog.form.m1" :controls="false" placeholder="M1" />
          <el-input-number v-model="dialog.form.ia1" :controls="false" placeholder="IA1" class="ml-6" />
          <el-input-number v-model="dialog.form.ic1" :controls="false" placeholder="IC1" class="ml-6" />
        </el-form-item>
        <el-form-item :label="t('integration.subord.ipWhitelist')" class="full">
          <el-input v-model="dialog.form.ipWhitelist" :placeholder="t('integration.subord.ipPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('integration.subord.downHost')" class="full">
          <el-input
            v-model="dialog.form.downLinkHost"
            :placeholder="t('integration.subord.downHostPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('common.label.enabled')">
          <el-switch v-model="dialog.form.enabled" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')" class="full">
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

    <el-dialog v-model="action.visible" :title="actionTitle" width="520px">
      <el-form label-width="130px">
        <template v-if="action.kind === 'post-query'">
          <el-form-item v-if="!action.mock" :label="t('integration.subord.queryTarget')">
            <el-radio-group v-model="action.objectType">
              <el-radio :value="1">{{ t('integration.subord.targetSub') }}</el-radio>
              <el-radio :value="2">{{ t('integration.subord.targetOwner') }}</el-radio>
              <el-radio :value="3">{{ t('integration.subord.targetAll') }}</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item :label="t('integration.subord.question')">
            <el-input v-model="action.question" type="textarea" :rows="3" maxlength="500" />
          </el-form-item>
        </template>
        <el-form-item v-else-if="action.kind === 'info'" :label="t('integration.subord.content')">
          <el-input v-model="action.content" type="textarea" :rows="3" maxlength="500" />
        </el-form-item>
        <template v-else>
          <el-form-item :label="t('integration.subord.plateNo')">
            <el-input v-model="action.plateNo" style="width: 180px" />
            <el-select v-model="action.plateColor" class="ml-6" style="width: 100px">
              <el-option v-for="c in plateColorOptions" :key="c.value" :label="c.label" :value="c.value" />
            </el-select>
          </el-form-item>
          <template v-if="action.kind === 'urge'">
            <el-form-item :label="t('integration.subord.warnType')">
              <el-input-number v-model="action.warnType" :min="1" :max="65535" />
            </el-form-item>
            <el-form-item :label="t('integration.subord.deadline')">
              <el-input-number v-model="action.deadlineMinutes" :min="1" :max="1440" />
            </el-form-item>
            <el-form-item v-if="!action.mock" :label="t('integration.subord.level')">
              <el-radio-group v-model="action.level">
                <el-radio :value="0">{{ t('integration.subord.urgent') }}</el-radio>
                <el-radio :value="1">{{ t('integration.subord.normal') }}</el-radio>
              </el-radio-group>
            </el-form-item>
          </template>
          <template v-else>
            <el-form-item :label="t('integration.subord.lens')">
              <el-input-number v-model="action.lensId" :min="0" :max="255" />
            </el-form-item>
            <el-form-item :label="t('integration.subord.size')">
              <el-input-number v-model="action.size" :min="0" :max="255" />
            </el-form-item>
          </template>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="action.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="action.saving" @click="submitAction">
          {{ t('common.action.send') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.mock-hint {
  margin-bottom: 10px;
}

.mock-actions {
  margin: 12px 0;
}

.mock-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;

  pre {
    height: 240px;
    margin-top: 6px;
  }
}
</style>
