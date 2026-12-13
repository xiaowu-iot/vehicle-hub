<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { fileObjectUrl } from '@/api/http'

/**
 * 需要登录才能下载的图片（<img> 不能带 Authorization 头）：对象存储时直接用预签名地址，
 * 本地存储时带令牌拉成 Blob 再显示。卸载或换图时释放 Object URL。
 */
const props = defineProps<{ src: string; alt?: string; fit?: 'cover' | 'contain' }>()
const url = ref<string>()
const failed = ref(false)
const previewList = ref<string[]>([])
let revoke = false

async function load(src: string) {
  release()
  failed.value = false
  try {
    const file = await fileObjectUrl(src)
    url.value = file.url
    revoke = file.revoke
    previewList.value = [url.value]
  } catch {
    failed.value = true
  }
}

function release() {
  if (url.value && revoke) URL.revokeObjectURL(url.value)
  url.value = undefined
  revoke = false
}

watch(
  () => props.src,
  (s) => void load(s),
  { immediate: true },
)
onBeforeUnmount(release)
</script>

<template>
  <el-image
    v-if="url"
    :src="url"
    :alt="alt"
    :fit="fit ?? 'cover'"
    :preview-src-list="previewList"
    preview-teleported
  />
  <div v-else class="auth-image__placeholder">
    <el-icon v-if="failed"><PictureFilled /></el-icon>
    <el-icon v-else class="is-loading"><Loading /></el-icon>
  </div>
</template>

<style scoped>
.auth-image__placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  min-height: 80px;
  color: var(--el-text-color-placeholder);
  background: var(--el-fill-color-light);
}
</style>
