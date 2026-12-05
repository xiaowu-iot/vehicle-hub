<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import L from 'leaflet'
import { useI18n } from 'vue-i18n'
import type { FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { fenceApi } from '@/api/alarm'
import { useTable } from '@/composables/useTable'
import { useFormDialog } from '@/composables/useFormDialog'
import { confirmAction } from '@/composables/useConfirm'
import { usePermission } from '@/composables/usePermission'
import { useOrgStore } from '@/stores/org'
import type { Id } from '@/types/common'
import type { FenceDownloadResult, FenceForm, FenceShape, FenceView } from '@/types/alarm'
import BaseMap from '@/components/map/BaseMap.vue'
import type { MapContext } from '@/components/map/context'
import { DRAW_MODE, fenceToLayer, layerToGeometry, SHAPE_NAMES } from '@/components/map/fenceLayers'
import { loadGeoman } from '@/components/map/geoman'
import VehicleSelect from '@/components/common/VehicleSelect.vue'
import TablePager from '@/components/common/TablePager.vue'
import ScheduleEditor from '@/components/alarm/ScheduleEditor.vue'

/**
 * 电子围栏：左边列表、右边地图。新增时先在地图上画（圆、矩形、多边形、路线），画完填属性保存；
 * 编辑可以拖动顶点改形状。坐标在地图上是底图坐标系，保存前统一还原成 WGS84。
 */
const { t, locale } = useI18n()
const org = useOrgStore()
const { can } = usePermission()
const table = useTable(
  (q) => fenceApi.page(q),
  { keyword: '', shape: undefined as FenceShape | undefined },
  { pageSize: 50 },
)
const dialog = useFormDialog<FenceForm>({
  name: '',
  shape: 'POLYGON',
  points: [],
  coord: 'WGS84',
  radius: 0,
  width: 50,
  maxSpeed: 0,
  orgIds: [],
  vehicleIds: [],
  schedule: null,
  enabled: true,
  remark: '',
})
const rules = computed<FormRules>(() => ({
  name: [{ required: true, message: t('alarm.fence.nameRequired') }],
}))

let ctx: MapContext | undefined
const fenceGroup = L.featureGroup()
const layers = new Map<Id, L.Layer>()
/** 正在画 / 正在改的图层 */
let editing: L.Layer | null = null
const drawing = ref<FenceShape | null>(null)
const editingId = ref<Id | null>(null)
const selectedId = ref<Id | null>(null)
// 绘图插件加载完再建地图
const geomanReady = ref(false)
void loadGeoman().then(() => (geomanReady.value = true))

const download = reactive({
  visible: false,
  fence: null as FenceView | null,
  vehicleIds: [] as Id[],
  saving: false,
  remove: false,
})
const downloadResults = shallowRef<FenceDownloadResult[]>([])

function onMapReady(c: MapContext) {
  ctx = c
  fenceGroup.addTo(c.map)
  c.map.pm.setLang(locale.value === 'zh-CN' ? 'zh' : 'en')
  c.map.pm.setGlobalOptions({
    snappable: false,
    pathOptions: { color: '#f59e0b', weight: 2, fillOpacity: 0.15 },
  })
  c.map.on('pm:create', (e) => {
    editing = e.layer
    const shape = drawing.value!
    drawing.value = null
    const geo = layerToGeometry(c, shape, e.layer)
    dialog.open(null, { shape, ...geo, width: shape === 'ROUTE' ? 50 : 0 })
  })
  render()
}

/** 当前页的围栏全部画到地图上 */
function render() {
  if (!ctx) return
  fenceGroup.clearLayers()
  layers.clear()
  for (const f of table.rows) {
    if (!f.points.length) continue
    const layer = fenceToLayer(ctx, f)
    if (layer instanceof L.Path) layer.bindTooltip(f.name, { sticky: true }).on('click', () => select(f))
    fenceGroup.addLayer(layer)
    layers.set(f.id, layer)
  }
}

// 列表加载完重画
watch(() => table.rows, render)
// 切换语言：绘图控件提示跟着变
watch(locale, (l) => ctx?.map.pm.setLang(l === 'zh-CN' ? 'zh' : 'en'))

function select(f: FenceView) {
  selectedId.value = f.id
  const layer = layers.get(f.id)
  if (!ctx || !layer) return
  const bounds = layer instanceof L.Circle || layer instanceof L.Polyline ? layer.getBounds() : null
  if (bounds?.isValid()) ctx.map.fitBounds(bounds, { padding: [60, 60], maxZoom: 16 })
}

function startDraw(shape: FenceShape) {
  if (!ctx) return
  cancelEdit()
  drawing.value = shape
  ctx.map.pm.enableDraw(DRAW_MODE[shape], { finishOn: shape === 'ROUTE' ? 'dblclick' : undefined })
  ElMessage.info(
    shape === 'POLYGON' || shape === 'ROUTE' ? t('alarm.fence.drawHintPoly') : t('alarm.fence.drawHintDrag'),
  )
}

/** 编辑形状：打开顶点拖动，改好后点「保存形状」 */
function startEdit(f: FenceView) {
  cancelEdit()
  select(f)
  const layer = layers.get(f.id) as (L.Layer & { pm?: { enable: (o?: object) => void } }) | undefined
  layer?.pm?.enable({ allowSelfIntersection: false })
  editing = layer ?? null
  editingId.value = f.id
}

async function saveShape(f: FenceView) {
  if (!ctx || !editing) return
  const geo = layerToGeometry(ctx, f.shape, editing)
  await fenceApi.update(f.id, toForm(f, geo))
  ElMessage.success(t('alarm.fence.shapeSaved'))
  cancelEdit()
  void table.load()
}

function cancelEdit() {
  ctx?.map.pm.disableDraw()
  const layer = editing as (L.Layer & { pm?: { disable: () => void } }) | null
  layer?.pm?.disable()
  // 新画的、没保存的图层删掉
  if (editing && !editingId.value) editing.remove()
  editing = null
  editingId.value = null
  drawing.value = null
}

function toForm(f: FenceView, geo?: Pick<FenceForm, 'points' | 'radius'>): FenceForm {
  return {
    name: f.name,
    shape: f.shape,
    points: geo?.points ?? f.points,
    coord: 'WGS84',
    radius: geo?.radius ?? f.radius,
    width: f.width,
    maxSpeed: f.maxSpeed,
    orgIds: f.orgIds,
    vehicleIds: f.vehicleIds,
    schedule: f.schedule?.slots.length ? f.schedule : null,
    enabled: f.enabled,
    remark: f.remark ?? '',
  }
}

function editProps(f: FenceView) {
  dialog.open(f.id, toForm(f))
}

async function save() {
  const ok = await dialog.submit((form, id) => (id ? fenceApi.update(id, form) : fenceApi.create(form)))
  if (ok) {
    if (!dialog.editing && editing) {
      editing.remove()
      editing = null
    }
    void table.load()
  }
}

function onDialogClosed() {
  // 画完没保存就关了弹窗：去掉临时图层
  if (!dialog.editingId && editing && !editingId.value) {
    editing.remove()
    editing = null
  }
}

async function toggle(f: FenceView) {
  await fenceApi.setEnabled(f.id, !f.enabled)
  void table.load()
}

async function remove(f: FenceView) {
  if (
    await confirmAction(t('alarm.fence.confirmDelete', { name: f.name }), () => fenceApi.remove(f.id), {
      danger: true,
    })
  )
    void table.load()
}

function openDownload(f: FenceView, removeMode: boolean) {
  Object.assign(download, {
    visible: true,
    fence: f,
    vehicleIds: [...f.vehicleIds],
    saving: false,
    remove: removeMode,
  })
  downloadResults.value = []
}

async function doDownload() {
  if (!download.fence || !download.vehicleIds.length) {
    ElMessage.warning(t('alarm.fence.pickVehicle'))
    return
  }
  download.saving = true
  try {
    downloadResults.value = await (download.remove
      ? fenceApi.removeFromTerminals(download.fence.id, download.vehicleIds)
      : fenceApi.download(download.fence.id, download.vehicleIds))
    const failed = downloadResults.value.filter((r) => r.error).length
    ElMessage[failed ? 'warning' : 'success'](
      t('alarm.fence.downloaded', { ok: downloadResults.value.length - failed, fail: failed }),
    )
  } finally {
    download.saving = false
  }
}

/** 围栏卡片下方的绑定说明 */
function metaText(f: FenceView): string {
  const speed = f.maxSpeed ? t('alarm.fence.speedPrefix', { n: f.maxSpeed }) : ''
  if (!f.orgIds.length && !f.vehicleIds.length) return speed + t('alarm.fence.anyVehicle')
  const orgs = f.orgIds.map((id) => org.nameOf(id)).join(t('alarm.rule.fenceSep'))
  const vehicles = f.vehicleIds.length ? t('alarm.fence.boundVehicles', { n: f.vehicleIds.length }) : ''
  return speed + t('alarm.fence.bound', { orgs: orgs + vehicles })
}

onBeforeUnmount(() => {
  cancelEdit()
})
void org.load()
</script>

<template>
  <div class="fence">
    <aside class="fence__side">
      <el-form class="fence__query" @submit.prevent="table.search()">
        <el-input v-model="table.query.keyword" :placeholder="t('alarm.fence.namePh')" clearable size="small">
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-select
          v-model="table.query.shape"
          :placeholder="t('alarm.fence.shapePh')"
          clearable
          size="small"
          @change="table.search()"
        >
          <el-option v-for="(n, s) in SHAPE_NAMES" :key="s" :label="n" :value="s" />
        </el-select>
      </el-form>
      <div class="fence__draw">
        <span class="muted">{{ t('alarm.fence.addPrefix') }}</span>
        <el-button-group size="small">
          <el-button
            v-for="(n, s) in SHAPE_NAMES"
            :key="s"
            :type="drawing === s ? 'primary' : 'default'"
            @click="startDraw(s)"
          >
            {{ n }}
          </el-button>
        </el-button-group>
        <el-button v-if="drawing" size="small" text @click="cancelEdit">
          {{ t('common.action.cancel') }}
        </el-button>
      </div>
      <el-scrollbar v-loading="table.loading" class="fence__list">
        <div
          v-for="f in table.rows"
          :key="f.id"
          class="fence__item"
          :class="{ active: selectedId === f.id }"
          @click="select(f)"
        >
          <div class="fence__row">
            <el-tag size="small" :type="f.enabled ? 'primary' : 'info'">{{ SHAPE_NAMES[f.shape] }}</el-tag>
            <span class="ellipsis flex-1">{{ f.name }}</span>
            <el-switch :model-value="f.enabled" size="small" @click.stop @change="toggle(f)" />
          </div>
          <div class="muted fence__meta">
            {{ metaText(f) }}
          </div>
          <div class="fence__ops" @click.stop>
            <template v-if="editingId === f.id">
              <el-button link type="primary" size="small" @click="saveShape(f)">
                {{ t('alarm.fence.saveShape') }}
              </el-button>
              <el-button link size="small" @click="cancelEdit">{{ t('common.action.cancel') }}</el-button>
            </template>
            <template v-else>
              <el-button link type="primary" size="small" @click="editProps(f)">
                {{ t('alarm.fence.props') }}
              </el-button>
              <el-button link type="primary" size="small" @click="startEdit(f)">
                {{ t('alarm.fence.editShape') }}
              </el-button>
              <el-button
                v-if="can('command:send')"
                link
                type="primary"
                size="small"
                @click="openDownload(f, false)"
              >
                {{ t('alarm.fence.sendToTerminal') }}
              </el-button>
              <el-button v-if="can('command:send')" link size="small" @click="openDownload(f, true)">
                {{ t('alarm.fence.removeFromTerminal') }}
              </el-button>
              <el-button link type="danger" size="small" @click="remove(f)">
                {{ t('common.action.delete') }}
              </el-button>
            </template>
          </div>
        </div>
        <el-empty
          v-if="!table.rows.length && !table.loading"
          :description="t('alarm.fence.empty')"
          :image-size="56"
        />
      </el-scrollbar>
      <TablePager :table="table" :sizes="[50, 100, 200]" />
    </aside>
    <section v-loading="!geomanReady" class="fence__map">
      <BaseMap v-if="geomanReady" @ready="onMapReady" />
    </section>

    <el-dialog
      v-model="dialog.visible"
      :title="
        dialog.editing
          ? t('alarm.fence.propsTitle')
          : t('alarm.fence.addTitle', { shape: SHAPE_NAMES[dialog.form.shape] })
      "
      width="620px"
      @closed="onDialogClosed"
    >
      <el-form :ref="dialog.bindForm" :model="dialog.form" :rules="rules" label-width="100px">
        <el-form-item :label="t('common.label.name')" prop="name">
          <el-input v-model="dialog.form.name" maxlength="64" />
        </el-form-item>
        <el-form-item v-if="dialog.form.shape === 'CIRCLE'" :label="t('alarm.fence.radius')">
          <el-input-number v-model="dialog.form.radius" :min="10" :max="500000" />
        </el-form-item>
        <el-form-item v-if="dialog.form.shape === 'ROUTE'" :label="t('alarm.fence.width')">
          <el-input-number v-model="dialog.form.width" :min="1" :max="5000" />
        </el-form-item>
        <el-form-item :label="t('alarm.fence.speedLimit')">
          <el-input-number v-model="dialog.form.maxSpeed" :min="0" :max="300" />
          <span class="muted ml-6">{{ t('alarm.fence.speedLimitHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('alarm.fence.bindOrgs')">
          <el-tree-select
            v-model="dialog.form.orgIds"
            :data="org.tree"
            :props="{ label: 'name', children: 'children' }"
            node-key="id"
            multiple
            check-strictly
            show-checkbox
            default-expand-all
            :placeholder="t('alarm.fence.bindOrgsPh')"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item :label="t('alarm.fence.bindVehicles')">
          <VehicleSelect v-model="dialog.form.vehicleIds" multiple style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('alarm.fence.schedule')">
          <ScheduleEditor v-model="dialog.form.schedule" />
        </el-form-item>
        <el-form-item :label="t('common.label.enabled')">
          <el-switch v-model="dialog.form.enabled" />
        </el-form-item>
        <el-form-item :label="t('common.label.remark')">
          <el-input v-model="dialog.form.remark" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">{{ t('common.action.cancel') }}</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="save">
          {{ t('common.action.save') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="download.visible"
      :title="`${download.remove ? t('alarm.fence.removeTitle') : t('alarm.fence.sendTitle')} · ${download.fence?.name ?? ''}`"
      width="560px"
    >
      <p class="muted">{{ t('alarm.fence.downloadHint') }}</p>
      <VehicleSelect v-model="download.vehicleIds" multiple style="width: 100%" />
      <el-table
        v-if="downloadResults.length"
        :data="downloadResults"
        size="small"
        max-height="240"
        style="margin-top: 10px"
      >
        <el-table-column prop="vehicleId" :label="t('alarm.fence.vehicleId')" />
        <el-table-column :label="t('alarm.result.label')">
          <template #default="{ row }">
            {{ row.error ?? t('alarm.fence.sentResult', { id: row.commandId }) }}
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="download.visible = false">{{ t('common.action.close') }}</el-button>
        <el-button type="primary" :loading="download.saving" @click="doDownload">
          {{ t('alarm.fence.send') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.fence {
  display: flex;
  height: 100%;

  &__side {
    display: flex;
    flex: none;
    flex-direction: column;
    width: 340px;
    padding: 10px;
    background: var(--vh-panel-bg);
    border-right: 1px solid var(--vh-border);
  }

  &__query {
    display: flex;
    gap: 6px;

    .el-select {
      width: 110px;
    }
  }

  &__draw {
    display: flex;
    gap: 6px;
    align-items: center;
    margin: 10px 0;
    font-size: 12.5px;
  }

  &__list {
    flex: 1;
  }

  &__item {
    padding: 8px;
    margin-bottom: 6px;
    cursor: pointer;
    border: 1px solid var(--vh-border);
    border-radius: 4px;

    &.active {
      border-color: var(--el-color-primary);
      background: var(--el-color-primary-light-9);
    }
  }

  &__row {
    display: flex;
    gap: 6px;
    align-items: center;
  }

  &__meta {
    margin-top: 4px;
    font-size: 12px;
  }

  &__ops {
    margin-top: 4px;

    .el-button {
      margin-left: 0;
      margin-right: 8px;
    }
  }

  &__map {
    position: relative;
    flex: 1;
  }
}
</style>
