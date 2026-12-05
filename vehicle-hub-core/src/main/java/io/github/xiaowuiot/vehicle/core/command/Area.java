package io.github.xiaowuiot.vehicle.core.command;

import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;

import java.util.List;

/**
 * 下发到终端的区域 / 路线（0x8600~0x8607）。坐标为 WGS84。
 *
 * @param id         区域 ID
 * @param attributes 区域属性位，按标准
 * @param points     圆形：中心点 1 个；矩形：左上、右下 2 个；多边形 / 路线：顶点或拐点
 * @param radius     圆形半径（米），其他类型为 0
 * @param maxSpeed   限速 km/h，0 表示不限
 * @param startTime  起始时间 yyMMddHHmmss，空表示不限
 * @param endTime    结束时间
 * @param name       区域名称（2019 版）
 */
public record Area(long id, int attributes, List<GeoPoint> points, int radius, int maxSpeed,
                   String startTime, String endTime, String name) {

    public Area {
        points = List.copyOf(points);
    }

    public enum Kind {CIRCLE, RECTANGLE, POLYGON, ROUTE}
}
