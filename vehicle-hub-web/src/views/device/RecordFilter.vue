<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { Id } from '@/types/common'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import { rangeShortcuts } from '@/utils/dates'

const { t } = useI18n()

/** 设备数据页共用的查询条件：车辆、终端号、时间范围 */
const vehicleId = defineModel<Id | undefined>('vehicleId')
const terminalId = defineModel<string | undefined>('terminalId')
const range = defineModel<[Date, Date] | null>('range')
const emit = defineEmits<{ search: []; reset: [] }>()
</script>

<template>
  <el-form class="vh-query" @submit.prevent="emit('search')">
    <el-form-item><VehicleSelect v-model="vehicleId" /></el-form-item>
    <el-form-item>
      <el-input v-model="terminalId" :placeholder="t('ledger.field.terminalNo')" clearable />
    </el-form-item>
    <el-form-item>
      <el-date-picker
        v-model="range"
        type="datetimerange"
        :shortcuts="rangeShortcuts"
        :start-placeholder="t('device.filter.start')"
        :end-placeholder="t('device.filter.end')"
        style="width: 340px"
      />
    </el-form-item>
    <slot />
    <el-button type="primary" native-type="submit">
      <el-icon><Search /></el-icon>
      {{ t('common.action.search') }}
    </el-button>
    <el-button @click="emit('reset')">{{ t('common.action.reset') }}</el-button>
  </el-form>
</template>
