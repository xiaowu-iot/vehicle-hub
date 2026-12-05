<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { computed } from 'vue'
import type { VehicleRunStatus } from '@/types/monitor'

const { t } = useI18n()

const props = defineProps<{ status: VehicleRunStatus; alarming?: boolean }>()
const labels = computed<Record<VehicleRunStatus, string>>(() => ({
  DRIVING: t('ledger.widget.status.DRIVING'),
  PARKED: t('ledger.widget.status.PARKED'),
  OFFLINE: t('ledger.widget.status.OFFLINE'),
  NEVER: t('ledger.widget.status.NEVER'),
}))
const cls = computed(() => (props.alarming ? 'alarm' : props.status.toLowerCase()))
</script>

<template>
  <span class="vst">
    <span class="status-dot" :class="cls" />
    {{ alarming ? t('ledger.widget.alarm') : labels[status] }}
  </span>
</template>

<style scoped>
.vst {
  display: inline-flex;
  align-items: center;
  font-size: 12.5px;
  white-space: nowrap;
}
</style>
