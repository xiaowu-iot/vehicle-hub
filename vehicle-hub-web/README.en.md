[简体中文](README.md) | English

# vehicle-hub-web

The admin console frontend of vehicle-hub. Frontend and backend are separate: it runs standalone during development, and for release the backend packages it into the jar with `-Pweb` (a single jar that works out of the box).

Tech stack: Vite + Vue 3 (`<script setup>`) + TypeScript (strict) + Element Plus + Pinia + Vue Router; maps with Leaflet (Canvas vehicle layer + Supercluster clustering, Geoman for drawing geofences); charts with ECharts (imported on demand); video with mpegts.js.

## Development

Requires Node.js 22.12+, with dependencies installed from the official registry registry.npmjs.org.

```bash
npm install
npm run dev          # http://localhost:5173
```

The dev server proxies `/api`, `/media`, `/ws`, `/open` and `/mcp` to `http://localhost:8086`. If your backend is elsewhere, override it with an environment variable:

```bash
VITE_BACKEND=http://192.168.1.10:8086 npm run dev
```

On its first start the backend prints a random admin password in its log; you can also set one at startup with `--vh.platform.security.bootstrap-admin-password=...`.

## Build and Checks

```bash
npm run lint         # ESLint + Prettier check
npm run type-check   # vue-tsc type check
npm run build        # type check + bundle into dist/
npm run preview      # preview the bundle locally (also through the proxy)
```

To package it into the backend: run `npm run build` first, then `mvn -B install -DskipTests -Pweb` at the repository root; `dist/` is copied into the jar's `static/`.

## Routing and Deployment Path

- The bundle uses a relative base (`./`), and **every page is a top-level route** (`/monitor`, `/alarms`, `/push-targets`, ...), with parameters passed in the query string (`/track?vehicleId=...`). This way, dropping the last segment of the current address gives the application root, and assets, APIs and WebSocket addresses are all built from it (`src/utils/url.ts`), so mounting under a reverse-proxy sub-path (such as `/vh/`) needs no code changes. Do not use multi-level paths for new pages.
- Routing uses history mode; on refresh, the backend's single-page fallback returns `index.html`.
- `/screen` is the full-screen monitoring dashboard (big screen; 1920×1080 scaled proportionally) and is not opened in a tab.

## Directory Layout

```
src/
  api/            API layer, one file per module; http.ts unwraps {code,message,data} uniformly and auto-refreshes the token on 401 (once for concurrent requests)
  types/          all API types (IDs are always string, see utils/json.ts)
  stores/         Pinia: login state and permissions, tabs, theme, public settings, organization tree, realtime data hub, AI state
  router/         route table and menu (menu.ts, filtered by permissions)
  layouts/        console shell: side menu, top bar, tabs (keep-alive cached by route name)
  composables/    reusable logic: useTable (paged queries), useFormDialog (create / edit dialogs), useFlvPlayer, useTalk,
                  useTrackPlayer, useInterval, usePermission (including the v-permission directive)...
  components/
    map/          BaseMap (base map, coordinate conversion context), VehicleCanvasLayer (Canvas layer for thousands of vehicles), geofence layers
    video/        VideoCell (full lifecycle of one video stream: pull, play, switch stream, close)
    chart/        EChart (auto-sizing, follows the light/dark theme)
    command/      command forms (fields vary with command type), dispatch dialog
    ai/           assistant drawer (SSE streaming), pending-action cards, access diagnosis, Markdown rendering
    common/       vehicle / organization pickers, import dialog, token-aware images and video, pagination, countdown...
  utils/          coordinate conversion (consistent with the backend CoordinateSystem), 808 bit definitions, formatting, WebSocket reconnect, SSE, audio codecs
  views/<module>/ pages
```

## Conventions

- **Coordinates**: the backend always uses WGS84. When the base map is AMap, the frontend converts to GCJ-02 (`utils/coord.ts`, same algorithm as the backend); Tianditu and OSM are not converted. Points picked on the map (for drawing geofences) are converted back to WGS84 before submission. The tile source is changed in "System Settings" and read from `/api/v1/settings/public`.
- **IDs**: the backend outputs a long above 2^53 as a string and smaller ones as numbers. When parsing responses, `id`, `xxxId` and `xxxIds` are normalized to strings (`utils/json.ts`).
- **Permissions**: the menu is filtered by the permissions returned from `/api/v1/auth/me`; buttons use `v-permission="'device:manage'"` or `can(...)`. A super administrator has every permission.
- **Realtime data**: a single `/ws/realtime` connection (`stores/realtime.ts`); vehicle state lives in a plain Map and changes are announced by version number. After a disconnect it reconnects with exponential backoff and pulls a snapshot again once reconnected.
- **Resource release**: maps, players, WebSockets and timers are all released when a component unmounts (or is hidden by keep-alive); closing a tab destroys its page.
- **Files that require login to download** (attachment images, multimedia, exports) are fetched as Blobs with the token attached, and the token is never put in the URL.
- Do not write static attributes containing `//` in templates (such as `placeholder="tcp://..."`): when vue-tsc generates code it treats it as the start of a comment, which corrupts type checking. Bind a constant instead.
