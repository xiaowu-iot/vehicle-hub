package io.github.xiaowuiot.vehicle.core.gb28181;

import java.util.List;

/**
 * 国标设备上报的内容，装在 {@code HubEvent.GbDeviceReported} 里发到总线上：平台据此维护国标设备、通道表，
 * 媒体据此清理点播。
 */
public sealed interface GbReport {

    /**
     * 注册成功（含刷新）。
     *
     * @param first     之前不在线
     * @param transport UDP / TCP
     * @param version   按注册信息判断的标准版本 2016 / 2022，判断不出为空
     * @param expires   注册有效期，秒
     */
    record Registered(boolean first, String remoteAddress, String transport, String version, String userAgent,
                      String authAlgorithm, int expires) implements GbReport {
    }

    /** 目录收齐（或超时时收到的部分）。 */
    record CatalogReceived(int sumNum, List<GbChannelInfo> channels) implements GbReport {
        public CatalogReceived {
            channels = List.copyOf(channels);
        }
    }

    record DeviceInfoReceived(String name, String manufacturer, String model, String firmware, Integer channels)
            implements GbReport {
    }

    /** 设备挂断了点播（发来 BYE）。 */
    record InviteEnded(String channelId, String callId) implements GbReport {
    }
}
