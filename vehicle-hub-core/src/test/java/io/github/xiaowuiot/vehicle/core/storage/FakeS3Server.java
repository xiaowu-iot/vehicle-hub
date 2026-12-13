package io.github.xiaowuiot.vehicle.core.storage;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 测试用的极简 S3 服务（路径风格）：够 SDK 跑通 PUT / GET / HEAD / DELETE 和预签名下载，不校验签名。
 * 能解 SDK 走 HTTP 时用的 aws-chunked 分块签名格式，所以真的在验证 SDK 发出来的请求。
 */
final class FakeS3Server implements AutoCloseable {

    record StoredObject(byte[] data, String contentType) {
    }

    final Map<String, StoredObject> objects = new ConcurrentHashMap<>();
    final List<String> requests = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    FakeS3Server() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    String endpoint() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = URLDecoder.decode(ex.getRequestURI().getRawPath(), StandardCharsets.UTF_8);
            String method = ex.getRequestMethod();
            requests.add(method + " " + path);
            boolean bucketOnly = path.indexOf('/', 1) < 0;
            switch (method) {
                case "HEAD" -> {
                    if (bucketOnly) {
                        ex.sendResponseHeaders(200, -1);
                        return;
                    }
                    StoredObject o = objects.get(path);
                    if (o == null) {
                        ex.sendResponseHeaders(404, -1);
                        return;
                    }
                    ex.getResponseHeaders().set("Content-Type", o.contentType());
                    ex.getResponseHeaders().set("Content-Length", String.valueOf(o.data().length));
                    ex.getResponseHeaders().set("ETag", "\"fake\"");
                    ex.sendResponseHeaders(200, -1);
                }
                case "PUT" -> {
                    byte[] body = ex.getRequestBody().readAllBytes();
                    String sha = ex.getRequestHeaders().getFirst("x-amz-content-sha256");
                    if (sha != null && sha.startsWith("STREAMING-")) {
                        body = decodeAwsChunked(body);
                    }
                    String type = ex.getRequestHeaders().getFirst("Content-Type");
                    objects.put(path, new StoredObject(body, type == null ? "binary/octet-stream" : type));
                    ex.getResponseHeaders().set("ETag", "\"fake\"");
                    ex.sendResponseHeaders(200, -1);
                }
                case "GET" -> {
                    StoredObject o = objects.get(path);
                    if (o == null) {
                        byte[] err = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Error><Code>NoSuchKey</Code>"
                                + "<Message>The specified key does not exist.</Message></Error>")
                                .getBytes(StandardCharsets.UTF_8);
                        ex.getResponseHeaders().set("Content-Type", "application/xml");
                        ex.sendResponseHeaders(404, err.length);
                        ex.getResponseBody().write(err);
                        return;
                    }
                    // 和 S3 一样：预签名地址里的 response-* 参数覆盖响应头
                    Map<String, String> query = query(ex.getRequestURI().getRawQuery());
                    ex.getResponseHeaders().set("Content-Type",
                            query.getOrDefault("response-content-type", o.contentType()));
                    if (query.containsKey("response-content-disposition")) {
                        ex.getResponseHeaders().set("Content-Disposition", query.get("response-content-disposition"));
                    }
                    ex.sendResponseHeaders(200, o.data().length);
                    ex.getResponseBody().write(o.data());
                }
                case "DELETE" -> {
                    objects.remove(path);
                    ex.sendResponseHeaders(204, -1);
                }
                default -> ex.sendResponseHeaders(405, -1);
            }
        }
    }

    /** {@code 十六进制长度;chunk-signature=...\r\n 数据 \r\n}，长度 0 的块结束，后面可能跟尾部头。 */
    static byte[] decodeAwsChunked(byte[] body) throws IOException {
        var out = new ByteArrayOutputStream();
        int i = 0;
        while (i < body.length) {
            int lineEnd = indexOfCrlf(body, i);
            String header = new String(body, i, lineEnd - i, StandardCharsets.US_ASCII);
            int semi = header.indexOf(';');
            int size = Integer.parseInt((semi < 0 ? header : header.substring(0, semi)).trim(), 16);
            i = lineEnd + 2;
            if (size == 0) {
                break;
            }
            out.write(body, i, size);
            i += size + 2;
        }
        return out.toByteArray();
    }

    private static int indexOfCrlf(byte[] b, int from) throws IOException {
        for (int i = from; i + 1 < b.length; i++) {
            if (b[i] == '\r' && b[i + 1] == '\n') {
                return i;
            }
        }
        throw new IOException("bad aws-chunked body");
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new ConcurrentHashMap<>();
        if (raw == null) {
            return m;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                m.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return m;
    }

    static byte[] read(InputStream in) throws IOException {
        try (in) {
            return in.readAllBytes();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
