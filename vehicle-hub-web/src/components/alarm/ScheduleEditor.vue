<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { Schedule, ScheduleSlot } from '@/types/alarm'

/** 生效时段编辑：不加时段表示一直生效；每段可以选星期几和时间范围 */
const model = defineModel<Schedule | null>({ default: null })
const { t } = useI18n()
const WEEK = [1, 2, 3, 4, 5, 6, 7]

const slots = computed(() => model.value?.slots ?? [])

function update(next: ScheduleSlot[]) {
  model.value = next.length ? { slots: next } : null
}

function add() {
  update([...slots.value, { days: [1, 2, 3, 4, 5], from: '08:00', to: '18:00' }])
}

function remove(i: number) {
  update(slots.value.filter((_, idx) => idx !== i))
}

function patch(i: number, change: Partial<ScheduleSlot>) {
  update(slots.value.map((s, idx) => (idx === i ? { ...s, ...change } : s)))
}
</script>

<template>
  <div class="schedule">
    <div v-if="!slots.length" class="muted">{{ t('alarm.schedule.allDay') }}</div>
    <div v-for="(s, i) in slots" :key="i" class="schedule__slot">
      <el-checkbox-group
        :model-value="s.days"
        size="small"
        @update:model-value="(v: (string | number)[]) => patch(i, { days: v.map(Number) })"
      >
        <el-checkbox-button v-for="d in WEEK" :key="d" :value="d">
          {{ t(`alarm.schedule.week.${d}`) }}
        </el-checkbox-button>
      </el-checkbox-group>
      <el-time-select
        :model-value="s.from ?? ''"
        start="00:00"
        end="23:30"
        step="00:30"
        size="small"
        :placeholder="t('alarm.schedule.start')"
        style="width: 100px"
        @update:model-value="(v: string) => patch(i, { from: v || null })"
      />
      <span class="muted">{{ t('alarm.schedule.to') }}</span>
      <el-time-select
        :model-value="s.to ?? ''"
        start="00:30"
        end="24:00"
        step="00:30"
        size="small"
        :placeholder="t('alarm.schedule.end')"
        style="width: 100px"
        @update:model-value="(v: string) => patch(i, { to: v || null })"
      />
      <el-button link type="danger" @click="remove(i)">
        <el-icon><Delete /></el-icon>
      </el-button>
    </div>
    <el-button text type="primary" size="small" @click="add">
      <el-icon><Plus /></el-icon>
      {{ t('alarm.schedule.add') }}
    </el-button>
  </div>
</template>

<style scoped>
.schedule {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;
}

.schedule__slot {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}
</style>
