package io.github.xiaowuiot.vehicle.core.video;

import java.util.List;

/**
 * 车辆视频目录（SPI）：哪些车有 1078 视频、几个通道、挂在哪个组织下。由平台模块实现（带缓存），
 * 国标级联生成目录时调用。
 */
public interface VideoCatalog {

    /**
     * 一个组织。
     *
     * @param parentId 上级组织，顶级为空
     */
    record Org(long id, String name, Long parentId) {
    }

    /**
     * 一辆有视频的车。
     *
     * @param terminalId 主终端的终端号
     * @param channels   视频通道，按通道号排序（终端上配置的优先，其次终端型号，都没配按 1~4 路）；通道号可以不连续
     */
    record VideoVehicle(long vehicleId, String plateNo, Long orgId, String terminalId, List<VideoChannel> channels) {

        public VideoVehicle {
            channels = List.copyOf(channels);
        }

        public boolean hasChannel(int no) {
            return channels.stream().anyMatch(c -> c.no() == no);
        }
    }

    /** 全部组织 */
    List<Org> orgs();

    /** 绑了主终端、有视频的车（终端上配成没有视频通道的不算） */
    List<VideoVehicle> vehicles();

    /** 没有平台模块时：没有车 */
    VideoCatalog NONE = new VideoCatalog() {
        @Override
        public List<Org> orgs() {
            return List.of();
        }

        @Override
        public List<VideoVehicle> vehicles() {
            return List.of();
        }
    };
}
