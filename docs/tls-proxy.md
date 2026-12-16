# 前置 HAProxy / 云负载均衡做 TLS

[English](en/tls-proxy.md)

平台的设备接入端口（808、主动安全附件、1078 收流、GB/T 32960、HJ 1239、HJ 1322、809 上级平台）收的是明文 TCP。终端要走 TLS 时，在平台前面放一层 HAProxy 或云负载均衡卸载 TLS，再把明文转给平台，平台本身不用改。

这样做有个问题：平台看到的连接对端是负载均衡，所有终端的地址都变成负载均衡的地址，终端在线信息、IP 归属地、单 IP 连接数限制、809 的 IP 白名单都不对了。解决办法是让负载均衡在每条连接最前面加一个 PROXY 头（HAProxy 定义的 PROXY 协议），带上终端的真实地址；平台的端口打开 PROXY 协议后先读这个头，后面就按真实地址处理。

```
终端 ──TLS──▶ HAProxy / 云负载均衡 ──PROXY 头 + 明文──▶ 平台接入端口
                  （卸载 TLS）                         （proxy-protocol 打开）
```

## 1. 平台侧配置

每个端口单独开关，默认关闭，关闭时和以前完全一样。配置写在 `config/application.yml`：

| 端口 | 配置前缀 |
|---|---|
| JT/T 808 | `vh.access.jt808.proxy-protocol` |
| 主动安全附件 | `vh.access.adas.proxy-protocol` |
| GB/T 32960 / HJ 1239 / HJ 1322 | `vh.access.gb32960.proxy-protocol`、`vh.access.hj1239.proxy-protocol`、`vh.access.hj1322.proxy-protocol` |
| JT/T 1078 收流 | `vh.media.proxy-protocol` |
| JT/T 809 上级平台（主链路） | `vh.integration.jt809.upper.proxy-protocol` |

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `enabled` | `false` | 打开 PROXY 协议 |
| `trusted-proxies` | 空 | 可信负载均衡的地址或 IP 段，如 `10.0.0.0/24`、`10.1.2.3`，只认这些来源发来的 PROXY 头。为空表示任何来源都可信，只在端口不对公网开放（只有负载均衡能连到）时这样配 |
| `allow-direct` | `false` | 不在可信地址里的连接是否允许直连（按连接本身的地址处理，发来的 PROXY 头不认）。一部分终端走负载均衡、一部分直连平台时打开 |
| `header-timeout` | `5s` | 负载均衡的连接连上后多久没发完 PROXY 头就断开 |

例如 808 端口只经 HAProxy 接入：

```yaml
vh:
  access:
    jt808:
      proxy-protocol:
        enabled: true
        trusted-proxies: [10.0.0.5]      # HAProxy 连平台用的地址
```

规则：

- 来自可信地址的连接必须先发 PROXY 头，没有、格式不对或超时都断开，不会把数据当成终端数据。
- v1（文本）和 v2（二进制）自动识别，不用配置版本。
- 负载均衡的健康检查（v2 的 LOCAL 命令）直接关掉，不当终端连接；不带 PROXY 头的 TCP 健康检查在 `header-timeout` 后断开。
- 不在可信地址里的连接：`allow-direct: false` 时断开；`true` 时按直连处理，就算发了 PROXY 头也不认，防止冒充别的 IP。
- 启动日志里每个端口会写「PROXY 协议，可信来源 …」，确认配置生效。

## 2. HAProxy

```
frontend jt808_tls
    mode tcp
    bind :18808 ssl crt /etc/haproxy/certs/vehicle-hub.pem
    timeout client 10m                  # 终端长连接，比心跳间隔长
    default_backend jt808

backend jt808
    mode tcp
    timeout server 10m
    # send-proxy-v2 发二进制头，send-proxy 发文本头，平台两种都认；check-send-proxy 让健康检查也带头
    server vh1 10.0.0.10:7808 send-proxy-v2 check check-send-proxy
```

- 每个要走 TLS 的端口各配一组 frontend / backend。
- 终端的服务器地址填 HAProxy 的地址和 TLS 端口（上例 18808）。
- 1078 收流和主动安全附件的地址是平台下发给终端的：经 HAProxy 时，`vh.public-host`（或 `vh.media.public-host`）和 `vh.media.public-port`、`vh.access.adas.public-port` 填 HAProxy 对外的地址和端口。

## 3. 云负载均衡

用支持 TLS 卸载的四层监听（阿里云 NLB 的 TCPSSL 监听、腾讯云 CLB 的 TCP SSL 监听），证书配在监听上，后端填平台的接入端口。

- **阿里云 NLB**：TCPSSL 监听要在监听的高级配置里打开 Proxy Protocol，后端才能拿到客户端地址；NLB 只发 v2，平台能认。
- **腾讯云 CLB**：TCP SSL 监听默认就能让后端看到客户端地址，这时平台不用开 PROXY 协议；负载均衡和平台之间有 NAT、平台看到的是 NAT 地址时，在监听的高级设置里打开 ProxyProtocol（只发 v2），平台再打开。按腾讯云文档，切换要停服操作。

`trusted-proxies` 填平台实际看到的来源地址：先不开平台的开关，从后台「终端在线」或启动后的连接日志里看经负载均衡进来的连接地址是什么，填它所在的网段。两边的开关要同时打开：只开负载均衡，平台会把 PROXY 头当终端数据；只开平台，负载均衡的连接会被断开。

## 4. 安全

- 平台的接入端口只对负载均衡开放（安全组、防火墙），终端统一走负载均衡；需要直连的终端用 `allow-direct` 单独放开。
- `trusted-proxies` 只填负载均衡的地址，不要留空对公网开放的端口：留空时任何人都能发 PROXY 头冒充别的 IP。

## 5. 排查

| 日志 | 原因 |
|---|---|
| 负载均衡转来的数据不是 PROXY 头（负载均衡没开 PROXY 协议？），断开 | 平台开了、负载均衡没开 |
| 负载均衡的连接没有按时发 PROXY 头，断开 | 负载均衡没发头，或者是不带头的健康检查 |
| PROXY 头解析失败，断开 | 头格式不对 |
| 不是可信的负载均衡地址，拒绝直连 | 来源不在 `trusted-proxies` 里，又没开 `allow-direct` |
