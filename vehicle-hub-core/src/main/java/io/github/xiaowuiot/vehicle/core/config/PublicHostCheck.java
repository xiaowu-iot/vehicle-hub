package io.github.xiaowuiot.vehicle.core.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;

import java.util.Locale;
import java.util.Set;

/**
 * 启动完成后检查 {@code vh.public-host}：还是默认的 127.0.0.1（或 localhost、空）时打一条 WARN。
 * <p>
 * 这个地址会原样下发给终端（1078 推流地址、主动安全附件上传地址），终端连不上它的典型表现是
 * 「开流失败：应答超时」「附件一直传不上来」，日志里看不出是地址的问题，所以启动时先提醒一次。
 * 只在启用了接入或媒体角色时检查，纯平台 / 互联节点不下发这个地址。
 */
@Slf4j
public class PublicHostCheck implements ApplicationListener<ApplicationReadyEvent> {

    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "::1", "[::1]", "0.0.0.0");

    private final HubProperties props;

    public PublicHostCheck(HubProperties props) {
        this.props = props;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (needsWarning(props)) {
            log.warn("vh.public-host 还是「{}」：这个地址会下发给终端（1078 视频推流、主动安全附件上传），终端连不上会导致开流应答超时、附件传不上来。"
                    + "请改成终端能访问到的本机 IP 或域名（NAT 后面填公网地址）", blank(props.getPublicHost()) ? "" : props.getPublicHost().trim());
        }
    }

    /** 启用了接入或媒体角色，且 public-host 是回环地址或没填。 */
    static boolean needsWarning(HubProperties props) {
        boolean sendsToTerminals = props.getRoles().isEmpty()
                || props.getRoles().contains(HubRole.ACCESS) || props.getRoles().contains(HubRole.MEDIA);
        return sendsToTerminals && isLocalOnly(props.getPublicHost());
    }

    static boolean isLocalOnly(String host) {
        return blank(host) || LOOPBACK.contains(host.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
