<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { usePermission } from '@/composables/usePermission'
import LiveGrid from './LiveGrid.vue'
import PlaybackPanel from './PlaybackPanel.vue'

const { t } = useI18n()
const { can } = usePermission()
const tab = ref(can('video:live') ? 'live' : 'playback')
</script>

<template>
  <div class="video-page">
    <el-tabs v-model="tab" class="video-page__tabs">
      <el-tab-pane v-if="can('video:live')" :label="t('video.tabs.live')" name="live" lazy>
        <LiveGrid />
      </el-tab-pane>
      <el-tab-pane v-if="can('video:playback')" :label="t('video.tabs.playback')" name="playback" lazy>
        <PlaybackPanel />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped lang="scss">
.video-page {
  height: 100%;
  padding: 0 10px 10px;

  &__tabs {
    display: flex;
    flex-direction: column;
    height: 100%;

    :deep(.el-tabs__content) {
      flex: 1;
      min-height: 0;
    }

    :deep(.el-tab-pane) {
      height: 100%;
    }
  }
}
</style>
