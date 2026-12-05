<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { commandApi } from '@/api/command'
import type { Id } from '@/types/common'
import type { CommandType, CommandView } from '@/types/command'
import { commandMeta } from '@/utils/commands'
import CommandForm from './CommandForm.vue'
import CommandResult from './CommandResult.vue'

/** 对单台车下发指令的弹窗：实时监控的快捷操作、台账里的「下发指令」都用它 */
const props = defineProps<{
  vehicleId?: Id | null
  terminalId?: string | null
  title?: string
  types?: CommandType[]
}>()
const visible = defineModel<boolean>({ default: false })
const type = defineModel<CommandType>('type', { default: 'QUERY_LOCATION' })

const { t } = useI18n()
const formRef = ref<InstanceType<typeof CommandForm>>()
const sending = ref(false)
const result = ref<CommandView>()
const target = computed(() => props.title ?? props.terminalId ?? '')

watch(visible, (v) => {
  if (v) result.value = undefined
})

async function send() {
  let command
  try {
    command = await formRef.value!.build()
  } catch (e) {
    ElMessage.warning((e as Error).message)
    return
  }
  if (commandMeta(type.value)?.dangerous) {
    try {
      await ElMessageBox.confirm(
        t('command.dialog.confirm', { target: target.value, name: commandMeta(type.value)?.label }),
        t('command.dialog.confirmTitle'),
        { type: 'warning' },
      )
    } catch {
      return
    }
  }
  sending.value = true
  try {
    result.value = await commandApi.send({
      vehicleId: props.vehicleId ?? undefined,
      terminalId: props.vehicleId ? undefined : (props.terminalId ?? undefined),
      command,
    })
  } finally {
    sending.value = false
  }
}
</script>

<template>
  <el-dialog v-model="visible" :title="t('command.dialog.title', { target })" width="620px" append-to-body>
    <CommandForm ref="formRef" v-model:type="type" :types="types" />
    <CommandResult v-if="result" :record="result" />
    <template #footer>
      <el-button @click="visible = false">{{ t('common.action.close') }}</el-button>
      <el-button type="primary" :loading="sending" @click="send">{{ t('command.dialog.send') }}</el-button>
    </template>
  </el-dialog>
</template>
