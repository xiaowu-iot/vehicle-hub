<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { computed, onMounted, shallowRef } from 'vue'
import type { FormRules } from 'element-plus'
import { sensorTemplateApi, terminalModelApi } from '@/api/ledger'
import { useList } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import type { Id } from '@/types/common'
import type { SensorTemplateView, TerminalModelForm, TerminalModelView, VideoChannel } from '@/types/ledger'
import { PROTOCOL_VERSIONS, SAFETY_DIALECTS } from '@/utils/dicts'
import VideoChannelEditor from '@/components/ledger/VideoChannelEditor.vue'

const { t } = useI18n()

const channelText = (list: VideoChannel[]) =>
  list.map((c) => (c.ptz ? t('ledger.channels.withPtz', { n: c.no }) : c.no)).join(', ')

const list = useList(() => terminalModelApi.list())
const templates = shallowRef<SensorTemplateView[]>([])
const dialog = useFormDialog<TerminalModelForm>({
  maker: '',
  model: '',
  protocolVersion: '',
  safetyDialect: '',
  videoChannelList: [],
  sensorTemplateId: null,
  remark: '',
})
const rules = computed<FormRules>(() => ({
  maker: [{ required: true, message: t('ledger.model.makerRequired') }],
  model: [{ required: true, message: t('ledger.model.modelRequired') }],
}))

const templateName = (id: Id | null) => templates.value.find((tpl) => tpl.id === id)?.name ?? '—'
const dialectName = (v: string | null) => SAFETY_DIALECTS.find((d) => d.value === v)?.label ?? v ?? '—'

function edit(row: TerminalModelView) {
  dialog.open(row.id, {
    maker: row.maker,
    model: row.model,
    protocolVersion: row.protocolVersion ?? '',
    safetyDialect: row.safetyDialect ?? '',
    videoChannelList: row.videoChannelList.map((c) => ({ ...c })),
    sensorTemplateId: row.sensorTemplateId,
    remark: row.remark ?? '',
  })
}

async function save() {
  if (await dialog.submit((f, id) => (id ? terminalModelApi.update(id, f) : terminalModelApi.create(f))))
    void list.load()
}

async function remove(row: TerminalModelView) {
  if (
    await confirmAction(
      t('ledger.model.confirmRemove', { maker: row.maker, model: row.model }),
      () => terminalModelApi.remove(row.id),
      {
        danger: true,
      },
    )
  ) {
    void list.load()
  }
}

onMounted(async () => {
  templates.value = await sensorTemplateApi.list().catch(() => [])
})
</script>

<template>
  <div class="vh-page">
    <div class="vh-card vh-table-card">
      <div class="vh-toolbar">
        <div class="vh-toolbar__left">
          <el-button v-permission="'device:manage'" type="primary" @click="dialog.open()">
            <el-icon><Plus /></el-icon>
            {{ t('ledger.model.add') }}
          </el-button>
        </div>
        <span class="muted">{{ t('ledger.model.hint') }}</span>
      </div>
      <el-table v-loading="list.loading" :data="list.rows" row-key="id">
        <el-table-column prop="maker" :label="t('ledger.model.maker')" min-width="120" />
        <el-table-column prop="model" :label="t('ledger.field.model')" min-width="120" />
        <el-table-column :label="t('ledger.field.protocolVersion')" width="100">
          <template #default="{ row }">{{ row.protocolVersion || t('ledger.model.auto') }}</template>
        </el-table-column>
        <el-table-column :label="t('ledger.field.regionalStandard')" width="120">
          <template #default="{ row }">{{ dialectName(row.safetyDialect) }}</template>
        </el-table-column>
        <el-table-column :label="t('ledger.model.videoChannels')" min-width="120">
          <template #default="{ row }">
            <span v-if="row.videoChannelList.length">{{ channelText(row.videoChannelList) }}</span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('ledger.model.sensorTemplate')" min-width="130">
          <template #default="{ row }">{{ templateName(row.sensorTemplateId) }}</template>
        </el-table-column>
        <el-table-column
          prop="remark"
          :label="t('common.label.remark')"
          min-width="140"
          show-overflow-tooltip
        />
        <el-table-column :label="t('common.label.actions')" width="120" fixed="right">
          <template #default="{ row }">
            <el-button
              v-permission="'device:manage'"
              link
              type="primary"
              @click="edit(row as TerminalModelView)"
            >
              {{ t('common.action.edit') }}
            </el-button>
            <el-button
              v-permission="'device:manage'"
              link
              type="danger"
              @click="remove(row as TerminalModelView)"
            >
              {{ t('common.action.delete') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? t('ledger.model.edit') : t('ledger.model.add')"
      width="520px"
    >
      <el-form :ref="dialog.bindForm" :model="dialog.form" :rules="rules" label-width="110px">
        <el-form-item :label="t('ledger.model.maker')" prop="maker">
          <el-input v-model="dialog.form.maker" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('ledger.field.model')" prop="model">
          <el-input v-model="dialog.form.model" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('ledger.field.protocolVersion')">
          <el-select
            v-model="dialog.form.protocolVersion"
            clearable
            :placeholder="t('ledger.field.autoDetect')"
          >
            <el-option v-for="v in PROTOCOL_VERSIONS" :key="v" :label="v" :value="v" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ledger.field.regionalStandard')">
          <el-select
            v-model="dialog.form.safetyDialect"
            clearable
            allow-create
            filterable
            :placeholder="t('ledger.model.dialectHint')"
          >
            <el-option v-for="d in SAFETY_DIALECTS" :key="d.value" :label="d.label" :value="d.value" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ledger.model.videoChannels')">
          <VideoChannelEditor v-model="dialog.form.videoChannelList" />
          <div class="form-hint">{{ t('ledger.model.channelsHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('ledger.model.sensorTemplate')">
          <el-select v-model="dialog.form.sensorTemplateId" clearable>
            <el-option v-for="tpl in templates" :key="tpl.id" :label="tpl.name" :value="tpl.id" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="dialog.form.remark" type="textarea" maxlength="255" />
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

<style scoped lang="scss">
.form-hint {
  width: 100%;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary);
}
</style>
