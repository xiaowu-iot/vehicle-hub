<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { DEFAULT_VEHICLE_ICON, VEHICLE_ICONS, iconCode, vehicleSvg } from '@/components/map/vehicleIcons'
import { STATUS_COLORS } from '@/composables/useVehicleColors'

/** 车标选择：按分组平铺全部车型，点一下选中；值为车标编码，空表示默认图标 */
const { t } = useI18n()
const model = defineModel<string | null>({ default: null })

const groups = computed(() => {
  const map = new Map<string, typeof VEHICLE_ICONS>()
  for (const icon of VEHICLE_ICONS) {
    const list = map.get(icon.group) ?? []
    list.push(icon)
    map.set(icon.group, list)
  }
  return [...map.entries()]
})
const current = computed(() => iconCode(model.value))
// 生成的 SVG 不含用户输入，可以直接 v-html
const svgs = Object.fromEntries(
  VEHICLE_ICONS.map((i) => [i.code, vehicleSvg(i.code, STATUS_COLORS.driving, 36)]),
)

function pick(code: string) {
  model.value = code === DEFAULT_VEHICLE_ICON ? null : code
}
</script>

<template>
  <div class="picker">
    <div v-for="[group, icons] in groups" :key="group" class="picker__group">
      <div class="picker__title">{{ group }}</div>
      <div class="picker__grid">
        <button
          v-for="i in icons"
          :key="i.code"
          type="button"
          class="picker__item"
          :class="{ 'is-active': current === i.code }"
          :title="i.label"
          @click="pick(i.code)"
        >
          <!-- eslint-disable-next-line vue/no-v-html -->
          <span class="picker__icon" v-html="svgs[i.code]" />
          <span class="picker__label">{{ i.label }}</span>
          <span v-if="i.code === DEFAULT_VEHICLE_ICON" class="picker__badge">
            {{ t('ledger.widget.default') }}
          </span>
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.picker {
  display: flex;
  flex-direction: column;
  gap: 4px;
  width: 100%;
  // 弹出层放不下全部车型时在里面滚动，不撑出屏幕
  max-height: min(340px, 40vh);
  padding-right: 4px;
  overflow-y: auto;

  &__title {
    font-size: 12px;
    line-height: 20px;
    color: var(--el-text-color-secondary);
  }

  &__grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(72px, 1fr));
    gap: 6px;
  }

  &__item {
    position: relative;
    display: flex;
    flex-direction: column;
    gap: 1px;
    align-items: center;
    min-width: 0;
    padding: 4px 2px 3px;
    cursor: pointer;
    background: var(--el-fill-color-lighter);
    border: 1px solid transparent;
    border-radius: 6px;
    transition:
      border-color 0.15s,
      background 0.15s;

    &:hover {
      border-color: var(--el-color-primary-light-5);
    }

    &.is-active {
      background: var(--el-color-primary-light-9);
      border-color: var(--el-color-primary);
    }
  }

  &__icon {
    display: inline-flex;
    width: 32px;
    height: 32px;
  }

  &__label {
    max-width: 100%;
    overflow: hidden;
    text-overflow: ellipsis;
    font-size: 12px;
    line-height: 16px;
    color: var(--el-text-color-regular);
    white-space: nowrap;
  }

  &__badge {
    position: absolute;
    top: 2px;
    right: 2px;
    padding: 0 4px;
    font-size: 10px;
    line-height: 14px;
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
    border-radius: 3px;
  }
}
</style>
