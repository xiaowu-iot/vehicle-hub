<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { computed } from 'vue'
import { useNow } from '@/composables/useInterval'
import { formatCountdown } from '@/utils/format'

const { t } = useI18n()

/** 截止时间倒计时：剩 5 分钟内变红，过期显示「已超时」 */
const props = defineProps<{ deadline: string | null | undefined }>()
const now = useNow()
const remaining = computed(() => (props.deadline ? (Date.parse(props.deadline) - now.value) / 1000 : null))
</script>

<template>
  <span v-if="remaining == null" class="muted">—</span>
  <el-tag v-else-if="remaining <= 0" type="info" size="small">{{ t('ledger.widget.timeout') }}</el-tag>
  <el-tag v-else :type="remaining < 300 ? 'danger' : 'warning'" size="small" effect="dark" class="mono">
    {{ formatCountdown(remaining) }}
  </el-tag>
</template>
