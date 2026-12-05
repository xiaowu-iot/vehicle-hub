import L from 'leaflet'

let loading: Promise<void> | null = null

/**
 * 按需加载 Geoman（围栏绘制）。它是按全局 L 写的插件，并且在 L.Map 上挂初始化钩子，
 * 所以必须先把 Leaflet 挂到 window，再加载插件，然后才能创建地图（之前建好的地图没有 pm）。
 */
export function loadGeoman(): Promise<void> {
  loading ??= (async () => {
    ;(window as unknown as { L: typeof L }).L = L
    await import('@geoman-io/leaflet-geoman-free')
    await import('@geoman-io/leaflet-geoman-free/dist/leaflet-geoman.css')
  })()
  return loading
}
