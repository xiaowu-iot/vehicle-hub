<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { ref } from 'vue'
import type { UploadFile } from 'element-plus'
import { ElMessage } from 'element-plus'
import { http } from '@/api/http'
import type { Id, ImportResult } from '@/types/common'
import OrgTreeSelect from './OrgTreeSelect.vue'

const { t } = useI18n()

/** 通用导入弹窗：选文件 → 选默认组织 → 上传 → 显示逐行结果 */
const props = defineProps<{ title: string; url: string; headers: string }>()
const emit = defineEmits<{ done: [] }>()
const visible = defineModel<boolean>({ default: false })

const file = ref<File>()
const orgId = ref<Id>()
const uploading = ref(false)
const result = ref<ImportResult>()

function onChange(f: UploadFile) {
  file.value = f.raw
  result.value = undefined
}

async function submit() {
  if (!file.value) {
    ElMessage.warning(t('ledger.import.chooseFirst'))
    return
  }
  uploading.value = true
  try {
    result.value = await http.upload<ImportResult>(props.url, file.value, { orgId: orgId.value })
    ElMessage.success(
      t('ledger.import.done', {
        created: result.value.created,
        updated: result.value.updated,
        failed: result.value.failed,
      }),
    )
    emit('done')
  } finally {
    uploading.value = false
  }
}

function onClosed() {
  file.value = undefined
  result.value = undefined
}
</script>

<template>
  <el-dialog v-model="visible" :title="title" width="560px" @closed="onClosed">
    <el-alert type="info" :closable="false" show-icon class="hint">
      <template #title>{{ t('ledger.import.hint', { headers }) }}</template>
    </el-alert>
    <el-form label-width="140px">
      <el-form-item :label="t('ledger.import.file')">
        <el-upload
          :auto-upload="false"
          :limit="1"
          accept=".xlsx,.csv"
          :show-file-list="true"
          :on-change="onChange"
        >
          <el-button>
            <el-icon><Upload /></el-icon>
            {{ t('ledger.import.chooseFile') }}
          </el-button>
        </el-upload>
      </el-form-item>
      <el-form-item :label="t('ledger.import.defaultOrg')">
        <OrgTreeSelect v-model="orgId" :placeholder="t('ledger.import.orgPlaceholder')" />
      </el-form-item>
    </el-form>
    <template v-if="result">
      <el-descriptions :column="4" border size="small">
        <el-descriptions-item :label="t('ledger.import.total')">{{ result.total }}</el-descriptions-item>
        <el-descriptions-item :label="t('ledger.import.created')">{{ result.created }}</el-descriptions-item>
        <el-descriptions-item :label="t('ledger.import.updated')">{{ result.updated }}</el-descriptions-item>
        <el-descriptions-item :label="t('ledger.import.failed')">{{ result.failed }}</el-descriptions-item>
      </el-descriptions>
      <el-table
        v-if="result.errors.length"
        :data="result.errors"
        size="small"
        max-height="240"
        class="errors"
      >
        <el-table-column prop="line" :label="t('ledger.import.line')" width="80" />
        <el-table-column prop="message" :label="t('ledger.import.reason')" />
      </el-table>
    </template>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.action.close') }}</el-button>
      <el-button type="primary" :loading="uploading" @click="submit">
        {{ t('ledger.import.start') }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.hint {
  margin-bottom: 14px;
}
.errors {
  margin-top: 10px;
}
</style>
