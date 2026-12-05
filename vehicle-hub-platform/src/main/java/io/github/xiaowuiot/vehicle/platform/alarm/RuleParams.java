package io.github.xiaowuiot.vehicle.platform.alarm;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Set;

/**
 * 报警规则参数：每种规则一个 record，封闭层次。存库时连同 {@code type} 序列化成 JSON，
 * 引擎里用 {@code switch} 模式匹配逐种判断——新增一种规则时编译器会指出所有要补的地方。
 * <p>
 * 分量用包装类型：Jackson 3 默认不允许把缺失值映射成基本类型。紧凑构造器补默认值，取值范围在 {@link #validate()} 里检查，
 * 这样校验失败能把具体原因返回给前端，而不是一句「请求体格式不正确」。
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = RuleParams.Overspeed.class, name = "OVERSPEED"),
        @JsonSubTypes.Type(value = RuleParams.Fatigue.class, name = "FATIGUE"),
        @JsonSubTypes.Type(value = RuleParams.OfflineTimeout.class, name = "OFFLINE_TIMEOUT"),
        @JsonSubTypes.Type(value = RuleParams.ParkingTimeout.class, name = "PARKING_TIMEOUT"),
        @JsonSubTypes.Type(value = RuleParams.FenceInOut.class, name = "FENCE_IN_OUT"),
        @JsonSubTypes.Type(value = RuleParams.FenceOverspeed.class, name = "FENCE_OVERSPEED"),
        @JsonSubTypes.Type(value = RuleParams.FenceStay.class, name = "FENCE_STAY"),
        @JsonSubTypes.Type(value = RuleParams.RouteDeviation.class, name = "ROUTE_DEVIATION")
})
@Schema(description = "规则参数，type 决定其余字段", discriminatorProperty = "type")
public sealed interface RuleParams {

    /** 规则类型名，与 JSON 里的 type 一致，也存在规则表的 rule_type 列。 */
    @JsonIgnore
    default String typeName() {
        return switch (this) {
            case Overspeed x -> "OVERSPEED";
            case Fatigue x -> "FATIGUE";
            case OfflineTimeout x -> "OFFLINE_TIMEOUT";
            case ParkingTimeout x -> "PARKING_TIMEOUT";
            case FenceInOut x -> "FENCE_IN_OUT";
            case FenceOverspeed x -> "FENCE_OVERSPEED";
            case FenceStay x -> "FENCE_STAY";
            case RouteDeviation x -> "ROUTE_DEVIATION";
        };
    }

    /** 引用的围栏；空表示车辆绑定的全部围栏（非围栏规则恒为空）。 */
    @JsonIgnore
    default Set<Long> referencedFences() {
        return switch (this) {
            case FenceInOut x -> x.fenceIds();
            case FenceOverspeed x -> x.fenceIds();
            case FenceStay x -> x.fenceIds();
            case RouteDeviation x -> x.fenceIds();
            default -> Set.of();
        };
    }

    /** 是否要用到车辆当前在哪些围栏里。 */
    @JsonIgnore
    default boolean usesFences() {
        return switch (this) {
            case FenceInOut x -> true;
            case FenceOverspeed x -> true;
            case FenceStay x -> true;
            case RouteDeviation x -> true;
            default -> false;
        };
    }

    void validate();

    /**
     * 超速：速度持续超过限速 durationSeconds 秒报警，降到「限速 − 回差」以下结束。
     *
     * @param speedLimit      限速 km/h
     * @param useVehicleLimit 车辆设置了自己的限速时优先用车辆的
     */
    @Schema(description = "超速")
    record Overspeed(Integer speedLimit, Boolean useVehicleLimit, Integer durationSeconds) implements RuleParams {
        public Overspeed {
            speedLimit = speedLimit == null ? 0 : speedLimit;
            useVehicleLimit = Boolean.TRUE.equals(useVehicleLimit);
            durationSeconds = durationSeconds == null ? 0 : durationSeconds;
        }

        public void validate() {
            check(speedLimit >= 1 && speedLimit <= 300, "platform.rule.speedLimitRange");
            check(durationSeconds >= 0 && durationSeconds <= 3600, "platform.rule.durationRange");
        }
    }

    /**
     * 疲劳驾驶：连续驾驶超过 maxDrivingMinutes 报警；中途停车休息满 minRestMinutes 才重新计时。
     *
     * @param movingSpeed 速度不低于它算在行驶，默认 5 km/h
     */
    @Schema(description = "疲劳驾驶")
    record Fatigue(Integer maxDrivingMinutes, Integer minRestMinutes, Double movingSpeed) implements RuleParams {
        public Fatigue {
            maxDrivingMinutes = maxDrivingMinutes == null || maxDrivingMinutes == 0 ? 240 : maxDrivingMinutes;
            minRestMinutes = minRestMinutes == null || minRestMinutes == 0 ? 20 : minRestMinutes;
            movingSpeed = movingSpeed == null || movingSpeed == 0 ? 5.0 : movingSpeed;
        }

        public void validate() {
            check(maxDrivingMinutes >= 10 && maxDrivingMinutes <= 24 * 60, "platform.rule.drivingRange");
            check(minRestMinutes >= 1 && minRestMinutes <= 600, "platform.rule.restRange");
            check(movingSpeed > 0 && movingSpeed <= 60, "platform.rule.movingSpeedRange");
        }
    }

    /** 离线超时：终端离线超过 timeoutMinutes 报警，重新上线结束。 */
    @Schema(description = "离线超时")
    record OfflineTimeout(Integer timeoutMinutes) implements RuleParams {
        public OfflineTimeout {
            timeoutMinutes = timeoutMinutes == null ? 0 : timeoutMinutes;
        }

        public void validate() {
            check(timeoutMinutes >= 1 && timeoutMinutes <= 30 * 24 * 60, "platform.rule.offlineRange");
        }
    }

    /**
     * 超时停车：停车（速度低于 1 km/h）超过 maxMinutes 报警，开动结束。
     *
     * @param accOnOnly 只算 ACC 开着的停车（怠速）
     */
    @Schema(description = "超时停车")
    record ParkingTimeout(Integer maxMinutes, Boolean accOnOnly) implements RuleParams {
        public ParkingTimeout {
            maxMinutes = maxMinutes == null ? 0 : maxMinutes;
            accOnOnly = Boolean.TRUE.equals(accOnOnly);
        }

        public void validate() {
            check(maxMinutes >= 1 && maxMinutes <= 7 * 24 * 60, "platform.rule.parkingRange");
        }
    }

    /**
     * 进出围栏：从外面进入（或从里面出去）时报警，持续到车辆离开（或回到）围栏。规则生效后的第一个点只建立基准，不报警。
     *
     * @param fenceIds 围栏，空表示车辆绑定的全部围栏
     */
    @Schema(description = "进出围栏")
    record FenceInOut(Set<Long> fenceIds, Boolean alarmOnEnter, Boolean alarmOnExit) implements RuleParams {
        public FenceInOut {
            alarmOnEnter = Boolean.TRUE.equals(alarmOnEnter);
            alarmOnExit = Boolean.TRUE.equals(alarmOnExit);
            fenceIds = fenceIds == null ? Set.of() : Set.copyOf(fenceIds);
        }

        public void validate() {
            check(alarmOnEnter || alarmOnExit, "platform.rule.enterOrExit");
        }
    }

    /**
     * 区域内超速。
     *
     * @param speedLimit 限速 km/h，空表示用围栏自己的限速（围栏没设限速则不判断）
     */
    @Schema(description = "区域内超速")
    record FenceOverspeed(Set<Long> fenceIds, Integer speedLimit, Integer durationSeconds) implements RuleParams {
        public FenceOverspeed {
            durationSeconds = durationSeconds == null ? 0 : durationSeconds;
            fenceIds = fenceIds == null ? Set.of() : Set.copyOf(fenceIds);
        }

        public void validate() {
            check(speedLimit == null || speedLimit >= 1 && speedLimit <= 300, "platform.rule.speedLimitRange");
            check(durationSeconds >= 0 && durationSeconds <= 3600, "platform.rule.durationRange");
        }
    }

    /** 区域内停留超时：在围栏里待了超过 maxMinutes 报警，离开结束。 */
    @Schema(description = "区域内停留超时")
    record FenceStay(Set<Long> fenceIds, Integer maxMinutes) implements RuleParams {
        public FenceStay {
            maxMinutes = maxMinutes == null ? 0 : maxMinutes;
            fenceIds = fenceIds == null ? Set.of() : Set.copyOf(fenceIds);
        }

        public void validate() {
            check(maxMinutes >= 1 && maxMinutes <= 7 * 24 * 60, "platform.rule.stayRange");
        }
    }

    /**
     * 偏离路线：不在任何一条（生效中的）路线围栏的宽度范围内，持续 durationSeconds 秒报警，回到路线结束。
     *
     * @param fenceIds 路线围栏，空表示车辆绑定的全部路线
     */
    @Schema(description = "偏离路线")
    record RouteDeviation(Set<Long> fenceIds, Integer durationSeconds) implements RuleParams {
        public RouteDeviation {
            durationSeconds = durationSeconds == null ? 0 : durationSeconds;
            fenceIds = fenceIds == null ? Set.of() : Set.copyOf(fenceIds);
        }

        public void validate() {
            check(durationSeconds >= 0 && durationSeconds <= 3600, "platform.rule.durationRange");
        }
    }

    private static void check(boolean ok, String key) {
        if (!ok) {
            throw BizException.i18n(PlatformError.RULE_INVALID, key);
        }
    }
}
