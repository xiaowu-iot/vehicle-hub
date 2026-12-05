<script setup lang="ts">
import { onMounted, ref, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { aiApi } from '@/api/ai'
import type { PacketExplanation, PacketProtocol } from '@/types/ai'
import { useAiStore } from '@/stores/ai'
import AiDisabledAlert from '@/components/ai/AiDisabledAlert.vue'
import MarkdownText from '@/components/ai/MarkdownText.vue'
import PacketFieldTree from './PacketFieldTree.vue'

/**
 * 报文解读：贴一段十六进制报文，协议库先拆出字段树、标出可疑字段（版本、长度、校验、方言），
 * 再让模型解释含义。接新厂商设备看不懂报文时用。没配模型也能看字段树。
 */
const { t } = useI18n()
const ai = useAiStore()
const protocols = shallowRef<PacketProtocol[]>([])
const protocol = ref<string>()
const hex = ref('')
const explain = ref(true)
const loading = ref(false)
const result = shallowRef<PacketExplanation>()

async function run() {
  if (!hex.value.trim()) {
    ElMessage.warning(t('ai.packet.hexRequired'))
    return
  }
  loading.value = true
  try {
    result.value = await aiApi.explainPacket(
      hex.value,
      protocol.value,
      explain.value && !!ai.status?.chatReady,
    )
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  await ai.loadStatus()
  protocols.value = await aiApi.packetProtocols().catch(() => [])
})
</script>

<template>
  <div class="vh-page">
    <AiDisabledAlert />
    <div class="vh-card">
      <el-input
        v-model="hex"
        type="textarea"
        :rows="5"
        class="mono"
        :placeholder="t('ai.packet.hexPlaceholder')"
      />
      <div class="vh-query inspect__bar">
        <el-select
          v-model="protocol"
          :placeholder="t('ai.packet.protocolAuto')"
          clearable
          style="width: 220px"
        >
          <el-option v-for="p in protocols" :key="p.id" :label="`${p.name} (${p.standard})`" :value="p.id" />
        </el-select>
        <el-checkbox v-model="explain" :disabled="!ai.status?.chatReady">
          {{ t('ai.packet.explainByModel') }}
        </el-checkbox>
        <el-button type="primary" :loading="loading" @click="run">
          <el-icon><MagicStick /></el-icon>
          {{ t('ai.packet.run') }}
        </el-button>
      </div>
    </div>
    <template v-if="result">
      <div class="vh-card">
        <h3 class="vh-card__title">{{ result.protocolName }}</h3>
        <div v-if="result.candidates.length > 1" class="muted">
          {{ t('ai.packet.candidates') }}
          <span v-for="c in result.candidates" :key="c.id" class="ml-6">{{ c.name }} ({{ c.score }})</span>
        </div>
        <div v-for="(f, i) in result.frames" :key="i" class="frame">
          <div class="frame__head">
            <b>{{ t('ai.packet.frameN', { n: i + 1 }) }}</b>
            <span class="mono">{{ f.messageId }}</span>
            <span>{{ f.messageName }}</span>
            <el-tag v-if="f.direction" size="small">{{ f.direction }}</el-tag>
          </div>
          <el-alert
            v-for="p in f.problems"
            :key="p"
            :title="p"
            type="error"
            :closable="false"
            class="frame__alert"
          />
          <el-alert
            v-for="n in f.notes"
            :key="n"
            :title="n"
            type="info"
            :closable="false"
            class="frame__alert"
          />
          <PacketFieldTree :fields="f.fields" />
        </div>
      </div>
      <div v-if="result.explanation || result.modelError" class="vh-card">
        <h3 class="vh-card__title">{{ t('ai.packet.modelExplanation') }}</h3>
        <MarkdownText v-if="result.explanation" :text="result.explanation" />
        <el-alert v-else :title="result.modelError ?? ''" type="warning" :closable="false" />
      </div>
    </template>
  </div>
</template>

<style scoped lang="scss">
.inspect__bar {
  margin-top: 10px;
}

.frame {
  margin-top: 14px;

  &__head {
    display: flex;
    gap: 10px;
    align-items: center;
    margin-bottom: 6px;
  }

  &__alert {
    margin-bottom: 6px;
  }
}
</style>
