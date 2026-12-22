# 网页端反向代理（Nginx）

[English](en/reverse-proxy.md)

浏览器访问的内容都在 Web 端口 `8086` 上：页面、接口、视频播放、WebSocket。直接访问 `http://服务器:8086` 不需要任何代理。要用域名、HTTPS 或 80 / 443 端口时，在前面放一层 Nginx。

设备接入端口（808、1078 收流等）是 TCP，不走这里，要做 TLS 见 [TLS 与负载均衡](tls-proxy.md)。

## 1. 哪些路径要转发

| 路径 | 内容 | WebSocket |
|---|---|---|
| `/` | 页面和静态文件 | |
| `/api/` | 后台接口；AI 对话是流式返回 | |
| `/ws/` | 实时推送 | 是 |
| `/media/ws/` | 视频播放（WS-FLV） | 是 |
| `/media/talk/` | 双向对讲 | 是 |
| `/media/live/` | HTTP-FLV、随路声音，一直不结束的响应 | |
| `/open/`、`/mcp` | 开放接口、MCP | |

最省事的办法是整站转发，不按路径拆。前端单独部署时，除了页面以外的路径都要转发到后端。

## 2. Nginx 配置

`map` 写在 `http { }` 里，`server` 之外：

```nginx
map $http_upgrade $connection_upgrade {
    default upgrade;
    ''      close;
}

server {
    listen 443 ssl;
    server_name fleet.example.com;

    ssl_certificate     /etc/nginx/ssl/fleet.example.com.pem;
    ssl_certificate_key /etc/nginx/ssl/fleet.example.com.key;

    client_max_body_size 200m;               # 上传升级包，和平台的上限一致

    location / {
        proxy_pass http://127.0.0.1:8086;
        proxy_http_version 1.1;

        # WebSocket：实时推送、视频、对讲都要
        proxy_set_header Upgrade    $http_upgrade;
        proxy_set_header Connection $connection_upgrade;

        # 用 $http_host，不要用 $host：$host 不带端口，非 80 / 443 端口访问时实时推送会被拒绝
        proxy_set_header Host              $http_host;
        proxy_set_header X-Forwarded-For   $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;

        proxy_buffering    off;              # 视频和 AI 对话边收边发
        proxy_read_timeout 3600s;            # 视频、推送是长连接
    }
}
```

改完先检查再重新加载：`nginx -t`，通过后 `nginx -s reload`。

## 3. 平台配置

在 `config/application.yml` 里打开转发头。HTTPS 访问时必须开，否则实时推送的握手会返回 403；同时登录日志里记录的才是访客的真实 IP：

```yaml
server:
  address: 127.0.0.1                  # Nginx 在同一台机器时只监听本机，外面不能绕过 Nginx
  forward-headers-strategy: native
```

- 只认内网和本机地址发来的转发头。`8086` 不要直接对公网开放。
- 用 Docker 部署时不要设 `server.address`，改成把端口映射写成 `127.0.0.1:8086:8086`。

HTTPS 用的不是 443 端口（例如 `https://fleet.example.com:8443`）时，还要把端口告诉平台，在 Nginx 里加一行：

```nginx
proxy_set_header X-Forwarded-Port 8443;      # 浏览器地址栏里的端口
```

## 4. 排查

按 F12 打开「网络」，看出问题的那条请求的状态码。

| 现象 | 状态码 | 原因 |
|---|---|---|
| 视频提示「播放出错：Exception」，控制台有 `WebSocket connection to …/media/ws/… failed` | 400 | `/media/ws/` 没带 `Upgrade` 头。常见的是只给 `/ws/` 配了，漏了 `/media/` |
| 同上 | 403 | 播放令牌不对或已过期，重新点播放 |
| 同上 | 200 或 404 | 路径没转发到后端，返回的是前端页面或 Nginx 自己的 404 |
| 页面右上角实时推送连不上，`/ws/realtime` 失败 | 403 | 没开 `forward-headers-strategy`，或 `Host` 没带端口，或缺 `X-Forwarded-Port`（见第 2、3 节） |
| 视频播一会儿就断 | — | `proxy_read_timeout` 太短 |
| 上传升级包失败 | 413 | `client_max_body_size` 太小 |

分不清是代理还是平台的问题时，在服务器上直接用 `http://127.0.0.1:8086` 打开：能播就是代理配置的问题。
