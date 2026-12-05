简体中文 | [English](README.en.md)

# vehicle-hub-web

vehicle-hub 的管理后台前端，前后端分离：开发时独立运行，发布时由后端 `-Pweb` 打进 jar（单个 jar 开箱即用）。

技术栈：Vite + Vue 3（`<script setup>`）+ TypeScript（strict）+ Element Plus + Pinia + Vue Router；地图 Leaflet（Canvas 车辆图层 + Supercluster 聚合，围栏绘制用 Geoman）；图表 ECharts（按需引入）；视频 mpegts.js。

## 开发

需要 Node.js 22.12+，依赖从官方源 registry.npmjs.org 安装。

```bash
npm install
npm run dev          # http://localhost:5173
```

开发服务器把 `/api`、`/media`、`/ws`、`/open`、`/mcp` 代理到 `http://localhost:8086`。后端地址不同时用环境变量覆盖：

```bash
VITE_BACKEND=http://192.168.1.10:8086 npm run dev
```

后端第一次启动会在日志里打印 admin 的随机密码；也可以启动时指定 `--vh.platform.security.bootstrap-admin-password=...`。

## 构建与检查

```bash
npm run lint         # ESLint + Prettier 检查
npm run type-check   # vue-tsc 类型检查
npm run build        # 类型检查 + 打包到 dist/
npm run preview      # 本地预览打包结果（同样走代理）
```

打进后端：先 `npm run build`，再在仓库根目录 `mvn -B install -DskipTests -Pweb`，`dist/` 会被复制到 jar 的 `static/`。

## 路由和部署路径

- 打包用相对 base（`./`），**所有页面都是一级路由**（`/monitor`、`/alarms`、`/push-targets`……），参数走查询串（`/track?vehicleId=...`）。
  这样当前地址去掉最后一段就是应用根，资源、接口、WebSocket 都基于它拼（`src/utils/url.ts`），
  挂在反向代理的子路径下（如 `/vh/`）也不用改代码。新增页面不要用多级路径。
- 路由是 history 模式，刷新页面由后端的单页回退返回 `index.html`。
- `/screen` 是全屏监控大屏（1920×1080 等比缩放），不在标签页里打开。

## 目录

```
src/
  api/            接口层，一个模块一个文件；http.ts 统一解包 {code,message,data}、401 自动刷新令牌（并发只刷新一次）
  types/          全部接口类型（ID 一律 string，见 utils/json.ts）
  stores/         Pinia：登录态与权限、标签页、主题、公共设置、组织树、实时数据中心、AI 状态
  router/         路由表和菜单（menu.ts，按权限点过滤）
  layouts/        后台框架：侧边菜单、顶栏、标签页（keep-alive 按路由名缓存）
  composables/    可复用逻辑：useTable（分页查询）、useFormDialog（新增 / 编辑弹窗）、useFlvPlayer、useTalk、
                  useTrackPlayer、useInterval、usePermission（含 v-permission 指令）……
  components/
    map/          BaseMap（底图、坐标换算上下文）、VehicleCanvasLayer（几千辆车的 Canvas 图层）、围栏图层
    video/        VideoCell（一路视频的完整生命周期：拉流、播放、切码流、关流）
    chart/        EChart（自适应尺寸、跟随明暗主题）
    command/      指令表单（字段随指令类型变化）、下发弹窗
    ai/           智能助手抽屉（SSE 流式）、待确认动作卡片、接入诊断、Markdown 渲染
    common/       车辆 / 组织选择、导入弹窗、带令牌的图片和视频、分页、倒计时……
  utils/          坐标转换（与后端 CoordinateSystem 一致）、808 位定义、格式化、WebSocket 重连、SSE、音频编解码
  views/<模块>/   页面
```

## 几个约定

- **坐标**：后端一律 WGS84。底图是高德时在前端转 GCJ-02（`utils/coord.ts`，算法与后端相同），天地图、OSM 不转；
  地图上取的点（画围栏）先还原成 WGS84 再提交。瓦片源在「系统设置」里改，读的是 `/api/v1/settings/public`。
- **ID**：后端超过 2^53 的 long 输出字符串、小的输出数字。解析响应时把 `id`、`xxxId`、`xxxIds` 统一成字符串（`utils/json.ts`）。
- **权限**：菜单按 `/api/v1/auth/me` 返回的权限点过滤；按钮用 `v-permission="'device:manage'"` 或 `can(...)`。超级管理员拥有全部权限。
- **实时数据**：一条 `/ws/realtime` 连接（`stores/realtime.ts`），车辆状态放在普通 Map 里按版本号通知，
  断线指数退避重连，重连后补拉一次快照。
- **资源释放**：地图、播放器、WebSocket、定时器都在组件卸载（或 keep-alive 隐藏）时释放；关闭标签页即销毁页面。
- **需要登录才能下载的文件**（附件图片、多媒体、导出）都带令牌拉成 Blob，不把令牌放进 URL。
- 模板里不要写带 `//` 的静态属性（如 `placeholder="tcp://..."`），vue-tsc 生成代码时会把它当注释开头导致类型检查错乱，改成绑定常量。
