package io.github.xiaowuiot.vehicle.core.model;

import java.time.Instant;

/**
 * 0x0702 驾驶员身份信息。
 *
 * @param state          1 插卡（上班） 2 拔卡（下班）
 * @param time           插拔卡时间
 * @param readResult     IC 卡读取结果，0 成功
 * @param name           驾驶员姓名
 * @param certificateNo  从业资格证编码
 * @param issuer         发证机构
 * @param validUntil     证件有效期（yyyyMMdd）
 * @param idCardNo       身份证号（2019 版）
 */
public record DriverIdentity(int state, Instant time, int readResult, String name, String certificateNo,
                             String issuer, String validUntil, String idCardNo) {
}
