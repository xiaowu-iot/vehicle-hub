package io.github.xiaowuiot.vehicle.core.geo;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class GeoMathTest {

    private static final GeoPoint A = GeoPoint.of(114.0579, 22.5431);

    @Test
    void distanceOfOneDegreeLatitudeIsAbout111Km() {
        double d = GeoMath.distance(GeoPoint.of(114, 22), GeoPoint.of(114, 23));
        assertThat(d).isCloseTo(111_195, within(50.0));
    }

    @Test
    void polygonContainsInteriorAndBoundary() {
        List<GeoPoint> square = List.of(GeoPoint.of(0, 0), GeoPoint.of(1, 0), GeoPoint.of(1, 1), GeoPoint.of(0, 1));
        assertThat(GeoMath.inPolygon(GeoPoint.of(0.5, 0.5), square)).isTrue();
        assertThat(GeoMath.inPolygon(GeoPoint.of(1, 0.5), square)).isTrue();
        assertThat(GeoMath.inPolygon(GeoPoint.of(1.5, 0.5), square)).isFalse();
    }

    @Test
    void distanceToSegmentUsesPerpendicularFoot() {
        GeoPoint a = GeoPoint.of(114.0, 22.5);
        GeoPoint b = GeoPoint.of(114.01, 22.5);
        GeoPoint p = GeoPoint.of(114.005, 22.501);
        assertThat(GeoMath.distanceToSegment(p, a, b)).isCloseTo(111.2, within(1.0));
    }

    @Test
    void simplifyKeepsEndpointsAndCorners() {
        List<GeoPoint> line = new ArrayList<>();
        for (int i = 0; i <= 100; i++) {
            line.add(GeoPoint.of(114 + i * 0.0001, 22.5));
        }
        for (int i = 1; i <= 100; i++) {
            line.add(GeoPoint.of(114.01, 22.5 + i * 0.0001));
        }
        int[] kept = GeoMath.simplifyIndexes(line, 5);
        assertThat(kept).containsExactly(0, 100, 200);
    }

    @Test
    void wgs84ToGcj02RoundTripWithinHalfMeter() {
        GeoPoint gcj = CoordinateSystem.WGS84.convert(A, CoordinateSystem.GCJ02);
        assertThat(GeoMath.distance(A, gcj)).isBetween(100.0, 1000.0);
        GeoPoint back = CoordinateSystem.GCJ02.convert(gcj, CoordinateSystem.WGS84);
        assertThat(GeoMath.distance(A, back)).isLessThan(0.5);
        GeoPoint bd = CoordinateSystem.WGS84.convert(A, CoordinateSystem.BD09);
        assertThat(GeoMath.distance(CoordinateSystem.BD09.convert(bd, CoordinateSystem.WGS84), A)).isLessThan(1.0);
    }

    @Test
    void noOffsetOutsideChina() {
        GeoPoint newYork = GeoPoint.of(-74.0, 40.7);
        assertThat(CoordinateSystem.WGS84.convert(newYork, CoordinateSystem.GCJ02)).isEqualTo(newYork);
    }
}
