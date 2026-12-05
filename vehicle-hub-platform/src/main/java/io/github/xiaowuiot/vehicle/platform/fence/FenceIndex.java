package io.github.xiaowuiot.vehicle.platform.fence;

import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 围栏空间索引：等距网格。每个围栏按外包矩形登记到它覆盖的网格里，查一个点只看这个点所在网格的围栏，
 * 再用外包矩形过一遍，最后才做精确几何判断。上万个围栏、每秒上千个点也只是几次哈希查找。
 * <p>
 * 外包矩形太大（覆盖网格数超过上限，比如省界围栏）的放进「大围栏」列表，每次都用外包矩形预筛。
 * 构造后不可变，规则热更新时整体替换，读路径无锁。
 */
public final class FenceIndex {

    private static final CompiledFence[] NONE = new CompiledFence[0];

    private final double cellSize;
    private final Map<Long, CompiledFence[]> cells;
    private final CompiledFence[] large;
    private final int size;

    public FenceIndex(Collection<CompiledFence> fences, double cellSize, int maxCellsPerFence) {
        if (cellSize <= 0) {
            throw new IllegalArgumentException("网格边长必须大于 0");
        }
        this.cellSize = cellSize;
        Map<Long, List<CompiledFence>> grid = new HashMap<>();
        List<CompiledFence> big = new ArrayList<>();
        for (CompiledFence f : fences) {
            BoundingBox b = f.bounds();
            long x0 = cell(b.minLng()), x1 = cell(b.maxLng());
            long y0 = cell(b.minLat()), y1 = cell(b.maxLat());
            if ((x1 - x0 + 1) * (y1 - y0 + 1) > maxCellsPerFence) {
                big.add(f);
                continue;
            }
            for (long x = x0; x <= x1; x++) {
                for (long y = y0; y <= y1; y++) {
                    grid.computeIfAbsent(key(x, y), k -> new ArrayList<>(2)).add(f);
                }
            }
        }
        Map<Long, CompiledFence[]> frozen = HashMap.newHashMap(grid.size());
        grid.forEach((k, v) -> frozen.put(k, v.toArray(NONE)));
        this.cells = frozen;
        this.large = big.toArray(NONE);
        this.size = fences.size();
    }

    public static FenceIndex empty() {
        return new FenceIndex(List.of(), 1, 1);
    }

    /** 外包矩形包含这个点的围栏（还没做精确判断）。 */
    public List<CompiledFence> candidates(GeoPoint p) {
        CompiledFence[] inCell = cells.getOrDefault(key(cell(p.lng()), cell(p.lat())), NONE);
        if (inCell.length == 0 && large.length == 0) {
            return List.of();
        }
        List<CompiledFence> out = new ArrayList<>(inCell.length + 2);
        for (CompiledFence f : inCell) {
            if (f.bounds().contains(p)) {
                out.add(f);
            }
        }
        for (CompiledFence f : large) {
            if (f.bounds().contains(p)) {
                out.add(f);
            }
        }
        return out;
    }

    public int size() {
        return size;
    }

    public int largeCount() {
        return large.length;
    }

    private long cell(double degrees) {
        return (long) Math.floor(degrees / cellSize);
    }

    private static long key(long x, long y) {
        return (x << 32) ^ (y & 0xFFFF_FFFFL);
    }
}
