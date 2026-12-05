package io.github.xiaowuiot.vehicle.integration.push;

import java.time.Instant;
import java.util.Objects;

/**
 * 一条待投递的消息：已经按订阅的模板渲染成 JSON。
 *
 * @param id             消息 ID，也是 outbox 主键；重发时不变，接收方据此幂等
 * @param targetId       目标
 * @param subscriptionId 来自哪个订阅，测试消息为空
 * @param eventType      事件类型编码
 * @param terminalId     终端号：Kafka 的消息键、MQTT 主题变量
 * @param vehicleId      车辆 ID，MQTT 主题变量，未绑定为空
 * @param occurredAt     事件时间
 * @param payload        JSON 报文
 * @param attempts       已经投递失败的次数
 */
public record PushMessage(long id, long targetId, Long subscriptionId, String eventType, String terminalId,
                          Long vehicleId, Instant occurredAt, String payload, int attempts) {

    public PushMessage {
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(terminalId, "terminalId");
        Objects.requireNonNull(payload, "payload");
    }

    public PushMessage withAttempts(int attempts) {
        return new PushMessage(id, targetId, subscriptionId, eventType, terminalId, vehicleId, occurredAt, payload,
                attempts);
    }
}
