<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { fetchBlob } from '@/api/http'

/**
 * 需要登录才能下载的图片：带令牌拉成 Blob 再显示（<img> 不能带 Authorization 头）。
 * 卸载或换图时释放 Object URL。
 */
const props = defineProps<{ src: string; alt?: string; fit?: 'cover' | 'contain' }>()
const url = ref<string>()
const failed = ref(false)
const previewList = ref<string[]>([])

async function load(src: string) {
  release()
  failed.value = false
  try {
    const { blob } = await fetchBlob(src)
    url.value = URL.createObjectURL(blob)
    previewList.value = [url.value]
  } catch {
    failed.value = true
  }
}

function release() {
  if (url.value) URL.revokeObjectURL(url.value)
  url.value = undefined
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
