<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { monitorApi } from '@/api/monitor'
import { useRealtimeStore } from '@/stores/realtime'
import { useOrgStore } from '@/stores/org'
import type { Id } from '@/types/common'
import type { QuickAction, VehicleDetail } from '@/types/monitor'
import { alarmBitNames, SAFETY_CATEGORIES, statusBitNames } from '@/utils/jt808'
import { formatRelative, formatSpeed, formatTime } from '@/utils/format'
import PlateTag from '@/components/common/PlateTag.vue'
import VehicleStatusTag from '@/components/common/VehicleStatusTag.vue'
import KeyValueGrid from './KeyValueGrid.vue'

/**
 * 单车详情：实时字段取实时数据中心（WebSocket 每秒更新），
 * 终端、传感器、32960、驾驶员这类慢变数据进面板时拉一次详情，之后每 15 秒刷新。
 */
const props = defineProps<{ vehicleId: Id }>()
const emit = defineEmits<{ action: [name: QuickAction]; close: [] }>()

const { t } = useI18n()
const realtime = useRealtimeStore()
const org = useOrgStore()
const detail = ref<VehicleDetail>()
const tab = ref('basic')
let timer: ReturnType<typeof setInterval> | undefined

// 实时数据是原地更新的，按版本号拷贝一份，模板才会跟着刷新
const live = computed(() => {
  void realtime.version
  const v = realtime.vehicles.get(props.vehicleId)
  return v ? { ...v } : detail.value?.status
})
const alarms = computed(() => alarmBitNames(live.value?.alarmFlags))
const statuses = computed(() => statusBitNames(live.value?.statusFlags))
const safety = computed(() => live.value?.lastSafetyAlarm)
const energy = computed(
  () => detail.value?.terminals.find((x) => x.energy && Object.keys(x.energy).length)?.energy,
)
const sensors = computed(() => {
  const merged: Record<string, unknown> = {}
  detail.value?.terminals.forEach((x) => Object.assign(merged, x.sensors ?? {}))
  return merged
})
const extras = computed(() => {
  const merged: Record<string, unknown> = {}
  detail.value?.terminals.forEach((x) => Object.assign(merged, x.extras ?? {}))
  return merged
})

async function load() {
  detail.value = await monitorApi.vehicle(props.vehicleId).catch(() => detail.value)
}

watch(
  () => props.vehicleId,
  () => {
    detail.value = undefined
    void load()
    clearInterval(timer)
    timer = setInterval(() => void load(), 15_000)
  },
  { immediate: true },
)

onBeforeUnmount(() => clearInterval(timer))
</script>

<template>
  <div class="detail">
    <div class="detail__head">
      <PlateTag :plate="live?.plateNo" :color="live?.plateColor" />
      <VehicleStatusTag v-if="live" :status="live.status" :alarming="live.alarming" />
      <span class="flex-1" />
      <el-button text size="small" @click="emit('close')">
        <el-icon><Close /></el-icon>
      </el-button>
    </div>

    <div class="detail__actions">
      <el-button v-permission="'command:send'" size="small" @click="emit('action', 'location')">
        {{ t('monitor.detail.locate') }}
      </el-button>
      <el-button v-permission="'command:send'" size="small" @click="emit('action', 'text')">
        {{ t('monitor.detail.sendText') }}
      </el-button>
      <el-button v-permission="'command:send'" size="small" @click="emit('action', 'photo')">
        {{ t('monitor.detail.photo') }}
      </el-button>
      <el-button v-permission="'video:live'" size="small" @click="emit('action', 'video')">
        {{ t('monitor.detail.video') }}
      </el-button>
      <el-button v-permission="'track:view'" size="small" @click="emit('action', 'track')">
        {{ t('track.title') }}
      </el-button>
      <el-button v-permission="'device:view'" size="small" @click="emit('action', 'raw')">
        {{ t('monitor.detail.rawMonitor') }}
      </el-button>
      <el-button v-permission="'command:send'" size="small" @click="emit('action', 'command')">
        {{ t('monitor.detail.moreCommands') }}
      </el-button>
      <el-button v-permission="'ai:use'" size="small" type="primary" plain @click="emit('action', 'ai')">
        <el-icon><MagicStick /></el-icon>
        {{ t('monitor.detail.aiDiagnose') }}
      </el-button>
    </div>

    <el-tabs v-model="tab" class="detail__tabs">
      <el-tab-pane :label="t('monitor.detail.tabStatus')" name="basic">
        <el-descriptions :column="2" size="small" border>
          <el-descriptions-item :label="t('monitor.detail.speed')">
            {{ formatSpeed(live?.speed) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('monitor.detail.heading')">
            {{ live?.direction ?? '—' }}°
          </el-descriptions-item>
          <el-descriptions-item label="ACC">
            <el-tag v-if="live?.accOn != null" :type="live.accOn ? 'success' : 'info'" size="small">
              {{ live.accOn ? t('common.state.on') : t('common.state.off') }}
            </el-tag>
            <span v-else>—</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('monitor.detail.altitude')">
            {{ live?.altitude ?? '—' }} m
          </el-descriptions-item>
          <el-descriptions-item :label="t('monitor.detail.mileage')">
            {{ live?.mileage ?? '—' }} km
          </el-descriptions-item>
          <el-descriptions-item :label="t('monitor.detail.driver')">
            {{ detail?.driver?.name ?? live?.driverName ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('monitor.detail.gpsTime')" :span="2">
            {{ formatTime(live?.gpsTime) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('monitor.detail.lngLat')" :span="2">
            <span class="mono">{{ live?.lng?.toFixed(6) ?? '—' }}, {{ live?.lat?.toFixed(6) ?? '—' }}</span>
            <span class="muted">(WGS84)</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('monitor.detail.lastActive')" :span="2">
            {{ formatRelative(live?.activeAt) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('common.label.org')" :span="2">
            {{ org.nameOf(live?.orgId) }}
          </el-descriptions-item>
          <el-descriptions-item label="VIN" :span="2">{{ detail?.vin ?? '—' }}</el-descriptions-item>
        </el-descriptions>
        <div class="detail__section">
          <div class="detail__label">{{ t('monitor.detail.alarmBits') }}</div>
          <el-tag v-for="a in alarms" :key="a" type="danger" size="small" class="tag">{{ a }}</el-tag>
          <span v-if="!alarms.length" class="muted">{{ t('monitor.detail.none') }}</span>
        </div>
        <div class="detail__section">
          <div class="detail__label">{{ t('monitor.detail.statusBits') }}</div>
          <el-tag v-for="s in statuses" :key="s" type="info" size="small" class="tag">{{ s }}</el-tag>
          <span v-if="!statuses.length" class="muted">{{ t('monitor.detail.none') }}</span>
        </div>
      </el-tab-pane>

      <el-tab-pane :label="t('monitor.detail.tabSafety')" name="safety">
        <template v-if="safety">
          <el-descriptions :column="2" size="small" border>
            <el-descriptions-item :label="t('monitor.detail.category')">
              {{ SAFETY_CATEGORIES[safety.category] ?? safety.category }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.detail.type')">
              {{ safety.typeName }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.detail.level')">
              {{ safety.level ? t('monitor.detail.levelN', { n: safety.level }) : '—' }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.detail.attachments')">
              {{ t('monitor.detail.attachmentCount', { n: safety.attachmentCount }) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.detail.dialect')">
              {{ safety.dialect ?? '—' }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('monitor.detail.time')">
              {{ formatTime(safety.occurredAt) }}
            </el-descriptions-item>
          </el-descriptions>
          <div class="detail__section">
            <KeyValueGrid :data="safety.details" />
          </div>
        </template>
        <el-empty v-else :description="t('monitor.detail.noSafety')" :image-size="56" />
      </el-tab-pane>

      <el-tab-pane :label="t('monitor.detail.tabSensor')" name="sensor">
        <KeyValueGrid :data="sensors" :empty="t('monitor.detail.sensorEmpty')" />
        <div class="detail__label detail__section">{{ t('monitor.detail.extras') }}</div>
        <KeyValueGrid :data="extras" />
      </el-tab-pane>

      <el-tab-pane :label="t('monitor.detail.tabEnergy')" name="energy">
        <KeyValueGrid :data="energy" :empty="t('monitor.detail.energyEmpty')" />
      </el-tab-pane>

      <el-tab-pane :label="t('monitor.detail.tabTerminal')" name="terminal">
        <div v-for="term in detail?.terminals ?? []" :key="term.terminalId" class="terminal">
          <div>
            <span class="status-dot" :class="term.online ? 'driving' : 'offline'" />
            <span class="mono">{{ term.terminalId }}</span>
            <el-tag size="small" class="tag">{{ term.protocol ?? '—' }}</el-tag>
          </div>
          <div class="muted">{{ term.remoteAddress ?? '—' }} · {{ formatRelative(term.activeAt) }}</div>
        </div>
        <el-empty
          v-if="!detail?.terminals.length"
          :description="t('monitor.detail.noTerminal')"
          :image-size="56"
        />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped lang="scss">
.detail {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 12px 14px;

  &__head {
    display: flex;
    gap: 8px;
    align-items: center;
  }

  &__actions {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    margin: 10px 0 2px;

    .el-button {
      margin: 0;
    }
  }

  &__tabs {
    flex: 1;
    min-height: 0;

    :deep(.el-tabs__content) {
      height: calc(100% - 55px);
      overflow: auto;
    }
  }

  &__section {
    margin-top: 10px;
  }

  &__label {
    margin-bottom: 6px;
    font-size: 12.5px;
    color: var(--el-text-color-secondary);
  }
}

.tag {
  margin: 0 4px 4px 0;
}

.terminal {
  padding: 8px 0;
  font-size: 13px;
  border-bottom: 1px dashed var(--vh-border);
}
</style>
