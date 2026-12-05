package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 主动安全报警附件（照片、视频、数据文件），按报警标识号关联到 {@link SafetyAlarmRecord}。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_attachment")
public class AttachmentFile extends BaseEntity {

    private String terminalId;
    private Long vehicleId;
    private Long orgId;
    private String alarmKey;
    private String alarmNo;
    private String fileName;
    private String fileKey;
    @Column(name = "file_size")
    private long size;
    private Instant occurredAt;
}
