package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 国标编码序号的分配和查找。20 位编码 = 编码前缀 10 位 + 类型码 3 位 + 网络标识 1 位（0）+ 序号 6 位；
 * 前缀和类型码按上级配置，序号在这里分配、存库：
 * <ul>
 *   <li>第一次用到时分配下一个序号，之后永远不变（改车牌、换组织、换终端都不变）；删了的车不回收，旧编码不会给到别的车；</li>
 *   <li>组织和车辆两种目录节点共用一个序号空间（默认类型码都是虚拟组织），通道单独一个；每个空间最多 999999 个；</li>
 *   <li>和上级无关：同一辆车在不同上级那里序号相同。</li>
 * </ul>
 * 全部序号常驻内存（一辆车几个通道，几万辆车也就几十万条）。多个互联节点同时分配撞了唯一索引时重新加载再分配。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
public class GbCascadeCodes {

    public static final int MAX_SERIAL = 999_999;

    /** 编码对应的东西 */
    public enum Kind {
        ORG(Seq.NODE), VEHICLE(Seq.NODE), CHANNEL(Seq.CHANNEL);

        final Seq seq;

        Kind(Seq seq) {
            this.seq = seq;
        }
    }

    /** 序号空间 */
    public enum Seq {
        NODE, CHANNEL
    }

    /** 一个序号对应的东西 */
    public record Ref(Kind kind, String refKey) {
    }

    private final GbCascadeCodeRepository repo;
    private final TransactionTemplate tx;
    private final Map<String, Integer> serials = new HashMap<>();
    private final Map<String, Ref> refs = new HashMap<>();
    private boolean loaded;

    public GbCascadeCodes(GbCascadeCodeRepository repo, TransactionTemplate tx) {
        this.repo = repo;
        this.tx = tx;
    }

    /** 拼编码：前缀 10 位 + 类型码 3 位 + 网络标识 0 + 序号 6 位 */
    public static String code(String prefix, String type, int serial) {
        return prefix + type + "0" + String.format("%06d", serial);
    }

    /** 编码最后 6 位的序号，不是 20 位数字返回 -1 */
    public static int serialOf(String code) {
        if (code == null || code.length() != 20 || !code.chars().allMatch(Character::isDigit)) {
            return -1;
        }
        return Integer.parseInt(code.substring(14));
    }

    public static String vehicleRef(long vehicleId) {
        return String.valueOf(vehicleId);
    }

    public static String channelRef(long vehicleId, int channel) {
        return vehicleId + ":" + channel;
    }

    /** 已分配的序号，没有为空（不分配） */
    public synchronized Optional<Integer> find(Kind kind, String refKey) {
        ensureLoaded();
        return Optional.ofNullable(serials.get(key(kind, refKey)));
    }

    /** 序号对应的东西 */
    public synchronized Optional<Ref> resolve(Seq seq, int serial) {
        ensureLoaded();
        return Optional.ofNullable(refs.get(seq + "|" + serial));
    }

    /** 取序号，没有就分配 */
    public int serial(Kind kind, String refKey) {
        return ensure(List.of(new Ref(kind, refKey))).get(key(kind, refKey));
    }

    /**
     * 一批东西的序号，没有的一次性分配（一个事务）。返回「kind|refKey → 序号」。
     */
    public Map<String, Integer> ensure(Collection<Ref> wanted) {
        for (int attempt = 0; ; attempt++) {
            try {
                return doEnsure(wanted);
            } catch (DataIntegrityViolationException e) {
                // 别的节点刚分配过：重新加载后再来
                synchronized (this) {
                    loaded = false;
                }
                if (attempt >= 2) {
                    throw e;
                }
            }
        }
    }

    private synchronized Map<String, Integer> doEnsure(Collection<Ref> wanted) {
        ensureLoaded();
        Map<String, Integer> out = new HashMap<>();
        Set<Ref> missing = new LinkedHashSet<>();
        for (Ref r : wanted) {
            Integer s = serials.get(key(r.kind(), r.refKey()));
            if (s != null) {
                out.put(key(r.kind(), r.refKey()), s);
            } else {
                missing.add(r);
            }
        }
        if (missing.isEmpty()) {
            return out;
        }
        Map<Seq, Integer> next = new HashMap<>();
        List<GbCascadeCode> rows = new ArrayList<>();
        for (Ref r : missing) {
            int serial = next.computeIfAbsent(r.kind().seq, this::maxInMemory) + 1;
            if (serial > MAX_SERIAL) {
                throw BizException.i18n(IntegrationError.INVALID_CONFIG, "gbcascade.code.exhausted", r.kind().seq);
            }
            next.put(r.kind().seq, serial);
            GbCascadeCode c = new GbCascadeCode();
            c.setSeq(r.kind().seq.name());
            c.setKind(r.kind().name());
            c.setRefKey(r.refKey());
            c.setSerial(serial);
            rows.add(c);
        }
        tx.executeWithoutResult(s -> repo.saveAllAndFlush(rows));
        for (GbCascadeCode c : rows) {
            put(c);
            out.put(c.getKind() + "|" + c.getRefKey(), c.getSerial());
        }
        log.info("国标级联：新分配 {} 个编码序号", rows.size());
        return out;
    }

    private int maxInMemory(Seq seq) {
        int max = 0;
        for (Map.Entry<String, Ref> e : refs.entrySet()) {
            if (e.getKey().startsWith(seq + "|")) {
                max = Math.max(max, Integer.parseInt(e.getKey().substring(seq.name().length() + 1)));
            }
        }
        return max;
    }

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        serials.clear();
        refs.clear();
        List<GbCascadeCode> all = tx.execute(s -> repo.findAll());
        if (all != null) {
            all.forEach(this::put);
        }
        loaded = true;
    }

    private void put(GbCascadeCode c) {
        Kind kind;
        Seq seq;
        try {
            kind = Kind.valueOf(c.getKind());
            seq = Seq.valueOf(c.getSeq());
        } catch (IllegalArgumentException e) {
            return;
        }
        serials.put(key(kind, c.getRefKey()), c.getSerial());
        refs.put(seq + "|" + c.getSerial(), new Ref(kind, c.getRefKey()));
    }

    static String key(Kind kind, String refKey) {
        return kind + "|" + refKey;
    }
}
