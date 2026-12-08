package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.media.MediaError;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

/**
 * ZLMediaKit HTTP 接口（{@code /index/api/*}）的最小客户端：读配置、写回调配置、查某个应用下各路流的观看人数。
 * <p>
 * 地址是管理员配置的内网地址，仍然只接受 http / https、不带账号密码和参数，连接 3 秒、整个请求 5 秒超时。
 * 接口统一返回 HTTP 200 + {@code {"code":0,...}}，code 非 0 即失败（-100 密钥不对、-300 参数不对……）。
 * 密钥放在查询参数 {@code secret} 里（ZLMediaKit 的约定），所以日志里从不打印请求地址。
 */
public class ZlmClient {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient http;
    private final JsonMapper json;

    public ZlmClient(JsonMapper json) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build(), json);
    }

    ZlmClient(HttpClient http, JsonMapper json) {
        this.http = http;
        this.json = json;
    }

    /** {@code getServerConfig}：全部配置项，键是「段.键」（如 hook.on_play），值统一成字符串。不含 api.secret。 */
    public Map<String, String> serverConfig(String apiUrl, String secret) {
        JsonNode data = call(apiUrl, "getServerConfig", secret, Map.of()).path("data");
        JsonNode first = data.isArray() && !data.isEmpty() ? data.get(0) : data;
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : first.properties()) {
            out.put(e.getKey(), text(e.getValue()));
        }
        return out;
    }

    /** {@code setServerConfig}：改配置并写回 config.ini，返回实际变化的项数。只能改已有的键。 */
    public int setServerConfig(String apiUrl, String secret, Map<String, String> values) {
        return call(apiUrl, "setServerConfig", secret, values).path("changed").asInt(0);
    }

    /**
     * {@code getMediaList?app=}：这个应用下每路流的观看人数。同一路流按协议（rtsp、rtmp、hls……）各有一条，
     * 取各条 totalReaderCount（全部协议合计）的最大值；没有这个字段的老版本把各条 readerCount 加起来。
     */
    public Map<String, Integer> readers(String apiUrl, String secret, String app) {
        JsonNode data = call(apiUrl, "getMediaList", secret, Map.of("app", app)).path("data");
        Map<String, Integer> total = new HashMap<>();
        Map<String, Integer> sum = new HashMap<>();
        if (data.isArray()) {
            for (JsonNode item : data) {
                String stream = text(item.path("stream"));
                if (stream.isEmpty()) {
                    continue;
                }
                if (item.path("totalReaderCount").isNumber()) {
                    total.merge(stream, item.path("totalReaderCount").asInt(), Math::max);
                }
                sum.merge(stream, item.path("readerCount").asInt(0), Integer::sum);
            }
        }
        sum.putAll(total);
        return sum;
    }

    /**
     * {@code openRtpServer}：为一路国标流开一个 RTP 收流端口（端口从 rtp_proxy.port_range 里随机分配），
     * 收到的 PS 流以 {@code app/streamId} 发布。返回实际端口。同名的收流端口已存在时 ZLMediaKit 返回失败。
     *
     * @param tcpMode 0 只收 UDP，1 TCP 被动（设备连上来推），2 TCP 主动
     */
    public int openRtpServer(String apiUrl, String secret, String app, String streamId, int tcpMode) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("port", "0");
        params.put("tcp_mode", String.valueOf(tcpMode));
        params.put("stream_id", streamId);
        params.put("app", app);
        int port = call(apiUrl, "openRtpServer", secret, params).path("port").asInt(0);
        if (port <= 0) {
            throw BizException.i18n(MediaError.ZLM_FAILED, "media.forward.zlm.badResponse");
        }
        return port;
    }

    /** {@code closeRtpServer}：关闭收流端口（流随之结束），返回是否真的关了一个。 */
    public boolean closeRtpServer(String apiUrl, String secret, String app, String streamId) {
        return call(apiUrl, "closeRtpServer", secret, Map.of("stream_id", streamId, "app", app))
                .path("hit").asInt(0) > 0;
    }

    /** {@code getRtpInfo}：这路流是否已经收到 RTP。 */
    public boolean rtpReceiving(String apiUrl, String secret, String app, String streamId) {
        return call(apiUrl, "getRtpInfo", secret, Map.of("stream_id", streamId, "app", app))
                .path("exist").asBoolean(false);
    }

    /** {@code getMediaList?app=&stream=}：这路流现在是否在 ZLMediaKit 上（有人推上来了）。 */
    public boolean streamOnline(String apiUrl, String secret, String app, String stream) {
        JsonNode data = call(apiUrl, "getMediaList", secret, Map.of("app", app, "stream", stream)).path("data");
        return data.isArray() && !data.isEmpty();
    }

    /**
     * {@code startSendRtp}：把 {@code app/stream} 封成 PS、按 RTP 推给对方（国标级联）。返回本地端口。
     *
     * @param ssrc 对方要求的 SSRC（十进制），同一路流里一个 SSRC 是一个发送端
     * @param udp  true 走 UDP；false 走 TCP，由 ZLMediaKit 主动连过去
     */
    public int startSendRtp(String apiUrl, String secret, String app, String stream, String ssrc, String dstIp,
                            int dstPort, boolean udp) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("vhost", "__defaultVhost__");
        params.put("app", app);
        params.put("stream", stream);
        params.put("ssrc", ssrc);
        params.put("dst_url", dstIp);
        params.put("dst_port", String.valueOf(dstPort));
        params.put("is_udp", udp ? "1" : "0");
        params.put("src_port", "0");
        params.put("use_ps", "1");
        params.put("pt", "96");
        return localPort(call(apiUrl, "startSendRtp", secret, params));
    }

    /** {@code startSendRtpPassive}：ZLMediaKit 监听一个 TCP 端口，对方连上来后推 PS/RTP。返回监听端口。 */
    public int startSendRtpPassive(String apiUrl, String secret, String app, String stream, String ssrc) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("vhost", "__defaultVhost__");
        params.put("app", app);
        params.put("stream", stream);
        params.put("ssrc", ssrc);
        params.put("src_port", "0");
        params.put("use_ps", "1");
        params.put("pt", "96");
        return localPort(call(apiUrl, "startSendRtpPassive", secret, params));
    }

    /** {@code stopSendRtp}：停掉这路流里这个 SSRC 的发送端。 */
    public void stopSendRtp(String apiUrl, String secret, String app, String stream, String ssrc) {
        call(apiUrl, "stopSendRtp", secret,
                Map.of("vhost", "__defaultVhost__", "app", app, "stream", stream, "ssrc", ssrc));
    }

    private static int localPort(JsonNode body) {
        int port = body.path("local_port").asInt(0);
        if (port <= 0) {
            throw BizException.i18n(MediaError.ZLM_FAILED, "media.forward.zlm.badResponse");
        }
        return port;
    }

    /** 校验接口地址，返回去掉末尾斜杠的地址。 */
    public static String validateBase(String apiUrl) {
        if (apiUrl == null || apiUrl.isBlank()) {
            throw BizException.i18n(MediaError.ZLM_FAILED, "media.forward.apiUrlMissing");
        }
        String base = apiUrl.strip().replaceAll("/+$", "");
        try {
            URI u = URI.create(base);
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            if ((scheme.equals("http") || scheme.equals("https")) && u.getHost() != null && u.getRawUserInfo() == null
                    && u.getRawQuery() == null && u.getRawFragment() == null) {
                return base;
            }
        } catch (IllegalArgumentException e) {
            // 落到下面统一报错
        }
        throw BizException.i18n(MediaError.ZLM_FAILED, "media.forward.apiUrlInvalid", apiUrl);
    }

    private JsonNode call(String apiUrl, String api, String secret, Map<String, String> params) {
        StringJoiner query = new StringJoiner("&");
        query.add("secret=" + encode(secret == null ? "" : secret));
        params.forEach((k, v) -> query.add(encode(k) + "=" + encode(v)));
        URI uri = URI.create(validateBase(apiUrl) + "/index/api/" + api + "?" + query);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT).GET().build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw BizException.i18n(MediaError.ZLM_FAILED, "media.forward.zlm.unreachable",
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw BizException.i18n(MediaError.ZLM_FAILED, "media.forward.zlm.unreachable", "interrupted");
        }
        if (response.statusCode() != 200) {
            throw BizException.i18n(MediaError.ZLM_FAILED, "media.forward.zlm.httpStatus", response.statusCode());
        }
        JsonNode body;
        try {
            body = json.readTree(response.body());
        } catch (JacksonException e) {
            throw BizException.i18n(MediaError.ZLM_FAILED, "media.forward.zlm.badResponse");
        }
        if (body == null || !body.path("code").isNumber()) {
            throw BizException.i18n(MediaError.ZLM_FAILED, "media.forward.zlm.badResponse");
        }
        int code = body.path("code").asInt();
        if (code != 0) {
            throw new BizException(MediaError.ZLM_FAILED,
                    Messages.get("media.forward.zlm.failed", code, text(body.path("msg"))));
        }
        return body;
    }

    private static String text(JsonNode node) {
        return node != null && node.isValueNode() ? node.asString() : "";
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
