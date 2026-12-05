import { terminalApi } from '@/api/ledger'
import type { Id } from '@/types/common'

const DEFAULT_CHANNELS = 4
const cache = new Map<Id, number>()

/**
 * 车辆的视频通道数：取主终端的生效通道数（终端自己配的优先，其次终端型号），都没配按 4 路；
 * 0 表示这台终端没有视频。结果按车辆缓存，展开车辆时不会重复请求，改了终端后调 {@link clearVideoChannelCache}。
 */
export async function videoChannelsOf(vehicleId: Id): Promise<number> {
  const hit = cache.get(vehicleId)
  if (hit !== undefined) return hit
  let count = DEFAULT_CHANNELS
  try {
    const page = await terminalApi.page({ vehicleId, page: 1, size: 5 })
    const terminal = page.items.find((t) => t.primaryTerminal) ?? page.items[0]
    if (terminal?.resolvedVideoChannels != null) count = terminal.resolvedVideoChannels
  } catch {
    // 没有终端查看权限时按默认通道数
  }
  cache.set(vehicleId, count)
  return count
}

export function clearVideoChannelCache() {
  cache.clear()
}
