package io.github.xiaowuiot.vehicle.platform.fence;

import io.github.xiaowuiot.vehicle.core.command.Area;

/**
 * 围栏形状，和 808 的区域类型一一对应（下发终端时用）。
 */
public enum FenceShape {
    /** 圆形：一个中心点 + 半径 */
    CIRCLE(Area.Kind.CIRCLE),
    /** 矩形：左上、右下两个角点 */
    RECTANGLE(Area.Kind.RECTANGLE),
    /** 多边形：至少 3 个顶点 */
    POLYGON(Area.Kind.POLYGON),
    /** 路线：至少 2 个拐点 + 宽度 */
    ROUTE(Area.Kind.ROUTE);

    private final Area.Kind areaKind;

    FenceShape(Area.Kind areaKind) {
        this.areaKind = areaKind;
    }

    public Area.Kind areaKind() {
        return areaKind;
    }
}
