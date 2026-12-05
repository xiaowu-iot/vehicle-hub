package io.github.xiaowuiot.vehicle.platform.device;

import java.util.Collection;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 台账变更通知（Spring 应用事件，事务提交后处理）：带上受影响的全部键（改之前和改之后的），终端目录据此精确失效。
 *
 * @param plates 车牌键，格式见 {@link #plateKey(String, Integer)}
 */
public record DirectoryChanged(Set<String> terminalIds, Set<Long> vehicleIds, Set<String> vins, Set<String> plates) {

    public DirectoryChanged {
        terminalIds = Set.copyOf(terminalIds);
        vehicleIds = Set.copyOf(vehicleIds);
        vins = Set.copyOf(vins);
        plates = Set.copyOf(plates);
    }

    public static String plateKey(String plateNo, Integer plateColor) {
        return plateNo + "|" + (plateColor == null ? "*" : plateColor);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 收集受影响的键，null 自动忽略。 */
    public static final class Builder {
        private final Set<String> terminalIds = new HashSet<>();
        private final Set<Long> vehicleIds = new HashSet<>();
        private final Set<String> vins = new HashSet<>();
        private final Set<String> plates = new HashSet<>();

        public Builder terminal(String terminalId) {
            if (terminalId != null) {
                terminalIds.add(terminalId);
            }
            return this;
        }

        public Builder terminals(Collection<String> ids) {
            ids.stream().filter(Objects::nonNull).forEach(terminalIds::add);
            return this;
        }

        public Builder vehicle(Long vehicleId) {
            if (vehicleId != null) {
                vehicleIds.add(vehicleId);
            }
            return this;
        }

        public Builder vin(String vin) {
            if (vin != null) {
                vins.add(vin);
            }
            return this;
        }

        /** 同时登记「车牌 + 颜色」和「只有车牌」两个键（809 请求可能不带颜色）。 */
        public Builder plate(String plateNo, Integer plateColor) {
            if (plateNo != null) {
                plates.add(plateKey(plateNo, plateColor));
                plates.add(plateKey(plateNo, null));
            }
            return this;
        }

        public DirectoryChanged build() {
            return new DirectoryChanged(terminalIds, vehicleIds, vins, plates);
        }
    }
}
