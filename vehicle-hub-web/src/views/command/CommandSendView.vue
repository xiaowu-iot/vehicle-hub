<script setup lang="ts">
import { ref, shallowRef } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { commandApi } from '@/api/command'
import type { Id } from '@/types/common'
import type { CommandType, CommandView } from '@/types/command'
import type { VehicleView } from '@/types/ledger'
import { commandMeta } from '@/utils/commands'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import CommandForm from '@/components/command/CommandForm.vue'
import CommandResult from '@/components/command/CommandResult.vue'

/**
 * 指令下发：选目标（多辆车或直接填终端号）→ 选指令填参数 → 下发。
 * 多个目标时逐个异步下发，结果在下方汇总，也可以去「指令记录」里看。
 */
const { t } = useI18n()
const targetMode = ref<'vehicle' | 'terminal'>('vehicle')
const vehicleIds = ref<Id[]>([])
const terminalIds = ref('')
const type = ref<CommandType>('QUERY_LOCATION')
const waitReply = ref(true)
const timeout = ref(10)
const sending = ref(false)
const formRef = ref<InstanceType<typeof CommandForm>>()
const results = shallowRef<{ target: string; record?: CommandView; error?: string }[]>([])
const plates = new Map<Id, string>()

function onVehicle(v: VehicleView | undefined) {
  if (v) plates.set(v.id, v.plateNo)
}

async function send() {
  const targets =
    targetMode.value === 'vehicle'
      ? vehicleIds.value.map((id) => ({ vehicleId: id, label: plates.get(id) ?? id }))
      : terminalIds.value
          .split(/[,，\s]+/) // i18n-ignore
          .filter(Boolean)
          .map((id) => ({ terminalId: id, label: id }))
  if (!targets.length) {
    ElMessage.warning(t('command.send.targetRequired'))
    return
  }
  let command
  try {
    command = await formRef.value!.build()
  } catch (e) {
    ElMessage.warning((e as Error).message)
    return
  }
  const meta = commandMeta(type.value)
  if (meta?.dangerous || targets.length > 1) {
    try {
      await ElMessageBox.confirm(
        t('command.send.confirm', { count: targets.length, name: meta?.label }),
        t('command.dialog.confirmTitle'),
        { type: 'warning' },
      )
    } catch {
      return
    }
  }
  sending.value = true
  results.value = []
  // 多个目标：异步下发，不逐个等应答
  const async = targets.length > 1 || !waitReply.value
  try {
    const settled = await Promise.allSettled(
      targets.map((target) =>
        commandApi.send({
          vehicleId: 'vehicleId' in target ? target.vehicleId : undefined,
          terminalId: 'terminalId' in target ? target.terminalId : undefined,
          command,
          async,
          timeoutSeconds: timeout.value,
        }),
      ),
    )
    results.value = settled.map((r, i) =>
      r.status === 'fulfilled'
        ? { target: targets[i]!.label, record: r.value }
        : { target: targets[i]!.label, error: (r.reason as Error).message },
    )
  } finally {
    sending.value = false
  }
}
</script>

<template>
  <div class="vh-page">
    <div class="send">
      <div class="vh-card send__form">
        <h3 class="vh-card__title">{{ t('command.send.targets') }}</h3>
        <el-form label-width="110px">
          <el-form-item :label="t('command.send.targetMode')">
            <el-radio-group v-model="targetMode">
              <el-radio-button value="vehicle">{{ t('command.send.byVehicle') }}</el-radio-button>
              <el-radio-button value="terminal">{{ t('command.send.byTerminal') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item v-if="targetMode === 'vehicle'" :label="t('command.send.vehicle')">
            <VehicleSelect v-model="vehicleIds" multiple style="width: 100%" @change="onVehicle" />
          </el-form-item>
          <el-form-item v-else :label="t('command.send.terminalId')">
            <el-input
              v-model="terminalIds"
              type="textarea"
              :rows="2"
              :placeholder="t('command.send.terminalIdsPlaceholder')"
            />
          </el-form-item>
          <el-form-item :label="t('command.send.waitReply')">
            <el-switch v-model="waitReply" />
            <span class="muted ml-6">{{ t('command.send.timeout') }}</span>
            <el-input-number v-model="timeout" :min="3" :max="120" size="small" class="ml-6" />
            <span class="muted ml-6">{{ t('command.send.timeoutHint') }}</span>
          </el-form-item>
        </el-form>
        <el-divider />
        <CommandForm ref="formRef" v-model:type="type" />
        <div class="send__actions">
          <el-button type="primary" :loading="sending" @click="send">
            <el-icon><Promotion /></el-icon>
            {{ t('command.dialog.send') }}
          </el-button>
        </div>
      </div>
      <div class="vh-card send__result">
        <h3 class="vh-card__title">
          {{ t('command.send.results') }}
          <router-link to="/commands" class="send__link">{{ t('command.send.history') }}</router-link>
        </h3>
        <el-empty v-if="!results.length" :description="t('command.send.emptyResults')" :image-size="64" />
        <div v-for="(r, i) in results" :key="i" class="send__item">
          <div class="send__target">{{ r.target }}</div>
          <CommandResult v-if="r.record" :record="r.record" />
          <el-alert v-else :title="r.error" type="error" :closable="false" />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.send {
  display: grid;
  grid-template-columns: minmax(520px, 1fr) minmax(420px, 1fr);
  gap: 12px;
  align-items: start;

  &__actions {
    display: flex;
    justify-content: flex-end;
  }

  &__link {
    font-size: 13px;
    font-weight: normal;
  }

  &__item {
    margin-bottom: 14px;
  }

  &__target {
    margin-bottom: 6px;
    font-weight: 600;
  }
}
</style>
