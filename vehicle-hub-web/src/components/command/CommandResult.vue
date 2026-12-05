<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { CommandView } from '@/types/command'
import { COMMAND_STATUS } from '@/utils/commands'
import { formatTime, hex4 } from '@/utils/format'
import JsonBlock from '@/components/common/JsonBlock.vue'

const { t } = useI18n()
defineProps<{ record: CommandView }>()
</script>

<template>
  <el-descriptions :column="2" border size="small">
    <el-descriptions-item :label="t('command.result.command')">{{ record.commandName }}</el-descriptions-item>
    <el-descriptions-item :label="t('command.result.result')">
      <el-tag :type="COMMAND_STATUS[record.status].type" size="small">
        {{ COMMAND_STATUS[record.status].label }}
      </el-tag>
    </el-descriptions-item>
    <el-descriptions-item :label="t('command.result.terminal')">{{ record.terminalId }}</el-descriptions-item>
    <el-descriptions-item :label="t('command.result.replyMessage')">
      {{ hex4(record.replyMessageId) }}
    </el-descriptions-item>
    <el-descriptions-item :label="t('command.result.sentAt')">
      {{ formatTime(record.sentAt) }}
    </el-descriptions-item>
    <el-descriptions-item :label="t('command.result.repliedAt')">
      {{ formatTime(record.repliedAt) }}
    </el-descriptions-item>
    <el-descriptions-item v-if="record.error" :label="t('command.result.error')" :span="2">
      {{ record.error }}
    </el-descriptions-item>
    <el-descriptions-item v-if="record.replyBody" :label="t('command.result.replyBody')" :span="2">
      <JsonBlock :value="record.replyBody" max-height="260px" />
    </el-descriptions-item>
  </el-descriptions>
</template>
