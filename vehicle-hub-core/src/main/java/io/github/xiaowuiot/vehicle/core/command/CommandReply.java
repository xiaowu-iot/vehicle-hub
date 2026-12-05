package io.github.xiaowuiot.vehicle.core.command;

import java.time.Instant;

/**
 * 终端对指令的应答。
 *
 * @param terminalId       终端号
 * @param requestMessageId 下发的消息 ID
 * @param replyMessageId   应答的消息 ID（通用应答 0x0001，或专用应答如 0x0201、0x0104）
 * @param status           结果
 * @param body             专用应答的内容（已转换成与协议无关的 Map / record），通用应答为空
 * @param repliedAt        应答时间
 */
public record CommandReply(String terminalId, int requestMessageId, int replyMessageId, Status status,
                           Object body, Instant repliedAt) {

    public enum Status {
        SUCCESS, FAILURE, BAD_MESSAGE, UNSUPPORTED, ALARM_CONFIRMED;

        /** 808 通用应答结果：0 成功 1 失败 2 消息有误 3 不支持 4 报警处理确认。 */
        public static Status of808(int result) {
            return switch (result) {
                case 0 -> SUCCESS;
                case 2 -> BAD_MESSAGE;
                case 3 -> UNSUPPORTED;
                case 4 -> ALARM_CONFIRMED;
                default -> FAILURE;
            };
        }
    }

    public boolean success() {
        return status == Status.SUCCESS || status == Status.ALARM_CONFIRMED;
    }
}
