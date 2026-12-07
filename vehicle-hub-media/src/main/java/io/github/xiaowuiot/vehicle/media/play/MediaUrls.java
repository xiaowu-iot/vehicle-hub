package io.github.xiaowuiot.vehicle.media.play;

import io.github.xiaowuiot.vehicle.media.stream.StreamId;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 返回给浏览器的媒体地址。默认是相对路径（和页面同源，走 Web 端口）；经网关、CDN 或多个媒体节点部署时，
 * 定义一个自己的 Bean 替换（例如按流所在节点拼地址）。
 */
public interface MediaUrls {

    String flv(StreamId stream, String token);

    String audio(StreamId stream, String token);

    /** 对讲 WebSocket 地址；相对路径时由前端按页面协议补成 ws:// 或 wss://。 */
    String talk(StreamId stream, String token);

    /**
     * WebSocket 上的 FLV（内容和 {@link #flv} 一样）。浏览器对同一主机最多同时开 6 个 HTTP/1.1 连接，
     * 多画面时 HTTP-FLV 会排队；WebSocket 不占这个名额。返回 null 表示不提供，页面退回 HTTP-FLV。
     */
    default String wsFlv(StreamId stream, String token) {
        return null;
    }

    /**
     * @param baseUrl 空表示相对路径；http(s)://… 表示完整地址，对讲地址相应换成 ws(s)://
     */
    static MediaUrls of(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.strip().replaceAll("/+$", "");
        String wsBase = base.startsWith("https://") ? "wss://" + base.substring(8)
                : base.startsWith("http://") ? "ws://" + base.substring(7) : base;
        return new MediaUrls() {
            @Override
            public String flv(StreamId stream, String token) {
                return base + "/media/live/" + stream + ".flv?token=" + encode(token);
            }

            @Override
            public String audio(StreamId stream, String token) {
                return base + "/media/live/" + stream + ".audio?token=" + encode(token);
            }

            @Override
            public String talk(StreamId stream, String token) {
                return wsBase + "/media/talk/" + stream + "?token=" + encode(token);
            }

            @Override
            public String wsFlv(StreamId stream, String token) {
                return wsBase + FlvWebSocketHandler.PATH + stream + ".flv?token=" + encode(token);
            }
        };
    }

    private static String encode(String token) {
        return URLEncoder.encode(token, StandardCharsets.US_ASCII);
    }
}
