<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { gbDeviceApi, gbVideoApi } from '@/api/gb28181'
import { settingApi } from '@/api/setting'
import type { GbMediaSettings, GbServerStatus } from '@/types/gb28181'

/**
 * 国标接入设置：SIP 服务（编码、域、地址、端口、默认密码、自动接入、摘要算法、位置订阅）和点播（设备推流地址、推流方式）。
 * 读的是接入、媒体模块合并配置文件后的生效值；保存走通用的系统设置接口，只发改动的项，空值表示恢复配置文件的值。
 * ZLMediaKit 的连接（接口地址、密钥、回调）和视频转发共用，在「视频转发」页面设置。
 */
const { t } = useI18n()

const KEYS = {
  serverId: 'gb28181.server-id',
  domain: 'gb28181.domain',
  host: 'gb28181.host',
  port: 'gb28181.port',
  defaultPassword: 'gb28181.default-password',
  autoRegister: 'gb28181.auto-register',
  authAlgorithm: 'gb28181.auth-algorithm',
  positionInterval: 'gb28181.position-interval',
  mediaIp: 'gb28181.media-ip',
  streamTransport: 'gb28181.stream-transport',
} as const
type FormKey = keyof typeof KEYS
type Form = Record<FormKey, string>

const server = shallowRef<GbServerStatus | null>(null)
const media = shallowRef<GbMediaSettings | null>(null)
const loaded = ref<Form>()
const draft = reactive<Form>(Object.fromEntries(Object.keys(KEYS).map((k) => [k, ''])) as Form)
const loading = ref(false)
const saving = ref(false)

async function load() {
  loading.value = true
  try {
    const [s, m] = await Promise.all([
      gbDeviceApi.server().catch(() => null),
      gbVideoApi.settings().catch(() => null),
    ])
    server.value = s
    media.value = m
    loaded.value = {
      serverId: s?.serverId ?? '',
      domain: s?.domain ?? '',
      host: s?.host ?? '',
      port: s ? String(s.port || '') : '',
      defaultPassword: '',
      autoRegister: s ? String(s.autoRegister) : '',
      authAlgorithm: s?.authAlgorithm ?? '',
      positionInterval: s ? String(s.positionInterval) : '',
      mediaIp: m?.mediaIp ?? '',
      streamTransport: m?.streamTransport ?? '',
    }
    Object.assign(draft, loaded.value)
  } finally {
    loading.value = false
  }
}

/** 改动的项；密码只在填了新值时提交 */
const changes = computed(() => {
  const out: Record<string, string> = {}
  if (!loaded.value) return out
  for (const key of Object.keys(KEYS) as FormKey[]) {
    const value = draft[key].trim()
    if (key === 'defaultPassword' ? value !== '' : value !== loaded.value[key]) out[KEYS[key]] = value
  }
  return out
})

const restartKeys: FormKey[] = ['serverId', 'domain', 'host', 'port']
const needsRestart = computed(
  () => server.value?.restartRequired || restartKeys.some((k) => KEYS[k] in changes.value),
)

async function save() {
  if (!Object.keys(changes.value).length) {
    ElMessage.info(t('gb28181.settings.noChange'))
    return
  }
  if (draft.serverId && !/^\d{20}$/.test(draft.serverId.trim())) {
    ElMessage.warning(t('gb28181.settings.serverIdInvalid'))
    return
  }
  if (draft.domain && !/^\d{10}$/.test(draft.domain.trim())) {
    ElMessage.warning(t('gb28181.settings.domainInvalid'))
    return
  }
  saving.value = true
  try {
    await settingApi.update(changes.value)
    ElMessage.success(t('common.message.saved'))
    await load()
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<template>
  <div v-loading="loading" class="vh-page gb-settings">
    <el-alert v-if="!server" type="warning" :closable="false" :title="t('gb28181.settings.noAccess')" />
    <el-alert
      v-else-if="needsRestart"
      type="warning"
      :closable="false"
      :title="t('gb28181.settings.restartRequired')"
    />

    <div class="vh-card">
      <div class="gb-settings__head">
        <h3>{{ t('gb28181.settings.sipTitle') }}</h3>
        <template v-if="server">
          <el-tag :type="server.running ? 'success' : 'danger'" size="small">
            {{ server.running ? t('gb28181.server.running') : t('gb28181.server.stopped') }}
          </el-tag>
          <span class="muted">
            {{
              t('gb28181.settings.listening', {
                port: server.port || '—',
                transports: [server.udp && 'UDP', server.tcp && 'TCP'].filter(Boolean).join(' + '),
                online: server.onlineDevices,
              })
            }}
          </span>
        </template>
      </div>
      <el-form label-width="170px" class="gb-settings__form" :disabled="!server">
        <el-form-item :label="t('gb28181.server.serverId')">
          <el-input v-model="draft.serverId" maxlength="20" class="mono" />
          <div class="form-hint">{{ t('gb28181.settings.serverIdHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('gb28181.server.domain')">
          <el-input v-model="draft.domain" maxlength="10" class="mono" />
          <div class="form-hint">{{ t('gb28181.settings.domainHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('gb28181.settings.host')">
          <el-input v-model="draft.host" maxlength="253" />
          <div class="form-hint">{{ t('gb28181.settings.hostHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('gb28181.settings.port')">
          <el-input v-model="draft.port" maxlength="5" class="short" />
          <div class="form-hint">{{ t('gb28181.settings.portHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('gb28181.settings.defaultPassword')">
          <el-input
            v-model="draft.defaultPassword"
            type="password"
            show-password
            maxlength="64"
            autocomplete="new-password"
            :placeholder="
              server?.defaultPasswordSet
                ? t('gb28181.settings.passwordKeep')
                : t('gb28181.settings.passwordNone')
            "
          />
          <div class="form-hint">{{ t('gb28181.settings.defaultPasswordHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('gb28181.settings.autoRegister')">
          <el-switch
            :model-value="draft.autoRegister === 'true'"
            @update:model-value="(v: string | number | boolean) => (draft.autoRegister = String(v))"
          />
          <div class="form-hint">{{ t('gb28181.settings.autoRegisterHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('gb28181.settings.authAlgorithm')">
          <el-radio-group v-model="draft.authAlgorithm">
            <el-radio-button value="MD5">MD5</el-radio-button>
            <el-radio-button value="SHA-256">SHA-256</el-radio-button>
          </el-radio-group>
          <div class="form-hint">{{ t('gb28181.settings.authAlgorithmHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('gb28181.settings.positionInterval')">
          <el-input v-model="draft.positionInterval" maxlength="4" class="short">
            <template #append>{{ t('gb28181.settings.seconds') }}</template>
          </el-input>
          <div class="form-hint">{{ t('gb28181.settings.positionIntervalHint') }}</div>
        </el-form-item>
      </el-form>
    </div>

    <div class="vh-card">
      <div class="gb-settings__head">
        <h3>{{ t('gb28181.settings.mediaTitle') }}</h3>
        <template v-if="media">
          <el-tag :type="media.zlmReady ? 'success' : 'warning'" size="small">
            {{ media.zlmReady ? t('gb28181.settings.zlmReady') : t('gb28181.settings.zlmNotReady') }}
          </el-tag>
          <router-link v-if="!media.zlmReady" to="/video-forward" class="gb-settings__link">
            {{ t('gb28181.settings.goForward') }}
          </router-link>
        </template>
      </div>
      <el-alert v-if="!media" type="warning" :closable="false" :title="t('gb28181.settings.noMedia')" />
      <el-form label-width="170px" class="gb-settings__form" :disabled="!media">
        <el-form-item :label="t('gb28181.settings.mediaIp')">
          <el-input v-model="draft.mediaIp" maxlength="253" />
          <div class="form-hint">{{ t('gb28181.settings.mediaIpHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('gb28181.settings.streamTransport')">
          <el-radio-group v-model="draft.streamTransport">
            <el-radio-button value="UDP">UDP</el-radio-button>
            <el-radio-button value="TCP_PASSIVE">{{ t('gb28181.settings.tcpPassive') }}</el-radio-button>
          </el-radio-group>
          <div class="form-hint">{{ t('gb28181.settings.streamTransportHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('gb28181.settings.ports')">
          <div class="form-hint">{{ t('gb28181.settings.portsHint') }}</div>
        </el-form-item>
      </el-form>
    </div>

    <div class="gb-settings__actions">
      <el-button type="primary" :loading="saving" :disabled="!server && !media" @click="save">
        {{ t('common.action.save') }}
      </el-button>
      <el-button @click="load">{{ t('common.action.refresh') }}</el-button>
    </div>
  </div>
</template>

<style scoped lang="scss">
.gb-settings {
  display: flex;
  flex-direction: column;
  gap: 10px;

  &__head {
    display: flex;
    gap: 10px;
    align-items: center;
    margin-bottom: 12px;

    h3 {
      margin: 0;
      font-size: 15px;
    }
  }

  &__form {
    max-width: 820px;

    .short {
      width: 200px;
    }
  }

  &__link {
    font-size: 13px;
    color: var(--el-color-primary);
  }

  &__actions {
    display: flex;
    gap: 8px;
  }
}

.form-hint {
  width: 100%;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary);
}
</style>
