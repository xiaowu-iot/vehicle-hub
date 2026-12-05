<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { onBeforeUnmount, ref } from 'vue'
import { fetchBlob } from '@/api/http'

const { t } = useI18n()

/** 需要登录才能下载的视频：点了再带令牌拉成 Blob 播放（附件视频一般几 MB，不预加载） */
const props = defineProps<{ src: string; name?: string }>()
const url = ref<string>()
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    const { blob } = await fetchBlob(props.src)
    url.value = URL.createObjectURL(blob)
  } finally {
    loading.value = false
  }
}

onBeforeUnmount(() => {
  if (url.value) URL.revokeObjectURL(url.value)
})
</script>

<template>
  <div class="auth-video">
    <video v-if="url" :src="url" controls autoplay />
    <el-button v-else :loading="loading" @click="load">
      <el-icon><VideoPlay /></el-icon>
      {{ t('ledger.widget.play', { name }) }}
    </el-button>
  </div>
</template>

<style scoped>
.auth-video video {
  width: 100%;
  max-height: 300px;
  background: #000;
}
</style>
