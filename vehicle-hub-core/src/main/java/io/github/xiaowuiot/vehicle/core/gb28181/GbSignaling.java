package io.github.xiaowuiot.vehicle.core.gb28181;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;

import java.util.concurrent.CompletableFuture;

/**
 * GB/T 28181 信令（SPI），由接入模块实现（SIP 服务在接入角色里）；媒体模块点播、平台模块云台控制和刷新目录时调用。
 * <p>
 * 返回的 future 失败时是 {@link BizException}：设备不在线 {@code DEVICE_OFFLINE}、超时 {@code COMMAND_TIMEOUT}、
 * 设备拒绝 {@code COMMAND_REJECTED}。查目录、设备信息只负责发出请求，结果以 {@link GbReport} 事件发到总线上。
 */
public interface GbSignaling {

    boolean online(String deviceId);

    /**
     * 实时点播：让设备把通道的 PS 流推到 {@code target}（流媒体服务器的收流端口）。
     */
    CompletableFuture<GbInvite> invite(String deviceId, String channelId, GbMediaTarget target);

    /** 挂断点播；会话已经不存在时直接完成。 */
    CompletableFuture<Void> bye(String callId);

    CompletableFuture<Void> ptz(String deviceId, String channelId, GbPtz ptz);

    /** 重新查目录，结果见 {@link GbReport.CatalogReceived}。 */
    CompletableFuture<Void> refreshCatalog(String deviceId);

    /** 重新查设备信息，结果见 {@link GbReport.DeviceInfoReceived}。 */
    CompletableFuture<Void> refreshDeviceInfo(String deviceId);

    /** SIP 服务的状态；没有接入角色（或国标接入关闭）时为空。 */
    default java.util.Optional<GbServerStatus> status() {
        return java.util.Optional.empty();
    }

    /** 没有接入角色（或国标接入关闭）时：所有设备都不在线。 */
    GbSignaling NONE = new GbSignaling() {
        @Override
        public boolean online(String deviceId) {
            return false;
        }

        @Override
        public CompletableFuture<GbInvite> invite(String deviceId, String channelId, GbMediaTarget target) {
            return offline();
        }

        @Override
        public CompletableFuture<Void> bye(String callId) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> ptz(String deviceId, String channelId, GbPtz ptz) {
            return offline();
        }

        @Override
        public CompletableFuture<Void> refreshCatalog(String deviceId) {
            return offline();
        }

        @Override
        public CompletableFuture<Void> refreshDeviceInfo(String deviceId) {
            return offline();
        }

        private <T> CompletableFuture<T> offline() {
            return CompletableFuture.failedFuture(new BizException(CommonError.DEVICE_OFFLINE));
        }
    };
}
