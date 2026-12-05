package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.protocol.jt808.MessageId;

/**
 * 翻译好的一条 808 下行消息。
 *
 * @param messageId 消息 ID
 * @param body      协议库的消息体（{@code Jt808Body}、{@code byte[]}），没有消息体为 null
 */
public record Jt808Request(int messageId, Object body) {

    public String name() {
        return MessageId.name(messageId);
    }
}
