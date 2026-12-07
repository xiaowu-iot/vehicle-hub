package io.github.xiaowuiot.vehicle.media.gb28181;

import java.util.HashSet;
import java.util.Set;

/**
 * 点播 SSRC：10 位十进制，第 1 位 0（实时），第 2~6 位取 SIP 域的第 4~8 位，后 4 位是序号；正在用的不重复。
 */
final class GbSsrcPool {

    private static final int RANGE = 10000;

    private final Set<String> inUse = new HashSet<>();
    private int next = 1;

    synchronized String allocate(String domain) {
        String d = domain == null ? "" : domain.replaceAll("\\D", "");
        d = (d + "00000000").substring(0, 8);
        for (int i = 0; i < RANGE; i++) {
            int seq = next;
            next = next % (RANGE - 1) + 1;
            String ssrc = "0" + d.substring(3, 8) + "%04d".formatted(seq);
            if (inUse.add(ssrc)) {
                return ssrc;
            }
        }
        throw new IllegalStateException("SSRC 已用完");
    }

    synchronized void release(String ssrc) {
        inUse.remove(ssrc);
    }

    synchronized int size() {
        return inUse.size();
    }
}
