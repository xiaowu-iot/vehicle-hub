<script setup lang="ts">
import { defineComponent, markRaw, onBeforeUnmount, onMounted, type Component as VueComponent } from 'vue'
import { ElNotification } from 'element-plus'
import { useRouter } from 'vue-router'
import { t } from '@/locales'
import { useAppStore } from '@/stores/app'
import { useTabsStore } from '@/stores/tabs'
import { useAuthStore } from '@/stores/auth'
import { useRealtimeStore } from '@/stores/realtime'
import SideMenu from './components/SideMenu.vue'
import TopBar from './components/TopBar.vue'
import TabsBar from './components/TabsBar.vue'
import AiDrawer from '@/components/ai/AiDrawer.vue'

const app = useAppStore()
const tabs = useTabsStore()
const auth = useAuthStore()
const realtime = useRealtimeStore()

// 有监控权限就建立实时连接：顶栏状态、报警提醒、各页面共用这一条
const router = useRouter()
let lastNotice = 0
let offAlarm: (() => void) | undefined
onMounted(() => {
  if (!auth.can('monitor:view')) return
  realtime.connect()
  // 严重、紧急报警右下角提醒；报警多时 3 秒内只弹一次，避免刷屏
  offAlarm = realtime.on('alarm.raised', ({ data: { alarm } }) => {
    if (alarm.level < 3 || Date.now() - lastNotice < 3000) return
    lastNotice = Date.now()
    ElNotification({
      title: t('layout.alarmNotice', {
        level: t(alarm.level >= 4 ? 'dict.alarmLevel.4' : 'dict.alarmLevel.3'),
        target: alarm.device.plateNo ?? alarm.device.terminalId,
      }),
      message: alarm.typeName,
      type: alarm.level >= 4 ? 'error' : 'warning',
      position: 'bottom-right',
      onClick: () => {
        if (auth.can('alarm:view')) void router.push({ name: 'alarms' })
      },
    })
  })
})
onBeforeUnmount(() => offAlarm?.())

/**
 * keep-alive 按组件名缓存，而 `<script setup>` 组件名是文件名、和路由名对不上。
 * 给每个路由包一层以路由名命名的壳，关标签（从 cachedNames 里去掉）即销毁页面、释放地图和视频。
 */
const wrappers = new Map<string, VueComponent>()
function wrapperOf(name: string): VueComponent {
  let wrapper = wrappers.get(name)
  if (!wrapper) {
    wrapper = markRaw(
      defineComponent({
        name,
        setup:
          (_, { slots }) =>
          () =>
            slots.default?.(),
      }),
    )
    wrappers.set(name, wrapper)
  }
  return wrapper
}
</script>

<template>
  <div class="layout" :class="{ collapsed: app.collapsed }">
    <aside class="layout__aside">
      <SideMenu />
    </aside>
    <section class="layout__main">
      <TopBar />
      <TabsBar />
      <main class="layout__content">
        <router-view v-slot="{ Component, route }">
          <keep-alive :include="tabs.cachedNames">
            <component :is="wrapperOf(String(route.name))" :key="String(route.name)">
              <component :is="Component" />
            </component>
          </keep-alive>
        </router-view>
      </main>
    </section>
    <AiDrawer v-if="auth.can('ai:use')" />
  </div>
</template>

<style scoped lang="scss">
.layout {
  display: flex;
  height: 100%;
  overflow: hidden;

  &__aside {
    flex: none;
    width: var(--vh-sidebar-width);
    background: var(--vh-sidebar-bg);
    transition: width 0.2s ease;
  }

  &.collapsed &__aside {
    width: var(--vh-sidebar-collapsed);
  }

  &__main {
    display: flex;
    flex: 1;
    flex-direction: column;
    min-width: 0;
  }

  &__content {
    position: relative;
    flex: 1;
    min-height: 0;
    overflow: hidden;
  }
}
</style>
