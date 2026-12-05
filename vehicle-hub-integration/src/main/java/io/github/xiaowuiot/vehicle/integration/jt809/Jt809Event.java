package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 809 往来事件：上级发来的查岗、督办、拍照……（我方是下级），或下级发来的应答、报警……（我方是上级）。
 * 需要人处理的（查岗、督办）状态为 PENDING，处理后变 ANSWERED / DONE。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_jt809_event")
public class Jt809Event extends BaseEntity {

    public enum Role {
        /** 我方是下级：link_id 是 vh_jt809_link */
        LOWER,
        /** 我方是上级：link_id 是 vh_jt809_subordinate */
        UPPER
    }

    public enum Status {
        /** 等人处理（查岗、督办） */
        PENDING,
        /** 已应答 */
        ANSWERED,
        /** 超过时限没应答 */
        EXPIRED,
        /** 自动处理完成（拍照回传、监听、文本下发……） */
        DONE,
        /** 自动处理失败 */
        FAILED,
        /** 只是通知，不用处理 */
        INFO
    }

    @Enumerated(EnumType.STRING)
    private Role role;
    private Long linkId;
    @Enumerated(EnumType.STRING)
    private Jt809EventKind kind;
    /** 子业务类型，如 0x9301 */
    private int msgType;
    private String plateNo;
    private Integer plateColor;
    /** 应答时要原样带回的 ID：查岗信息 ID、督办 ID、报文 ID…… */
    private Long refId;
    private String content;
    /** 原始字段的 JSON */
    private String detail;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant deadlineAt;
    private Instant handledAt;
    private String handledBy;
    private String answer;
    private String fileKey;
}
