package io.github.xiaowuiot.vehicle.platform.ota;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 升级任务里的一台终端（按车辆建的任务是车辆的主终端）。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_ota_task_item")
public class UpgradeTaskItem extends BaseEntity {

    public enum Status {
        /** 排队 */
        WAITING,
        /** 正在下发、等终端应答 */
        SENDING,
        /** 终端已确认收到升级包（0x8108 的通用应答），等终端报告升级结果 */
        SUCCESS,
        /** 终端报告升级成功（0x0108 结果 0） */
        UPGRADED,
        /** 终端应答失败 / 超时 / 没绑终端 / 终端报告升级失败或取消 */
        FAILED,
        OFFLINE,
        CANCELLED;

        public boolean retryable() {
            return this == FAILED || this == OFFLINE;
        }
    }

    private Long taskId;
    private Long vehicleId;
    private String terminalId;
    private String plateNo;
    private Long orgId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private int attempts;
    private String error;
    private Instant sentAt;
    private Instant finishedAt;
}
