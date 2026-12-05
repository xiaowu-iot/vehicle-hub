package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.monitor.VehicleIndex;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.Comparator;
import java.util.Locale;

/**
 * 工具参数里的「哪辆车」：车辆 ID、车牌、终端号三选一，统一解析成终端身份，并按当前用户做数据权限检查。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class VehicleLocator {

    private final DeviceDirectory directory;
    private final VehicleIndex vehicles;
    private final AccessGuard guard;

    /**
     * @param device    终端身份（车辆没绑终端时只有车辆信息，terminalId 为空）
     * @param vehicleId 车辆 ID，未绑车的终端为空
     */
    public record Target(DeviceRef device, Long vehicleId, String plateNo, String terminalId) {

        public String display() {
            return plateNo != null && !plateNo.isBlank() ? plateNo : terminalId;
        }
    }

    /** 给工具 schema 加上三选一的定位参数。 */
    public static Schemas.Builder targetParams(Schemas.Builder b) {
        return b.integer("vehicleId", "车辆 ID", 1, Long.MAX_VALUE)
                .string("plateNo", "车牌号，如 粤B12345", 16)
                .string("terminalId", "终端号（808 终端手机号）", 20);
    }

    public Target locate(JsonNode args) {
        if (args.hasNonNull("terminalId") && !args.get("terminalId").asString("").isBlank()) {
            String terminalId = args.get("terminalId").asString().strip();
            guard.checkTerminal(terminalId);
            DeviceRef ref = directory.resolve(terminalId);
            return new Target(ref, ref.vehicleId(), ref.plateNo(), terminalId);
        }
        Long vehicleId = args.hasNonNull("vehicleId") ? args.get("vehicleId").asLong() : null;
        if (vehicleId == null && args.hasNonNull("plateNo")) {
            String plate = args.get("plateNo").asString("").strip().toUpperCase(Locale.ROOT);
            vehicleId = vehicles.all().stream()
                    .filter(v -> v.plateNo() != null && v.plateNo().toUpperCase(Locale.ROOT).equals(plate))
                    .filter(v -> guard.orgFilter().test(v.orgId()))
                    .min(Comparator.comparingLong(VehicleIndex.VehicleBrief::id))
                    .map(VehicleIndex.VehicleBrief::id)
                    .orElseThrow(() -> BizException.i18n(AiError.TARGET_NOT_FOUND, "ai.locator.plateMissing", plate));
        }
        if (vehicleId == null) {
            throw BizException.badRequest(Messages.get("ai.locator.specify"));
        }
        guard.checkVehicle(vehicleId);
        VehicleIndex.VehicleBrief brief = vehicles.get(vehicleId);
        if (brief == null) {
            throw BizException.i18n(AiError.TARGET_NOT_FOUND, "ai.locator.vehicleMissing", String.valueOf(vehicleId));
        }
        DeviceRef ref = directory.findByVehicle(vehicleId).orElse(null);
        return new Target(ref, vehicleId, brief.plateNo(), ref == null ? null : ref.terminalId());
    }

    /** 接口参数版本。 */
    public Target locate(Long vehicleId, String plateNo, String terminalId) {
        ObjectNode args = JsonNodeFactory.instance.objectNode();
        if (vehicleId != null) {
            args.put("vehicleId", vehicleId);
        }
        if (plateNo != null) {
            args.put("plateNo", plateNo);
        }
        if (terminalId != null) {
            args.put("terminalId", terminalId);
        }
        return locate(args);
    }

    /** 下发指令类工具要求车辆绑了终端。 */
    public Target locateTerminal(JsonNode args) {
        Target t = locate(args);
        if (t.terminalId() == null) {
            throw BizException.i18n(AiError.TARGET_NOT_FOUND, "ai.locator.noTerminal", t.display());
        }
        return t;
    }
}
