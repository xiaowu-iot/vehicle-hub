<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatServers, parseServers, type ServerAddress } from '@/utils/terminalParams'

/** 2019 版服务器地址：一行一个「地址 + 端口」，值是「host:port;host:port」 */
const props = defineProps<{ disabled?: boolean }>()
const model = defineModel<string | undefined>()
const { t } = useI18n()

const rows = ref<ServerAddress[]>([])

watch(
  model,
  (v) => {
    // 自己改出来的值不回灌，避免输入时光标跳动
    if ((v ?? '') !== formatServers(rows.value)) rows.value = parseServers(v)
    if (!rows.value.length) rows.value = [{ host: '', port: undefined }]
  },
  { immediate: true },
)

function sync() {
  model.value = formatServers(rows.value)
}

function add() {
  rows.value.push({ host: '', port: undefined })
}

function remove(i: number) {
  rows.value.splice(i, 1)
  if (!rows.value.length) add()
  sync()
}
</script>

<template>
  <div class="server-list">
    <div v-for="(row, i) in rows" :key="i" class="server-list__row">
      <el-input
        v-model="row.host"
        :disabled="props.disabled"
        :placeholder="
          model === undefined ? t('terminalOps.params.notRead') : t('terminalOps.params.hostPlaceholder')
        "
        class="server-list__host"
        @input="sync"
      />
      <span class="muted">:</span>
      <el-input-number
        v-model="row.port"
        :disabled="props.disabled"
        :min="1"
        :max="65535"
        :controls="false"
        :placeholder="t('terminalOps.params.portPlaceholder')"
        class="server-list__port"
        @change="sync"
      />
      <el-button link :disabled="props.disabled" @click="remove(i)">
        <el-icon><Delete /></el-icon>
      </el-button>
    </div>
    <el-button link type="primary" :disabled="props.disabled" @click="add">
      <el-icon><Plus /></el-icon>
      {{ t('terminalOps.params.addServer') }}
    </el-button>
  </div>
</template>

<style scoped lang="scss">
.server-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;

  &__row {
    display: flex;
    gap: 6px;
    align-items: center;
  }

  &__host {
    flex: 1;
  }

  &__port {
    width: 96px;
  }

  > .el-button {
    align-self: flex-start;
  }
}
</style>
