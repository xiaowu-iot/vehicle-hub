package io.github.xiaowuiot.vehicle.platform.fence;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import io.github.xiaowuiot.vehicle.platform.common.LongSetConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.Set;

/**
 * 电子围栏。坐标统一存 WGS84（前端按地图坐标系提交，服务端转换）。
 * <p>
 * 绑定（orgIds / vehicleIds）决定围栏对哪些车辆生效，都为空表示不限车辆；报什么警由引用它的报警规则决定。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_fence")
public class Fence extends BaseEntity {

    private String name;
    @Enumerated(EnumType.STRING)
    private FenceShape shape;
    /** 顶点 JSON：[{"lng":..,"lat":..}] */
    private String points;
    private double radius;
    private double width;
    private int maxSpeed;
    @Convert(converter = LongSetConverter.class)
    private Set<Long> orgIds = Set.of();
    @Convert(converter = LongSetConverter.class)
    private Set<Long> vehicleIds = Set.of();
    /** 生效时间段 JSON，空表示全天候 */
    private String schedule;
    private boolean enabled = true;
    private long terminalAreaId;
    private Long ownerOrgId;
    private String remark;
    private String createdBy;
}
