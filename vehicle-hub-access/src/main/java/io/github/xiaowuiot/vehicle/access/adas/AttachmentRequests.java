package io.github.xiaowuiot.vehicle.access.adas;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Duration;
import java.util.Optional;

/**
 * 下发过的 0x9208：报警编号 → 哪台终端、哪个报警。
 * <p>
 * 附件连接上没有注册鉴权，0x1210 里只有终端 ID（7 / 30 字节的设备编号，不是 808 的终端手机号），
 * 要靠下发时记下的报警编号才能把附件归到正确的终端。终端通常几分钟内传完，记录保留一天足够覆盖补传。
 */
public class AttachmentRequests {

    private final Cache<String, Request> requests = Caffeine.newBuilder()
            .maximumSize(200_000)
            .expireAfterWrite(Duration.ofDays(1))
            .build();

    public void register(String alarmNo, String terminalId, String alarmKey) {
        requests.put(alarmNo, new Request(terminalId, alarmKey));
    }

    public Optional<Request> find(String alarmNo) {
        return Optional.ofNullable(alarmNo).map(requests::getIfPresent);
    }

    /**
     * @param terminalId 808 终端号
     * @param alarmKey   报警标识号十六进制
     */
    public record Request(String terminalId, String alarmKey) {
    }
}
