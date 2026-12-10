package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.protocol.gb28181.cascade.CatalogEntry;
import io.github.xiaowuiot.protocol.gb28181.cascade.PositionEntry;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.video.VideoCatalog;
import io.github.xiaowuiot.vehicle.core.video.VideoChannel;
import io.github.xiaowuiot.vehicle.integration.gb28181.GbCascadeCodes.Kind;
import io.github.xiaowuiot.vehicle.integration.gb28181.GbCascadeCodes.Ref;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 把车辆视频目录按上级的配置变成国标目录：
 * <pre>
 * 组织树（TREE）                                      平铺（FLAT）
 * 根（业务分组，编码 前缀+分组类型码+0+000001）        通道（ParentID = 本平台编码）
 * └─ 组织（虚拟组织，按平台组织层级）
 *    └─ 车辆（虚拟组织，名称 = 车牌）
 *       └─ 通道（摄像机，名称 = 车牌 通道N）
 * </pre>
 * 只报范围内的车；组织树里只出现有范围内车辆的组织和它们的上级组织。还负责反过来：通道编码 → 车辆和通道号，
 * 以及位置订阅要发哪些通道。
 */
public class GbCascadeCatalog {

    /** 多久没有新位置的车不再发位置 */
    static final Duration POSITION_MAX_AGE = Duration.ofMinutes(10);

    /** 一个通道 */
    public record Channel(VideoCatalog.VideoVehicle vehicle, int channel, String code) {
    }

    private final VideoCatalog videos;
    private final GbCascadeCodes codes;
    private final Predicate<String> online;
    private final ZoneId zone;

    /**
     * @param online 终端是否在线（目录里的通道状态）
     * @param zone   位置时间按这个时区写（协议时区）
     */
    public GbCascadeCatalog(VideoCatalog videos, GbCascadeCodes codes, Predicate<String> online, ZoneId zone) {
        this.videos = videos;
        this.codes = codes;
        this.online = online;
        this.zone = zone;
    }

    /** 范围内的车 */
    public List<VideoCatalog.VideoVehicle> vehicles(CascadeConfig c) {
        return videos.vehicles().stream().filter(v -> inScope(c, v)).toList();
    }

    static boolean inScope(CascadeConfig c, VideoCatalog.VideoVehicle v) {
        return c.scope().matches(new DeviceRef(v.terminalId(), 0L, v.vehicleId(), v.plateNo(), null, null, v.orgId()));
    }

    /** 范围内的通道总数（设备信息应答用，不分配编码） */
    public int channelCount(CascadeConfig c) {
        return vehicles(c).stream().mapToInt(v -> v.channels().size()).sum();
    }

    /**
     * 生成全部目录项（没分配过编码的车和组织顺带分配）。
     *
     * @param positions 车辆 ID → 最新位置，通道项带上经纬度
     */
    public List<CatalogEntry> build(CascadeConfig c, Map<Long, Position> positions) {
        List<VideoCatalog.VideoVehicle> list = vehicles(c);
        Map<Long, VideoCatalog.Org> orgs = videos.orgs().stream()
                .collect(Collectors.toMap(VideoCatalog.Org::id, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        Set<Long> usedOrgs = new HashSet<>();
        if (c.tree()) {
            for (VideoCatalog.VideoVehicle v : list) {
                Long o = v.orgId();
                Set<Long> guard = new HashSet<>();
                while (o != null && orgs.containsKey(o) && guard.add(o)) {
                    usedOrgs.add(o);
                    o = orgs.get(o).parentId();
                }
            }
        }
        List<Ref> wanted = new ArrayList<>();
        for (Long o : usedOrgs) {
            wanted.add(new Ref(Kind.ORG, String.valueOf(o)));
        }
        for (VideoCatalog.VideoVehicle v : list) {
            if (c.tree()) {
                wanted.add(new Ref(Kind.VEHICLE, GbCascadeCodes.vehicleRef(v.vehicleId())));
            }
            for (VideoChannel vc : v.channels()) {
                wanted.add(new Ref(Kind.CHANNEL, GbCascadeCodes.channelRef(v.vehicleId(), vc.no())));
            }
        }
        Map<String, Integer> serial = codes.ensure(wanted);
        Function<Long, String> orgCode = id -> GbCascadeCodes.code(c.codePrefix(), c.orgType(),
                serial.get(GbCascadeCodes.key(Kind.ORG, String.valueOf(id))));

        List<CatalogEntry> out = new ArrayList<>();
        String root = c.rootCode();
        if (c.tree()) {
            out.add(CatalogEntry.of(root, c.rootName() != null ? c.rootName() : Messages.get("gbcascade.rootName"))
                    .field("ParentID", c.localId()));
            // 组织按层级从上到下报，上级平台建树时父节点总在前面
            for (VideoCatalog.Org o : orgs.values()) {
                if (!usedOrgs.contains(o.id()) || o.parentId() != null && usedOrgs.contains(o.parentId())) {
                    continue;
                }
                addOrg(c, o, orgs, usedOrgs, orgCode, root, out, new HashSet<>());
            }
        }
        for (VideoCatalog.VideoVehicle v : list) {
            String parent = c.localId();
            if (c.tree()) {
                String vehicleCode = GbCascadeCodes.code(c.codePrefix(), c.orgType(),
                        serial.get(GbCascadeCodes.key(Kind.VEHICLE, GbCascadeCodes.vehicleRef(v.vehicleId()))));
                String orgParent = v.orgId() != null && usedOrgs.contains(v.orgId()) ? orgCode.apply(v.orgId()) : root;
                out.add(CatalogEntry.of(vehicleCode, v.plateNo()).field("ParentID", orgParent)
                        .field("BusinessGroupID", root));
                parent = vehicleCode;
            }
            Position p = positions.get(v.vehicleId());
            boolean on = online.test(v.terminalId());
            for (VideoChannel vc : v.channels()) {
                String code = GbCascadeCodes.code(c.codePrefix(), c.channelType(),
                        serial.get(GbCascadeCodes.key(Kind.CHANNEL, GbCascadeCodes.channelRef(v.vehicleId(), vc.no()))));
                out.add(channelEntry(c, v, vc.no(), code, parent, on, p));
            }
        }
        return out;
    }

    private void addOrg(CascadeConfig c, VideoCatalog.Org o, Map<Long, VideoCatalog.Org> orgs, Set<Long> used,
                        Function<Long, String> orgCode, String root, List<CatalogEntry> out, Set<Long> guard) {
        if (!guard.add(o.id())) {
            return;
        }
        String parent = o.parentId() != null && used.contains(o.parentId()) ? orgCode.apply(o.parentId()) : root;
        out.add(CatalogEntry.of(orgCode.apply(o.id()), o.name()).field("ParentID", parent)
                .field("BusinessGroupID", root));
        for (VideoCatalog.Org child : orgs.values()) {
            if (used.contains(child.id()) && o.id() == (child.parentId() == null ? -1 : child.parentId())) {
                addOrg(c, child, orgs, used, orgCode, root, out, guard);
            }
        }
    }

    private CatalogEntry channelEntry(CascadeConfig c, VideoCatalog.VideoVehicle v, int ch, String code,
                                      String parent, boolean on, Position p) {
        CatalogEntry e = CatalogEntry.of(code, Messages.get("gbcascade.channelName", v.plateNo(), ch))
                .field("Manufacturer", "vehicle-hub")
                .field("Model", "JT/T 1078")
                .field("Owner", "Owner")
                .field("CivilCode", c.codePrefix().substring(0, 6))
                .field("Address", v.plateNo())
                .field("Parental", 0)
                .field("ParentID", parent)
                .field("SafetyWay", 0)
                .field("RegisterWay", 1)
                .field("Secrecy", 0)
                .field("Status", on ? "ON" : "OFF");
        if (p != null && p.located()) {
            e.field("Longitude", String.format(Locale.ROOT, "%.6f", p.lng()))
                    .field("Latitude", String.format(Locale.ROOT, "%.6f", p.lat()));
        }
        // 1078 没有通用的云台指令：报固定枪机，上级不显示云台
        return e.info("PTZType", 3);
    }

    /**
     * 通道编码 → 车辆和通道号。前缀、类型码不是这个上级的，序号不是通道的，车不在范围内、通道号超出，都返回空。
     */
    public Optional<Channel> resolveChannel(CascadeConfig c, String code) {
        if (!matches(c, code, c.channelType())) {
            return Optional.empty();
        }
        Optional<Ref> ref = codes.resolve(GbCascadeCodes.Seq.CHANNEL, GbCascadeCodes.serialOf(code));
        if (ref.isEmpty() || ref.get().kind() != Kind.CHANNEL) {
            return Optional.empty();
        }
        String[] parts = ref.get().refKey().split(":");
        long vehicleId = Long.parseLong(parts[0]);
        int channel = Integer.parseInt(parts[1]);
        return vehicles(c).stream().filter(v -> v.vehicleId() == vehicleId && v.hasChannel(channel))
                .findFirst().map(v -> new Channel(v, channel, code));
    }

    /**
     * 位置订阅这次要发的位置：每辆车的每个通道一条（上级一般按通道记位置）。
     *
     * @param targetId 订阅的 DeviceID：本平台编码、根节点或认不出的发全部；组织 / 车辆节点发它下面的；通道只发这个通道
     */
    public List<PositionEntry> positions(CascadeConfig c, String targetId, Map<Long, Position> latest, Instant now) {
        List<VideoCatalog.VideoVehicle> list = vehicles(c);
        Predicate<VideoCatalog.VideoVehicle> vehicleFilter = v -> true;
        Integer onlyChannel = null;
        if (targetId != null && !targetId.equals(c.localId()) && !targetId.equals(c.rootCode())) {
            int s = GbCascadeCodes.serialOf(targetId);
            if (matches(c, targetId, c.channelType())) {
                Optional<Ref> r = codes.resolve(GbCascadeCodes.Seq.CHANNEL, s);
                if (r.isPresent()) {
                    String[] parts = r.get().refKey().split(":");
                    long vid = Long.parseLong(parts[0]);
                    onlyChannel = Integer.parseInt(parts[1]);
                    vehicleFilter = v -> v.vehicleId() == vid;
                }
            } else if (matches(c, targetId, c.orgType())) {
                Optional<Ref> r = codes.resolve(GbCascadeCodes.Seq.NODE, s);
                if (r.isPresent() && r.get().kind() == Kind.VEHICLE) {
                    long vid = Long.parseLong(r.get().refKey());
                    vehicleFilter = v -> v.vehicleId() == vid;
                } else if (r.isPresent() && r.get().kind() == Kind.ORG) {
                    Set<Long> subtree = subtree(Long.parseLong(r.get().refKey()));
                    vehicleFilter = v -> v.orgId() != null && subtree.contains(v.orgId());
                }
            }
        }
        List<PositionEntry> out = new ArrayList<>();
        for (VideoCatalog.VideoVehicle v : list) {
            Position p = latest.get(v.vehicleId());
            if (p == null || !vehicleFilter.test(v) || p.gpsTime() == null
                    || p.gpsTime().isBefore(now.minus(POSITION_MAX_AGE))) {
                continue;
            }
            for (VideoChannel vc : v.channels()) {
                int ch = vc.no();
                if (onlyChannel != null && onlyChannel != ch) {
                    continue;
                }
                Optional<Integer> serial = codes.find(Kind.CHANNEL, GbCascadeCodes.channelRef(v.vehicleId(), ch));
                if (serial.isEmpty()) {
                    // 还没报过目录的通道，上级不认识，不发
                    continue;
                }
                out.add(new PositionEntry(GbCascadeCodes.code(c.codePrefix(), c.channelType(), serial.get()),
                        p.gpsTime().atZone(zone).toLocalDateTime(), p.lng(), p.lat(), p.speed(), p.direction(),
                        p.altitude()));
            }
        }
        return out;
    }

    private Set<Long> subtree(long orgId) {
        Map<Long, List<Long>> children = new HashMap<>();
        for (VideoCatalog.Org o : videos.orgs()) {
            if (o.parentId() != null) {
                children.computeIfAbsent(o.parentId(), k -> new ArrayList<>()).add(o.id());
            }
        }
        Set<Long> out = new HashSet<>();
        List<Long> todo = new ArrayList<>(List.of(orgId));
        while (!todo.isEmpty()) {
            Long id = todo.remove(todo.size() - 1);
            if (out.add(id)) {
                todo.addAll(children.getOrDefault(id, List.of()));
            }
        }
        return out;
    }

    private static boolean matches(CascadeConfig c, String code, String type) {
        return GbCascadeCodes.serialOf(code) > 0 && code.startsWith(c.codePrefix())
                && code.substring(10, 13).equals(type);
    }
}
