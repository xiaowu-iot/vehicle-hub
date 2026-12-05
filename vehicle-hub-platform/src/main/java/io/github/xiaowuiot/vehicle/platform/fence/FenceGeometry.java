package io.github.xiaowuiot.vehicle.platform.fence;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.geo.GeoMath;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;

import java.util.List;

/**
 * 围栏几何（WGS84）。封闭层次，每种形状自己实现点包含判断和外包矩形。
 * 路线的「包含」指离中心线不超过半个宽度，偏离路线就是不在路线里。
 */
public sealed interface FenceGeometry {

    /** 圆形半径、路线宽度的上限（米），防止误填出一个覆盖全国的围栏 */
    double MAX_METERS = 500_000;
    int MAX_POINTS = 2000;

    boolean contains(GeoPoint p);

    BoundingBox bounds();

    record Circle(GeoPoint center, double radius) implements FenceGeometry {
        public boolean contains(GeoPoint p) {
            return GeoMath.inCircle(p, center, radius);
        }

        public BoundingBox bounds() {
            return BoundingBox.of(List.of(center)).expand(radius);
        }
    }

    record Rectangle(GeoPoint leftTop, GeoPoint rightBottom) implements FenceGeometry {
        public boolean contains(GeoPoint p) {
            return GeoMath.inRectangle(p, leftTop, rightBottom);
        }

        public BoundingBox bounds() {
            return BoundingBox.of(List.of(leftTop, rightBottom));
        }
    }

    record Polygon(List<GeoPoint> vertices, BoundingBox bounds) implements FenceGeometry {
        public Polygon(List<GeoPoint> vertices) {
            this(List.copyOf(vertices), BoundingBox.of(vertices));
        }

        public boolean contains(GeoPoint p) {
            // 外包矩形先挡掉绝大多数点，射线法是 O(顶点数)
            return bounds.contains(p) && GeoMath.inPolygon(p, vertices);
        }
    }

    record Route(List<GeoPoint> line, double width, BoundingBox bounds) implements FenceGeometry {
        public Route(List<GeoPoint> line, double width) {
            this(List.copyOf(line), width, BoundingBox.of(line).expand(width / 2));
        }

        public boolean contains(GeoPoint p) {
            return bounds.contains(p) && GeoMath.distanceToPolyline(p, line) <= width / 2;
        }

        /** 到路线中心线的距离（米），报警说明里用。 */
        public double distance(GeoPoint p) {
            return GeoMath.distanceToPolyline(p, line);
        }
    }

    /** 按形状校验参数并构造。 */
    static FenceGeometry of(FenceShape shape, List<GeoPoint> points, double radius, double width) {
        if (points == null || points.isEmpty() || points.size() > MAX_POINTS) {
            throw invalid("platform.fence.pointCount", MAX_POINTS);
        }
        return switch (shape) {
            case CIRCLE -> {
                if (points.size() != 1 || radius <= 0 || radius > MAX_METERS) {
                    throw invalid("platform.fence.circle", (int) MAX_METERS);
                }
                yield new Circle(points.getFirst(), radius);
            }
            case RECTANGLE -> {
                if (points.size() != 2 || points.get(0).lng() == points.get(1).lng()
                        || points.get(0).lat() == points.get(1).lat()) {
                    throw invalid("platform.fence.rectangle");
                }
                yield new Rectangle(points.get(0), points.get(1));
            }
            case POLYGON -> {
                if (points.size() < 3) {
                    throw invalid("platform.fence.polygon");
                }
                yield new Polygon(points);
            }
            case ROUTE -> {
                if (points.size() < 2 || width <= 0 || width > MAX_METERS) {
                    throw invalid("platform.fence.route");
                }
                yield new Route(points, width);
            }
        };
    }

    private static BizException invalid(String key, Object... args) {
        return BizException.i18n(PlatformError.FENCE_INVALID, key, args);
    }
}
