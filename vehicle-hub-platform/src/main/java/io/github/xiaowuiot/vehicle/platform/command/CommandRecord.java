package io.github.xiaowuiot.vehicle.platform.command;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 指令记录：谁、何时、给哪台终端发了什么、结果和应答内容。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_command_record")
public class CommandRecord extends BaseEntity {

    public enum Status {
        /** 已发出，等应答 */
        PENDING,
        SUCCESS,
        /** 终端应答失败 / 消息有误 */
        FAILURE,
        /** 终端不支持 */
        UNSUPPORTED,
        OFFLINE,
        TIMEOUT,
        ERROR
    }

    private String terminalId;
    private Long vehicleId;
    private Long orgId;
    private String commandType;
    private String commandName;
    private String payload;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Integer replyMessageId;
    private String replyBody;
    private String error;
    @Column(name = "async_mode")
    private boolean async;
    private Long operatorId;
    private String operatorName;
    private Instant sentAt;
    private Instant repliedAt;
}
