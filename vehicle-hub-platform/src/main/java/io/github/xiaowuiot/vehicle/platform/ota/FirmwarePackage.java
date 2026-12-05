package io.github.xiaowuiot.vehicle.platform.ota;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 升级包。文件在 FileStore（分类 firmware），这里存索引、大小和 SHA-256。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_ota_package")
public class FirmwarePackage extends BaseEntity {

    private String name;
    /** 0x8108 升级类型：0 终端 12 道路运输证 IC 卡读卡器 52 北斗卫星定位模块 */
    private int upgradeType;
    private String makerId;
    private String firmwareVersion;
    private String fileKey;
    private String fileName;
    @Column(name = "file_size")
    private long size;
    private String sha256;
    private Long ownerOrgId;
    private String remark;
    private String createdBy;
}
