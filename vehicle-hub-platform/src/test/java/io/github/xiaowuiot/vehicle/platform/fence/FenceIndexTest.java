package io.github.xiaowuiot.vehicle.platform.fence;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.platform.common.Schedule;
import io.github.xiaowuiot.vehicle.platform.common.TargetScope;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 围栏几何与空间索引：索引查出来的结果必须和逐个暴力判断完全一致。
 */
class FenceIndexTest {

    private static CompiledFence fence(long id, FenceGeometry g) {
        FenceShape shape = switch (g) {
            case FenceGeometry.Circle c -> FenceShape.CIRCLE;
            case FenceGeometry.Rectangle r -> FenceShape.RECTANGLE;
            case FenceGeometry.Polygon p -> FenceShape.POLYGON;
            case FenceGeometry.Route r -> FenceShape.ROUTE;
        };
        return new CompiledFence(id, "f" + id, shape, g, Schedule.ALWAYS, new TargetScope(Set.of(), Set.of()), 0);
    }

    @Test
    void indexMatchesBruteForce() {
        Random rnd = new Random(20261204);
        List<CompiledFence> fences = new ArrayList<>();
        for (long id = 1; id <= 3000; id++) {
            double lng = 116 + rnd.nextDouble() * 2;
            double lat = 39 + rnd.nextDouble() * 2;
            FenceGeometry g = switch ((int) (id % 4)) {
                case 0 -> new FenceGeometry.Circle(GeoPoint.of(lng, lat), 100 + rnd.nextDouble() * 3000);
                case 1 -> new FenceGeometry.Rectangle(GeoPoint.of(lng, lat + 0.02 * rnd.nextDouble() + 0.001),
                        GeoPoint.of(lng + 0.03 * rnd.nextDouble() + 0.001, lat));
                case 2 -> new FenceGeometry.Polygon(List.of(GeoPoint.of(lng, lat), GeoPoint.of(lng + 0.02, lat + 0.005),
                        GeoPoint.of(lng + 0.01, lat + 0.03)));
                default -> new FenceGeometry.Route(List.of(GeoPoint.of(lng, lat), GeoPoint.of(lng + 0.05, lat + 0.01),
                        GeoPoint.of(lng + 0.06, lat + 0.04)), 50 + rnd.nextDouble() * 400);
            };
            fences.add(fence(id, g));
        }
        // 再加两个覆盖很大范围的，走「大围栏」列表
        fences.add(fence(9001, new FenceGeometry.Rectangle(GeoPoint.of(115, 42), GeoPoint.of(119, 38))));
        fences.add(fence(9002, new FenceGeometry.Circle(GeoPoint.of(117, 40), 80_000)));
        FenceIndex index = new FenceIndex(fences, 0.01, 4096);
        assertThat(index.largeCount()).isEqualTo(2);

        for (int i = 0; i < 20_000; i++) {
            GeoPoint p = GeoPoint.of(115.9 + rnd.nextDouble() * 2.3, 38.9 + rnd.nextDouble() * 2.3);
            Set<Long> viaIndex = index.candidates(p).stream().filter(f -> f.geometry().contains(p))
                    .map(CompiledFence::id).collect(Collectors.toSet());
            Set<Long> brute = fences.stream().filter(f -> f.geometry().contains(p)).map(CompiledFence::id)
                    .collect(Collectors.toSet());
            assertThat(viaIndex).as("点 %s", p).isEqualTo(brute);
        }
    }

    @Test
    void geometryContains() {
        var circle = new FenceGeometry.Circle(GeoPoint.of(120, 30), 1000);
        assertThat(circle.contains(GeoPoint.of(120.005, 30))).isTrue();
        assertThat(circle.contains(GeoPoint.of(120.02, 30))).isFalse();

        var route = new FenceGeometry.Route(List.of(GeoPoint.of(120, 30), GeoPoint.of(120.1, 30)), 100);
        assertThat(route.contains(GeoPoint.of(120.05, 30.0003))).isTrue();
        assertThat(route.contains(GeoPoint.of(120.05, 30.001))).isFalse();
        assertThat(route.distance(GeoPoint.of(120.05, 30.001))).isBetween(100.0, 120.0);

        var poly = new FenceGeometry.Polygon(List.of(GeoPoint.of(0, 0), GeoPoint.of(1, 0), GeoPoint.of(1, 1),
                GeoPoint.of(0, 1)));
        assertThat(poly.contains(GeoPoint.of(0.5, 0.5))).isTrue();
        assertThat(poly.contains(GeoPoint.of(1.5, 0.5))).isFalse();
    }

    @Test
    void invalidShapesRejected() {
        assertThatThrownBy(() -> FenceGeometry.of(FenceShape.CIRCLE, List.of(GeoPoint.of(1, 1)), 0, 0))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> FenceGeometry.of(FenceShape.POLYGON, List.of(GeoPoint.of(1, 1), GeoPoint.of(2, 2)), 0, 0))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> FenceGeometry.of(FenceShape.ROUTE, List.of(GeoPoint.of(1, 1), GeoPoint.of(2, 2)), 0, 0))
                .isInstanceOf(BizException.class);
        assertThat(FenceGeometry.of(FenceShape.RECTANGLE, List.of(GeoPoint.of(1, 2), GeoPoint.of(2, 1)), 0, 0))
                .isInstanceOf(FenceGeometry.Rectangle.class);
    }
}
