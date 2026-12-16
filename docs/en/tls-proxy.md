# TLS in Front: HAProxy / Cloud Load Balancers

[中文](../tls-proxy.md)

The platform's device ports (808, active-safety attachments, 1078 media ingest, GB/T 32960, HJ 1239, HJ 1322, JT/T 809 upper platform) accept plain TCP. When terminals need TLS, put HAProxy or a cloud load balancer in front to terminate TLS and forward plain TCP to the platform; the platform itself does not change.

The catch: the platform then sees the load balancer as the peer of every connection, so terminal online info, IP location, per-IP connection limits and the 809 IP whitelist all show the balancer's address. The fix is the PROXY protocol (defined by HAProxy): the balancer adds a PROXY header carrying the terminal's real address at the start of each connection. With `proxy-protocol` enabled on a port, the platform reads that header first and uses the real address from then on.

```
terminal ──TLS──▶ HAProxy / cloud LB ──PROXY header + plain TCP──▶ platform device port
                  (terminates TLS)                                 (proxy-protocol enabled)
```

## 1. Platform settings

Each port has its own switch, off by default; when off, behaviour is exactly as before. Settings go in `config/application.yml`:

| Port | Settings prefix |
|---|---|
| JT/T 808 | `vh.access.jt808.proxy-protocol` |
| Active-safety attachments | `vh.access.adas.proxy-protocol` |
| GB/T 32960 / HJ 1239 / HJ 1322 | `vh.access.gb32960.proxy-protocol`, `vh.access.hj1239.proxy-protocol`, `vh.access.hj1322.proxy-protocol` |
| JT/T 1078 media ingest | `vh.media.proxy-protocol` |
| JT/T 809 upper platform (main link) | `vh.integration.jt809.upper.proxy-protocol` |

| Setting | Default | Description |
|---|---|---|
| `enabled` | `false` | Turn on the PROXY protocol |
| `trusted-proxies` | empty | Addresses or ranges of trusted load balancers, e.g. `10.0.0.0/24`, `10.1.2.3`; PROXY headers are only accepted from these. Empty means any source is trusted; only do that when the port is not reachable from the internet (only the balancer can connect) |
| `allow-direct` | `false` | Whether connections from other sources may connect directly (handled with their own address; a PROXY header they send is not trusted). Turn on when some terminals go through the balancer and some connect directly |
| `header-timeout` | `5s` | How long a balancer connection has to finish sending the PROXY header before it is closed |

For example, the 808 port behind HAProxy only:

```yaml
vh:
  access:
    jt808:
      proxy-protocol:
        enabled: true
        trusted-proxies: [10.0.0.5]      # the address HAProxy uses to reach the platform
```

Rules:

- Connections from trusted sources must send a PROXY header first. If it is missing, malformed or late, the connection is closed; its data is never treated as terminal data.
- v1 (text) and v2 (binary) are detected automatically; no version setting.
- Balancer health checks (the v2 LOCAL command) are closed immediately and not treated as terminals; plain TCP health checks without a header are closed after `header-timeout`.
- Connections from other sources: closed when `allow-direct: false`; handled as direct connections when `true`, and any PROXY header they send is ignored so nobody can pose as another IP.
- The startup log prints "PROXY 协议，可信来源 …" for each port so you can confirm the setting took effect.

## 2. HAProxy

```
frontend jt808_tls
    mode tcp
    bind :18808 ssl crt /etc/haproxy/certs/vehicle-hub.pem
    timeout client 10m                  # long-lived terminal connections; longer than the heartbeat
    default_backend jt808

backend jt808
    mode tcp
    timeout server 10m
    # send-proxy-v2 sends the binary header, send-proxy the text one; the platform accepts both.
    # check-send-proxy makes health checks send the header too
    server vh1 10.0.0.10:7808 send-proxy-v2 check check-send-proxy
```

- Configure one frontend / backend pair per port that needs TLS.
- Point terminals at HAProxy's address and TLS port (18808 above).
- The 1078 media and active-safety attachment addresses are sent to terminals by the platform: behind HAProxy, set `vh.public-host` (or `vh.media.public-host`), `vh.media.public-port` and `vh.access.adas.public-port` to HAProxy's public address and ports.

## 3. Cloud load balancers

Use a layer-4 listener with TLS termination (a TCPSSL listener on Alibaba Cloud NLB, a TCP SSL listener on Tencent Cloud CLB), with the certificate on the listener and the platform's device port as the backend.

- **Alibaba Cloud NLB**: for a TCPSSL listener, turn on Proxy Protocol in the listener's advanced settings so the backend gets the client address. NLB only sends v2, which the platform accepts.
- **Tencent Cloud CLB**: a TCP SSL listener lets the backend see the client address by default, so the platform does not need the PROXY protocol. If there is a NAT between the balancer and the platform and the platform sees the NAT address, turn on ProxyProtocol in the listener's advanced settings (v2 only) and then on the platform. According to Tencent Cloud's documentation, switching requires downtime.

Set `trusted-proxies` to the source address the platform actually sees: before turning on the platform switch, look at the address of connections coming through the balancer in the console's online terminals or the connection logs, and use its range. Turn both sides on together: with only the balancer on, the platform treats the PROXY header as terminal data; with only the platform on, balancer connections are closed.

## 4. Security

- Expose the device ports to the balancer only (security groups, firewall) and route all terminals through it; use `allow-direct` for terminals that must connect directly.
- Put only the balancer's addresses in `trusted-proxies`, and do not leave it empty on an internet-facing port: with an empty list anyone can send a PROXY header and pose as another IP.

## 5. Troubleshooting

| Log | Cause |
|---|---|
| 负载均衡转来的数据不是 PROXY 头（负载均衡没开 PROXY 协议？），断开 | Enabled on the platform but not on the balancer |
| 负载均衡的连接没有按时发 PROXY 头，断开 | The balancer sent no header, or a health check without a header |
| PROXY 头解析失败，断开 | Malformed header |
| 不是可信的负载均衡地址，拒绝直连 | Source not in `trusted-proxies` and `allow-direct` is off |
