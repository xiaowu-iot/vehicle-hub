package io.github.xiaowuiot.vehicle.media.stream;

/**
 * 下发给终端的推流地址。收流端口绑定成功后才知道实际端口（配置 0 时随机分配），所以由收流服务启动后填进来。
 */
public final class MediaEndpoint {

    private final String host;
    private final int publicPort;
    private volatile int livePort;
    private volatile int playbackPort;

    /**
     * @param host       终端能访问到的地址
     * @param publicPort NAT 映射后的端口，0 表示用实际监听端口
     */
    public MediaEndpoint(String host, int publicPort) {
        this.host = host;
        this.publicPort = publicPort;
    }

    public void bound(int livePort, int playbackPort) {
        this.livePort = livePort;
        this.playbackPort = playbackPort;
    }

    public String host() {
        return host;
    }

    public int livePort() {
        return publicPort > 0 ? publicPort : livePort;
    }

    /** 回放和实时共用端口时就是实时端口。 */
    public int playbackPort() {
        return playbackPort > 0 ? playbackPort : livePort();
    }

    public boolean ready() {
        return livePort > 0;
    }
}
