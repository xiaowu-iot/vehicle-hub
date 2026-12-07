package io.github.xiaowuiot.vehicle.platform.gb28181;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 国标设备目录里的一个通道（摄像机）。目录同步时按（设备，通道编码）更新；绑了车辆的通道在车辆视频页里和 1078 通道并排显示。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_gb_channel")
public class GbChannel extends BaseEntity {

    /** 所属国标设备的 20 位编码 */
    private String deviceId;
    private String channelId;
    private String name;
    private String manufacturer;
    private String model;
    private String parentId;
    private String civilCode;
    private String address;
    /** 目录里的状态 ON */
    @Column(name = "status_on")
    private boolean statusOn;
    /** 摄像机结构类型：1 球机 2 半球 3 固定枪机 4 遥控枪机 */
    private Integer ptzType;
    private Double longitude;
    private Double latitude;
    private String typeCode;
    private Long vehicleId;
    /** 目录项的原始字段（JSON） */
    private String extra;
}
