package io.github.xiaowuiot.vehicle.media;

import io.github.xiaowuiot.vehicle.core.config.ProxyProtocolProperties;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import io.github.xiaowuiot.vehicle.media.talk.TalkCodec;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

/**
 * 媒体模块配置 {@code vh.media.*}。默认值即开箱配置：收流 7810，浏览器经 Web 端口拉流，不需要额外开放端口。
 */
@Data
@ConfigurationProperties(prefix = "vh.media")
public class MediaProperties {

    /** 1078 收流端口（TCP），实时、对讲、回放共用。 */
    private int port = 7810;

    /**
     * 回放单独的收流端口，0 表示和 {@link #port} 共用。共用时按「哪一路在等推流」区分实时和回放；
     * 同一通道同时看实时和回放、终端又不区分连接时，配一个单独端口最稳。
     */
    private int playbackPort = 0;

    /**
     * 回放按录像时间收流：终端把录像推得比正常播放快时，平台放慢接收，画面按正常速度播。
     * 终端的录像时间戳不对、开着反而变慢时可以关掉。
     */
    private boolean playbackPacing = true;

    /** 监听地址，空表示所有网卡。 */
    private String bindAddress;

    /** 收流端口前面有 HAProxy / 云负载均衡（TLS 卸载）时打开，从 PROXY 头拿设备真实地址。默认关闭。 */
    private ProxyProtocolProperties proxyProtocol = new ProxyProtocolProperties();

    /** 下发给终端的媒体服务地址，空则取 {@code vh.public-host}。 */
    private String publicHost;

    /** 下发给终端的端口（NAT 映射后端口不同时填），0 表示就用监听端口。 */
    private int publicPort = 0;

    /** 1078 包里 SIM 卡号的字节数：6 或 10，0 表示自动识别。 */
    private int simLength = 0;

    /** 最后一个观看者离开后多久关流（下发 0x9102 / 0x9202）。 */
    private Duration idleTimeout = Duration.ofSeconds(30);

    /** 下发推流请求后终端多久没推上来算失败；推流断开后等终端重连也是这个时长。 */
    private Duration publishTimeout = Duration.ofSeconds(20);

    /** 推流连接多久没数据就断开。 */
    private Duration readTimeout = Duration.ofSeconds(30);

    /**
     * 等终端应答 0x9101 / 0x9201 / 0x9205 的超时。有的终端先去连推流地址，连上或连不上之后才回应答，
     * 连不上时要等 TCP 连接超时，10 秒常常不够。
     */
    private Duration commandTimeout = Duration.ofSeconds(15);

    /**
     * 国标级联点播从收到上级 INVITE 到开好发送端最多等多久（终端应答 + 推流 + ZLMediaKit 出流）。
     * 要比上级等 INVITE 应答的时间短，常见上级是 10 秒左右。
     */
    private Duration cascadeTimeout = Duration.ofSeconds(8);

    /** 播放 / 对讲令牌有效期。令牌只在建立连接时校验，看到一半过期不会断。 */
    private Duration tokenTtl = Duration.ofMinutes(10);

    /** 单路流最多同时观看人数（含对讲）。 */
    private int maxViewersPerStream = 50;

    /** 本节点同时存在的流（含等推流的）上限，防止带宽被打满。 */
    private int maxStreams = 200;

    /** 每个观看者的发送缓冲上限，超过后丢帧到下一个关键帧，慢的观看者不拖累别人。 */
    private DataSize viewerBuffer = DataSize.ofMegabytes(2);

    /**
     * 返回给浏览器的播放地址前缀，空表示相对路径（和页面同源，走 Web 端口）。
     * 媒体节点单独部署、经网关转发时填完整地址，例如 {@code https://media.example.com}。
     */
    private String playBaseUrl = "";

    private Talk talk = new Talk();

    private Relay relay = new Relay();

    private Forward forward = new Forward();

    /** GB/T 28181 点播（收流交给 ZLMediaKit，连接参数和视频转发共用） */
    private Gb28181 gb28181 = new Gb28181();

    @Data
    public static class Talk {
        /** 是否允许双向对讲。 */
        private boolean enabled = true;
        /** 对讲通道，按标准一般是 36。 */
        private int channel = 36;
        /** 下发给终端的声音编码，AUTO 表示跟终端上行的格式一致（没收到过时用 G.711A）。 */
        private TalkCodec codec = TalkCodec.AUTO;
        /** 下发的声音带不带海思头（00 01 长度/2 00），终端播出来是杂音时试试关掉。 */
        private boolean hisiHeader = true;
    }

    @Data
    public static class Relay {
        /** 是否把每路流用 RTMP 转推到 ZLMediaKit / SRS。 */
        private boolean enabled = false;
        /** 转推地址模板，{streamId} 换成流标识。 */
        private String url = "rtmp://127.0.0.1:1935/live/{streamId}";
        /** 回放也转推。 */
        private boolean playback = false;
        /** 转推声音。网页 FLV / HLS 播放器不认 G.711，只要画面时关掉。 */
        private boolean audio = true;
        /** 流媒体服务器上的播放地址模板（返回给前端），空表示不返回。 */
        private String flvUrl;
        private String hlsUrl;
        private String webrtcUrl;
    }

    /**
     * 视频转发给第三方（经 ZLMediaKit 出 HTTP-FLV、HLS、RTSP、RTMP、WebRTC）。这里是默认值：启用了平台角色时
     * 以后台「视频转发」页面的设置为准（存在系统设置里），页面上没填的项才用这里的值。
     */
    @Data
    public static class Forward {
        /** 是否启用。 */
        private boolean enabled = false;
        /** ZLMediaKit 的 HTTP 接口地址（平台访问它用，一般是内网地址），例如 http://127.0.0.1:8099。 */
        private String apiUrl = "";
        /** ZLMediaKit 的接口密钥（config.ini 里的 api.secret）。 */
        private String apiSecret = "";
        /** 回调密钥：ZLMediaKit 回调平台时带在地址的 secret 参数里，没配置时拒绝所有回调。 */
        private String hookSecret = "";
        /** 允许回调的来源 IP / 网段，逗号分隔，空表示不限（只凭回调密钥）。 */
        private String hookAllowedIps = "";
        /** ZLMediaKit 访问平台的地址（写入回调配置用），例如 http://vehicle-hub:8086。 */
        private String hookBaseUrl = "";
        /** ZLMediaKit 上的应用名。 */
        private String app = "live";
        /** 推流地址模板，{app}、{stream} 换成应用名和流名。 */
        private String pushUrl = "rtmp://127.0.0.1:1935/{app}/{stream}";
        /** 对外提供的格式，见 ForwardFormat。 */
        private String formats = "FLV,HLS";
        /** 第三方看到的 HTTP 地址前缀（FLV、HLS、fMP4、TS、WebRTC 共用），空则用接口地址。 */
        private String httpBaseUrl = "";
        /** 第三方看到的 RTSP 地址前缀，例如 rtsp://media.example.com:554，空则不提供 RTSP。 */
        private String rtspBaseUrl = "";
        /** 第三方看到的 RTMP 地址前缀，例如 rtmp://media.example.com:1935，空则不提供 RTMP。 */
        private String rtmpBaseUrl = "";
        /** 转发用的码流。 */
        private StreamType streamType = StreamType.SUB;
        /** 转发声音。终端多是 G.711 / ADPCM，网页播放器不认，只要画面时关掉。 */
        private boolean audio = false;
        /** ZLMediaKit 报告没人看之后再等多久停流（期间有人再来直接出画面）。 */
        private Duration grace = Duration.ofSeconds(30);
        /** 播放地址里令牌的有效期，只在建立播放连接时校验。 */
        private Duration tokenTtl = Duration.ofHours(1);
    }

    /**
     * 国标点播。ZLMediaKit 的接口地址、密钥、回调密钥、对外地址、宽限期、令牌有效期都和视频转发共用；
     * 收流地址、传输方式页面「国标接入」里改过的以页面为准（系统设置 {@code gb28181.*}）。
     */
    @Data
    public static class Gb28181 {
        private boolean enabled = true;
        /** 设备推流的目标地址（ZLMediaKit 对设备可达的地址，NAT 后面填公网地址），写进 SDP；空表示用 vh.public-host */
        private String mediaIp = "";
        /** 推流方式：UDP 或 TCP_PASSIVE（设备主动连 ZLMediaKit 推流） */
        private String streamTransport = "UDP";
        /** 国标流在 ZLMediaKit 上的应用名 */
        private String app = "rtp";
        /** 生成 SSRC 用的 SIP 域（取第 4~8 位），和接入的 SIP 域一致即可 */
        private String domain = "3402000000";
        /** 从发 INVITE 到 ZLMediaKit 上出画面最多等多久，之后再加宽限期 */
        private Duration startupTimeout = Duration.ofSeconds(20);
    }
}
