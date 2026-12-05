<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import { useTabsStore } from '@/stores/tabs'
import { useRealtimeStore } from '@/stores/realtime'

const { t } = useI18n()
const app = useAppStore()
const auth = useAuthStore()
const tabs = useTabsStore()
const realtime = useRealtimeStore()
const router = useRouter()
const fullscreen = ref(false)

async function logout() {
  await ElMessageBox.confirm(t('layout.top.confirmLogout'), t('common.message.confirmTitle'), {
    type: 'warning',
  })
  realtime.disconnect()
  await auth.logout()
  tabs.reset()
  await router.replace({ name: 'login' })
}

function toggleFullscreen() {
  if (document.fullscreenElement) void document.exitFullscreen()
  else void document.documentElement.requestFullscreen()
  fullscreen.value = !document.fullscreenElement
}

function openScreen() {
  window.open(router.resolve({ name: 'screen' }).href, '_blank')
}
</script>

<template>
  <header class="top">
    <el-button
      text
      class="top__icon"
      :title="app.collapsed ? t('layout.top.expandMenu') : t('layout.top.collapseMenu')"
      @click="app.collapsed = !app.collapsed"
    >
      <el-icon :size="18">
        <Expand v-if="app.collapsed" />
        <Fold v-else />
      </el-icon>
    </el-button>
    <div class="top__org">
      <el-icon><OfficeBuilding /></el-icon>
      <span class="ellipsis">{{ auth.user?.orgName ?? '—' }}</span>
    </div>
    <div class="flex-1" />
    <el-tooltip v-if="auth.can('monitor:view')" :content="t('layout.top.realtimeStatus')" placement="bottom">
      <span class="top__ws" :class="realtime.status">
        <span class="status-dot" />
        {{ realtime.statusText }}
      </span>
    </el-tooltip>
    <el-button
      v-if="auth.can('ai:use')"
      text
      class="top__icon"
      :title="t('menu.group.ai')"
      @click="app.aiDrawerOpen = true"
    >
      <el-icon :size="18"><MagicStick /></el-icon>
    </el-button>
    <el-button
      v-if="auth.can('monitor:view')"
      text
      class="top__icon"
      :title="t('menu.screen')"
      @click="openScreen"
    >
      <el-icon :size="18"><Monitor /></el-icon>
    </el-button>
    <el-button
      text
      class="top__icon"
      :title="fullscreen ? t('layout.top.exitFullscreen') : t('layout.top.fullscreen')"
      @click="toggleFullscreen"
    >
      <el-icon :size="18"><FullScreen /></el-icon>
    </el-button>
    <LanguageSwitch class="top__icon" />
    <el-button
      text
      class="top__icon"
      :title="app.theme === 'dark' ? t('layout.top.toLight') : t('layout.top.toDark')"
      @click="app.toggleTheme()"
    >
      <el-icon :size="18">
        <Sunny v-if="app.theme === 'dark'" />
        <Moon v-else />
      </el-icon>
    </el-button>
    <el-dropdown trigger="click">
      <span class="top__user">
        <el-avatar :size="28">
          {{ (auth.user?.displayName || auth.user?.username || '?').slice(0, 1) }}
        </el-avatar>
        <span class="ellipsis">{{ auth.user?.displayName || auth.user?.username }}</span>
        <el-icon><ArrowDown /></el-icon>
      </span>
      <template #dropdown>
        <el-dropdown-menu>
          <el-dropdown-item @click="router.push({ name: 'profile' })">
            <el-icon><User /></el-icon>
            {{ t('menu.profile') }}
          </el-dropdown-item>
          <el-dropdown-item divided @click="logout">
            <el-icon><SwitchButton /></el-icon>
            {{ t('layout.top.logout') }}
          </el-dropdown-item>
        </el-dropdown-menu>
      </template>
    </el-dropdown>
  </header>
</template>

<style scoped lang="scss">
.top {
  display: flex;
  flex: none;
  gap: 4px;
  align-items: center;
  height: var(--vh-header-height);
  padding: 0 12px 0 6px;
  background: var(--vh-panel-bg);
  border-bottom: 1px solid var(--vh-border);

  &__icon {
    width: 36px;
    height: 36px;
    padding: 0;
    margin: 0 !important;
  }

  &__org {
    display: flex;
    gap: 6px;
    align-items: center;
    max-width: 280px;
    padding: 0 10px;
    color: var(--el-text-color-regular);
  }

  &__ws {
    display: inline-flex;
    align-items: center;
    margin-right: 6px;
    font-size: 12px;
    color: var(--el-text-color-secondary);

    &.open .status-dot {
      background: var(--vh-status-driving);
    }
    &.connecting .status-dot {
      background: #f59e0b;
    }
    &.closed .status-dot {
      background: var(--vh-status-offline);
    }
  }

  &__user {
    display: flex;
    gap: 8px;
    align-items: center;
    max-width: 180px;
    margin-left: 6px;
    cursor: pointer;
    outline: none;
  }
}
</style>
