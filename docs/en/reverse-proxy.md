# Reverse Proxy for the Web UI (Nginx)

[中文](../reverse-proxy.md)

Everything the browser uses is on the web port `8086`: pages, APIs, video playback and WebSocket. Opening `http://server:8086` directly needs no proxy. Put Nginx in front when you want a domain name, HTTPS, or ports 80 / 443.

The device ports (808, 1078 media ingest and so on) are plain TCP and do not go through this proxy. For TLS on those, see [TLS and load balancers](tls-proxy.md).

## 1. Paths to forward

| Path | Content | WebSocket |
|---|---|---|
| `/` | Pages and static files | |
| `/api/` | Back-office APIs; AI chat responses are streamed | |
| `/ws/` | Live updates | Yes |
| `/media/ws/` | Video playback (WS-FLV) | Yes |
| `/media/talk/` | Two-way talk | Yes |
| `/media/live/` | HTTP-FLV and audio, responses that never end | |
| `/open/`, `/mcp` | Open API, MCP | |

The simplest setup forwards the whole site instead of splitting by path. If you host the frontend separately, every path other than the pages must be forwarded to the backend.

## 2. Nginx configuration

`map` goes inside `http { }`, outside `server`:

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

    client_max_body_size 200m;               # upgrade packages, same limit as the platform

    location / {
        proxy_pass http://127.0.0.1:8086;
        proxy_http_version 1.1;

        # WebSocket: needed by live updates, video and talk
        proxy_set_header Upgrade    $http_upgrade;
        proxy_set_header Connection $connection_upgrade;

        # Use $http_host, not $host: $host drops the port, and live updates are then
        # refused when the site is not on port 80 / 443
        proxy_set_header Host              $http_host;
        proxy_set_header X-Forwarded-For   $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;

        proxy_buffering    off;              # video and AI chat are streamed
        proxy_read_timeout 3600s;            # video and live updates are long-lived
    }
}
```

Check before reloading: run `nginx -t`, and if it passes, `nginx -s reload`.

## 3. Platform configuration

Turn on forwarded headers in `config/application.yml`. This is required for HTTPS, otherwise the live-update handshake returns 403. It also makes the login log record the visitor's real IP:

```yaml
server:
  address: 127.0.0.1                  # listen locally when Nginx is on the same host, so it cannot be bypassed
  forward-headers-strategy: native
```

- Forwarded headers are only accepted from private and loopback addresses. Do not expose `8086` to the internet.
- With Docker, leave `server.address` unset and publish the port as `127.0.0.1:8086:8086` instead.

If HTTPS is not on port 443 (for example `https://fleet.example.com:8443`), the platform also needs to know the port. Add one line to Nginx:

```nginx
proxy_set_header X-Forwarded-Port 8443;      # the port shown in the browser's address bar
```

## 4. Troubleshooting

Press F12, open Network, and check the status code of the failing request.

| Symptom | Status | Cause |
|---|---|---|
| Video shows "Playback error: Exception" and the console has `WebSocket connection to …/media/ws/… failed` | 400 | `/media/ws/` is forwarded without the `Upgrade` header. Often only `/ws/` was configured and `/media/` was missed |
| Same | 403 | The play token is invalid or expired; start playback again |
| Same | 200 or 404 | The path is not forwarded to the backend; the response is the frontend page or Nginx's own 404 |
| Live updates in the top right do not connect, `/ws/realtime` fails | 403 | `forward-headers-strategy` is not set, `Host` lost the port, or `X-Forwarded-Port` is missing (sections 2 and 3) |
| Video stops after a while | — | `proxy_read_timeout` is too short |
| Uploading an upgrade package fails | 413 | `client_max_body_size` is too small |

To tell a proxy problem from a platform problem, open `http://127.0.0.1:8086` on the server itself: if video plays there, the proxy configuration is at fault.
