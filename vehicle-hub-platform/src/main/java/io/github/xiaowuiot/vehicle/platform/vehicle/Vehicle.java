package io.github.xiaowuiot.vehicle.platform.vehicle;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.Locale;

/**
 * 车辆档案。车牌 + 颜色唯一；VIN 可空，填了就唯一。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_vehicle")
public class Vehicle extends BaseEntity {

    private String plateNo;
    /** 按 JT/T 415：1 蓝 2 黄 3 黑 4 白 5 绿 9 其他 */
    private int plateColor = 2;
    private String vin;
    /** 车型，自由文本（重型货车、大型客车……） */
    private String vehicleType;
    /** 地图图标编码（BUS、TAXI、AMBULANCE……，见前端车标库），为空用默认图标。 */
    private String icon;
    private Long orgId;
    private String remark;

    /** 车牌规范化：去空白、转大写，终端上报的车牌常带空格和小写。 */
    public static String normalizePlate(String plate) {
        if (plate == null) {
            return null;
        }
        String s = plate.replaceAll("[\s\u0000]", "").toUpperCase(Locale.ROOT);
        return s.isEmpty() ? null : s;
    }
}
