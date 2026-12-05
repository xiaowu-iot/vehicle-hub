package io.github.xiaowuiot.vehicle.core.device;

import java.time.Instant;
import java.util.List;

/**
 * 原始报文记录（接入模块实现）：每台终端在内存里保留最近若干条上下行报文，用于报文监视、接入诊断。
 */
public interface RawMessageLog {

    /** 最近的报文，新的在前。 */
    List<RawMessage> recent(String terminalId, int limit);

    /** 打开 / 关闭某台终端的全量抓包（写文件），排查问题时用。 */
    void setCapture(String terminalId, boolean enabled);

    boolean capturing(String terminalId);

    /**
     * @param direction UP 终端到平台，DOWN 平台到终端
     * @param messageId 消息 ID，解析失败时为 -1
     * @param hex       整帧十六进制
     * @param problem   切帧 / 校验发现的问题，正常为空
     */
    record RawMessage(Instant time, Direction direction, Protocol protocol, int messageId, String hex,
                      String problem) {
    }

    enum Direction {UP, DOWN}

    RawMessageLog NONE = new RawMessageLog() {
        @Override
        public List<RawMessage> recent(String terminalId, int limit) {
            return List.of();
        }

        @Override
        public void setCapture(String terminalId, boolean enabled) {
        }

        @Override
        public boolean capturing(String terminalId) {
            return false;
        }
    };
}
