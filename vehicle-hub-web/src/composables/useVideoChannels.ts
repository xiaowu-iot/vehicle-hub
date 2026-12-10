import { terminalApi } from '@/api/ledger'
import type { Id } from '@/types/common'
import type { VideoChannel } from '@/types/ledger'

const DEFAULT_CHANNELS = 4
const cache = new Map<Id, VideoChannel[]>()

/** 1~n 路、都不带云台（只配了通道数，或者都没配时的默认值） */
export function channelRange(n: number): VideoChannel[] {
  return Array.from({ length: Math.max(0, n) }, (_, i) => ({ no: i + 1, ptz: false }))
}

/**
 * 车辆的视频通道：取主终端实际生效的通道列表（终端自己配的优先，其次终端型号），都没配按 1~4 路；
 * 通道号可以跳号（如 1、2、3、5），空数组表示这台终端没有视频。结果按车辆缓存，
 * 展开车辆时不会重复请求，改了终端后调 {@link clearVideoChannelCache}。
 */
export async function videoChannelsOf(vehicleId: Id): Promise<VideoChannel[]> {
  const hit = cache.get(vehicleId)
  if (hit !== undefined) return hit
  let channels = channelRange(DEFAULT_CHANNELS)
  try {
    const page = await terminalApi.page({ vehicleId, page: 1, size: 5 })
    const terminal = page.items.find((t) => t.primaryTerminal) ?? page.items[0]
    if (terminal?.resolvedChannels != null) channels = terminal.resolvedChannels
    else if (terminal?.resolvedVideoChannels != null) channels = channelRange(terminal.resolvedVideoChannels)
  } catch {
    // 没有终端查看权限时按默认通道
  }
  cache.set(vehicleId, channels)
  return channels
}

export function clearVideoChannelCache() {
  cache.clear()
}
