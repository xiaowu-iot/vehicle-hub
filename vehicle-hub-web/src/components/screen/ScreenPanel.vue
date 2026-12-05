<script setup lang="ts">
/**
 * 大屏面板：带标题条和四角描边的容器。默认插槽是内容，extra 插槽放标题右侧的小控件。
 */
defineProps<{ title: string; subtitle?: string }>()
</script>

<template>
  <section class="sp">
    <i class="sp__corner sp__corner--tl" />
    <i class="sp__corner sp__corner--tr" />
    <i class="sp__corner sp__corner--bl" />
    <i class="sp__corner sp__corner--br" />
    <header class="sp__head">
      <span class="sp__mark" />
      <h3 class="sp__title">{{ title }}</h3>
      <span class="sp__chev">
        <i />
        <i />
        <i />
      </span>
      <span v-if="subtitle" class="sp__sub">{{ subtitle }}</span>
      <div class="sp__extra"><slot name="extra" /></div>
    </header>
    <div class="sp__body"><slot /></div>
  </section>
</template>

<style scoped lang="scss">
.sp {
  position: relative;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: linear-gradient(180deg, rgba(12, 32, 62, 0.82) 0%, rgba(8, 22, 44, 0.78) 100%);
  border: 1px solid rgba(64, 140, 230, 0.22);
  box-shadow: inset 0 0 24px rgba(30, 110, 220, 0.08);

  &__corner {
    position: absolute;
    width: 10px;
    height: 10px;
    border-color: #3aa0ff;
    border-style: solid;

    &--tl {
      top: -1px;
      left: -1px;
      border-width: 2px 0 0 2px;
    }

    &--tr {
      top: -1px;
      right: -1px;
      border-width: 2px 2px 0 0;
    }

    &--bl {
      bottom: -1px;
      left: -1px;
      border-width: 0 0 2px 2px;
    }

    &--br {
      right: -1px;
      bottom: -1px;
      border-width: 0 2px 2px 0;
    }
  }

  &__head {
    display: flex;
    flex: none;
    gap: 10px;
    align-items: center;
    height: 40px;
    padding: 0 14px;
    background: linear-gradient(90deg, rgba(36, 104, 200, 0.35) 0%, rgba(36, 104, 200, 0) 75%);
    position: relative;
    overflow: hidden;
    border-bottom: 1px solid rgba(64, 140, 230, 0.18);

    // 沿标题条底边跑动的光
    &::after {
      position: absolute;
      bottom: 0;
      left: 0;
      width: 120px;
      height: 1px;
      content: '';
      background: linear-gradient(90deg, transparent, #7dd3fc, transparent);
      animation: sp-run 4s linear infinite;
    }
  }

  &__chev {
    display: inline-flex;
    gap: 2px;

    i {
      width: 6px;
      height: 10px;
      background: #38bdf8;
      clip-path: polygon(0 0, 50% 0, 100% 50%, 50% 100%, 0 100%, 50% 50%);
      opacity: 0.2;
      animation: sp-chev 1.5s infinite;

      &:nth-child(2) {
        animation-delay: 0.2s;
      }

      &:nth-child(3) {
        animation-delay: 0.4s;
      }
    }
  }

  &__mark {
    width: 4px;
    height: 16px;
    background: linear-gradient(180deg, #5cc8ff, #2a7bf0);
    box-shadow: 0 0 8px rgba(92, 200, 255, 0.7);
  }

  &__title {
    margin: 0;
    font-size: 17px;
    font-weight: 600;
    letter-spacing: 1px;
    color: #eaf4ff;
  }

  &__sub {
    font-size: 12px;
    color: #6f93bb;
  }

  &__extra {
    display: flex;
    gap: 8px;
    align-items: center;
    margin-left: auto;
  }

  &__body {
    position: relative;
    flex: 1;
    min-height: 0;
    padding: 12px 14px;
  }
}

@keyframes sp-run {
  from {
    transform: translateX(-120px);
  }

  to {
    transform: translateX(450px);
  }
}

@keyframes sp-chev {
  0%,
  100% {
    opacity: 0.2;
  }

  50% {
    opacity: 1;
  }
}
</style>
