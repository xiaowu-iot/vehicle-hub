<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { videoForwardApi } from '@/api/videoForward'
import { settingApi } from '@/api/setting'
import {
  FORWARD_FORMATS,
  type ForwardCheck,
  type ForwardFormat,
  type ForwardSettingsView,
} from '@/types/videoForward'

/**
 * 视频转发设置。读 /video/forward/settings（合并了配置文件默认值，密钥只告诉有没有），
 * 保存走通用的系统设置接口，只发改动的项；还能测试 ZLMediaKit 连接、把回调配置写进 ZLMediaKit。
 */
const { t } = useI18n()

/** 输入框里的示例地址（写在模板属性里的 // 会被模板类型检查误当成注释，所以放这里） */
const EXAMPLES = {
  apiUrl: 'http://zlmediakit:80',
  hookBaseUrl: 'http://vehicle-hub:8086',
  httpBaseUrl: 'https://media.example.com',
  rtspBaseUrl: 'rtsp://media.example.com:554',
  rtmpBaseUrl: 'rtmp://media.example.com:1935',
}

/** 表单里的值都是字符串，和系统设置一一对应 */
const KEYS = {
  enabled: 'media.forward.enabled',
  apiUrl: 'media.forward.api-url',
  apiSecret: 'media.forward.api-secret',
  hookSecret: 'media.forward.hook-secret',
  hookAllowedIps: 'media.forward.hook-allowed-ips',
  hookBaseUrl: 'media.forward.hook-base-url',
  app: 'media.forward.app',
  pushUrl: 'media.forward.push-url',
  formats: 'media.forward.formats',
  httpBaseUrl: 'media.forward.http-base-url',
  rtspBaseUrl: 'media.forward.rtsp-base-url',
  rtmpBaseUrl: 'media.forward.rtmp-base-url',
  streamType: 'media.forward.stream-type',
  audio: 'media.forward.audio',
  graceSeconds: 'media.forward.grace-seconds',
  tokenTtlMinutes: 'media.forward.token-ttl-minutes',
} as const
type FormKey = keyof typeof KEYS
type Form = Record<FormKey, string>

const view = shallowRef<ForwardSettingsView>()
const loaded = ref<Form>()
const draft = reactive<Form>(emptyForm())
const formats = ref<ForwardFormat[]>([])
const loadingSettings = ref(false)
const saving = ref(false)
const testing = ref(false)
const applying = ref(false)
const checks = ref<ForwardCheck[]>([])
const testMessage = ref<{ ok: boolean; text: string }>()

function emptyForm(): Form {
  return Object.fromEntries(Object.keys(KEYS).map((k) => [k, ''])) as Form
}

function toForm(v: ForwardSettingsView): Form {
  return {
    enabled: String(v.enabled),
    apiUrl: v.apiUrl,
    apiSecret: '',
    hookSecret: '',
    hookAllowedIps: v.hookAllowedIps,
    hookBaseUrl: v.hookBaseUrl,
    app: v.app,
    pushUrl: v.pushUrl,
    formats: v.formats.join(','),
    httpBaseUrl: v.httpBaseUrl,
    rtspBaseUrl: v.rtspBaseUrl,
    rtmpBaseUrl: v.rtmpBaseUrl,
    streamType: v.streamType,
    audio: String(v.audio),
    graceSeconds: String(v.graceSeconds),
    tokenTtlMinutes: String(v.tokenTtlMinutes),
  }
}

async function loadSettings() {
  loadingSettings.value = true
  try {
    view.value = await videoForwardApi.settings()
    loaded.value = toForm(view.value)
    Object.assign(draft, loaded.value)
    formats.value = [...view.value.formats]
  } finally {
    loadingSettings.value = false
  }
}

watch(formats, (f) => (draft.formats = FORWARD_FORMATS.filter((x) => f.includes(x)).join(',')), {
  deep: true,
})

/** 改动的项；密钥只在填了新值时提交 */
const changes = computed(() => {
  const out: Record<string, string> = {}
  if (!loaded.value) return out
  for (const key of Object.keys(KEYS) as FormKey[]) {
    const value = draft[key].trim()
    const secret = key === 'apiSecret' || key === 'hookSecret'
    if (secret ? value !== '' : value !== loaded.value[key]) out[KEYS[key]] = value
  }
  return out
})
const dirty = computed(() => Object.keys(changes.value).length > 0)

async function save() {
  if (!dirty.value) {
    ElMessage.info(t('videoForward.settings.noChange'))
    return
  }
  saving.value = true
  try {
    await settingApi.update(changes.value)
    ElMessage.success(t('videoForward.settings.saved'))
    await loadSettings()
  } finally {
    saving.value = false
  }
}

function secretPlaceholder(set: boolean | undefined): string {
  return t(set ? 'videoForward.settings.secretSet' : 'videoForward.settings.secretUnset')
}

function generateSecret() {
  const bytes = new Uint8Array(24)
  crypto.getRandomValues(bytes)
  draft.hookSecret = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  ElMessage.info(t('videoForward.settings.generated'))
}

async function test() {
  testing.value = true
  testMessage.value = undefined
  try {
    const r = await videoForwardApi.test({
      apiUrl: draft.apiUrl.trim() || undefined,
      apiSecret: draft.apiSecret.trim() || undefined,
    })
    checks.value = r.checks
    testMessage.value = r.ok
      ? { ok: true, text: t('videoForward.settings.testOk', { id: r.mediaServerId ?? '-' }) }
      : { ok: false, text: r.message }
  } finally {
    testing.value = false
  }
}

async function applyHooks() {
  if (dirty.value) {
    ElMessage.warning(t('videoForward.settings.applyUnsaved'))
    return
  }
  try {
    await ElMessageBox.confirm(t('videoForward.settings.applyConfirm'), t('common.action.confirm'), {
      type: 'warning',
    })
  } catch {
    return
  }
  applying.value = true
  try {
    const r = await videoForwardApi.applyHooks()
    checks.value = r.checks
    ElMessage.success(t('videoForward.settings.applied', { n: r.changed }))
  } finally {
    applying.value = false
  }
}

const iniSnippet = computed(() => {
  const urls = view.value?.hookUrls ?? {}
  if (!Object.keys(urls).length) return ''
  const lines = ['[hook]', 'enable=1']
  for (const [key, url] of Object.entries(urls)) lines.push(`${key.replace(/^hook\./, '')}=${url}`)
  return lines.join('\n')
})

const readonly = computed(() => view.value != null && !view.value.runtimeSettings)

void loadSettings()
</script>

<template>
  <div v-loading="loadingSettings">
    <el-alert v-if="readonly" :title="t('videoForward.settings.readonly')" type="warning" :closable="false" />
    <el-form label-width="190px" class="forward-form" :disabled="readonly">
      <h4>{{ t('videoForward.settings.basic') }}</h4>
      <el-form-item :label="t('videoForward.settings.enabled')">
        <el-switch v-model="draft.enabled" active-value="true" inactive-value="false" />
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.apiUrl')">
        <el-input v-model="draft.apiUrl" maxlength="256" :placeholder="EXAMPLES.apiUrl" />
        <div class="muted">{{ t('videoForward.settings.apiUrlHint') }}</div>
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.apiSecret')">
        <el-input
          v-model="draft.apiSecret"
          type="password"
          show-password
          maxlength="128"
          autocomplete="new-password"
          :placeholder="secretPlaceholder(view?.apiSecretSet)"
        />
      </el-form-item>

      <h4>{{ t('videoForward.settings.hook') }}</h4>
      <el-form-item :label="t('videoForward.settings.hookSecret')">
        <el-input
          v-model="draft.hookSecret"
          maxlength="128"
          autocomplete="off"
          :placeholder="secretPlaceholder(view?.hookSecretSet)"
        >
          <template #append>
            <el-button @click="generateSecret">{{ t('videoForward.settings.generate') }}</el-button>
          </template>
        </el-input>
        <div class="muted">{{ t('videoForward.settings.hookSecretHint') }}</div>
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.hookBaseUrl')">
        <el-input v-model="draft.hookBaseUrl" maxlength="256" :placeholder="EXAMPLES.hookBaseUrl" />
        <div class="muted">{{ t('videoForward.settings.hookBaseUrlHint') }}</div>
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.hookAllowedIps')">
        <el-input v-model="draft.hookAllowedIps" maxlength="512" placeholder="172.16.0.0/12" />
        <div class="muted">{{ t('videoForward.settings.hookAllowedIpsHint') }}</div>
      </el-form-item>

      <h4>{{ t('videoForward.settings.stream') }}</h4>
      <el-form-item :label="t('videoForward.settings.app')">
        <el-input v-model="draft.app" maxlength="32" style="width: 200px" />
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.pushUrl')">
        <el-input v-model="draft.pushUrl" maxlength="256" />
        <div class="muted">
          {{ t('videoForward.settings.pushUrlHint', { app: '{app}', stream: '{stream}' }) }}
        </div>
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.streamType')">
        <el-radio-group v-model="draft.streamType">
          <el-radio value="SUB">{{ t('videoForward.settings.sub') }}</el-radio>
          <el-radio value="MAIN">{{ t('videoForward.settings.main') }}</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.audio')">
        <el-switch v-model="draft.audio" active-value="true" inactive-value="false" />
        <div class="muted">{{ t('videoForward.settings.audioHint') }}</div>
      </el-form-item>

      <h4>{{ t('videoForward.settings.public') }}</h4>
      <el-form-item :label="t('videoForward.settings.formats')">
        <el-checkbox-group v-model="formats">
          <el-checkbox v-for="f in FORWARD_FORMATS" :key="f" :value="f">{{ f }}</el-checkbox>
        </el-checkbox-group>
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.httpBaseUrl')">
        <el-input v-model="draft.httpBaseUrl" maxlength="256" :placeholder="EXAMPLES.httpBaseUrl" />
        <div class="muted">{{ t('videoForward.settings.httpBaseUrlHint') }}</div>
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.rtspBaseUrl')">
        <el-input v-model="draft.rtspBaseUrl" maxlength="256" :placeholder="EXAMPLES.rtspBaseUrl" />
        <div class="muted">{{ t('videoForward.settings.rtspBaseUrlHint') }}</div>
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.rtmpBaseUrl')">
        <el-input v-model="draft.rtmpBaseUrl" maxlength="256" :placeholder="EXAMPLES.rtmpBaseUrl" />
        <div class="muted">{{ t('videoForward.settings.rtmpBaseUrlHint') }}</div>
      </el-form-item>

      <h4>{{ t('videoForward.settings.lifecycle') }}</h4>
      <el-form-item :label="t('videoForward.settings.graceSeconds')">
        <el-input v-model="draft.graceSeconds" maxlength="4" style="width: 120px" />
        <div class="muted">{{ t('videoForward.settings.graceHint') }}</div>
      </el-form-item>
      <el-form-item :label="t('videoForward.settings.tokenTtl')">
        <el-input v-model="draft.tokenTtlMinutes" maxlength="5" style="width: 120px" />
      </el-form-item>
      <p class="muted">{{ t('videoForward.settings.resetHint') }}</p>
    </el-form>

    <div class="forward-actions">
      <el-button type="primary" :loading="saving" :disabled="readonly" @click="save">
        {{ t('videoForward.settings.save') }}
      </el-button>
      <el-button :loading="testing" @click="test">{{ t('videoForward.settings.test') }}</el-button>
      <el-button :loading="applying" :disabled="readonly" @click="applyHooks">
        {{ t('videoForward.settings.apply') }}
      </el-button>
    </div>
    <el-alert
      v-if="testMessage"
      :title="testMessage.text"
      :type="testMessage.ok ? 'success' : 'error'"
      :closable="false"
    />

    <template v-if="checks.length">
      <h4>{{ t('videoForward.settings.checks') }}</h4>
      <el-table :data="checks" size="small">
        <el-table-column width="50">
          <template #default="{ row }">
            <el-icon
              :color="
                row.ok
                  ? 'var(--el-color-success)'
                  : row.required
                    ? 'var(--el-color-danger)'
                    : 'var(--el-color-warning)'
              "
            >
              <CircleCheck v-if="row.ok" />
              <Warning v-else />
            </el-icon>
          </template>
        </el-table-column>
        <el-table-column :label="t('videoForward.settings.checkKey')" min-width="190">
          <template #default="{ row }">
            <span class="mono">{{ row.key }}</span>
            <el-tag v-if="!row.required" size="small" type="info" class="forward-tag">
              {{ t('videoForward.settings.optional') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('videoForward.settings.checkValue')" min-width="220">
          <template #default="{ row }">
            <span class="mono forward-url">{{ row.value || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('videoForward.settings.checkHint')" min-width="260">
          <template #default="{ row }">
            <span v-if="!row.ok" class="forward-url">{{ row.hint }}</span>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <h4>{{ t('videoForward.settings.iniTitle') }}</h4>
    <pre v-if="iniSnippet" class="mono forward-ini">{{ iniSnippet }}</pre>
    <p v-else class="muted">{{ t('videoForward.settings.iniEmpty') }}</p>
  </div>
</template>

<style scoped>
.forward-form {
  max-width: 820px;
}

.forward-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 12px 0;
}

.forward-url {
  word-break: break-all;
}

.forward-tag {
  margin-left: 6px;
}

.forward-ini {
  padding: 12px;
  overflow-x: auto;
  background: var(--el-fill-color-light);
  border-radius: 4px;
}
</style>
