package io.github.xiaowuiot.vehicle.media.stream;

/**
 * 推流者：终端推上来的一条 1078 连接（上的一个通道）。对讲时平台的声音也从这条连接发回终端。
 */
public interface Publisher {

    /** 终端地址 ip:port，展示用。 */
    String remoteAddress();

    /**
     * 往终端发一包音频（对讲下行），不阻塞；连接写不动时丢弃并返回 false。
     *
     * @param payloadType 1078 负载类型（6 G.711A、7 G.711U、26 ADPCMA）
     */
    boolean sendAudio(int payloadType, byte[] payload);

    /** 切换回放收流的快慢，不阻塞；不是回放的流忽略。 */
    default void pace(PlaybackPace pace) {
    }

    /** 断开（被新连接顶替、流被关闭）。可以重复调用。 */
    void kick(String reason);
}
