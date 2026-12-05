package io.github.xiaowuiot.vehicle.core.config;

import java.time.ZoneId;
import java.util.Objects;

/**
 * 协议时区：JT/T 808、1078、809 以及 GB/T 32960、HJ 1239 报文里的时间按标准都是北京时间（GMT+8），
 * 和平台部署在哪个国家、按哪个时区出报表（{@link HubProperties#getZone()}，注入 {@code ZoneId}）无关。
 * <p>
 * 单独用一个类型注入，避免接入层误用业务时区：平台部署在越南、把业务时区改成 {@code Asia/Ho_Chi_Minh}，
 * 终端上报的时间也不会被算错一小时。
 */
public record ProtocolZone(ZoneId zone) {

    public static final ProtocolZone BEIJING = new ProtocolZone(ZoneId.of("Asia/Shanghai"));

    public ProtocolZone {
        Objects.requireNonNull(zone, "zone");
    }
}
