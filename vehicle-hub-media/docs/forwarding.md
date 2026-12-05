# 视频转发：把实时视频给第三方系统

第三方系统（行业应用、上级平台、大屏、NVR）要看车上的实时视频，但它们不认 JT/T 1078，只认 HTTP-FLV、HLS（m3u8）、fMP4、RTSP、RTMP、WebRTC 这些通用格式。vehicle-hub 的做法是：

- 平台负责和终端打交道：下发 0x9101 开流、收 1078 码流、没人看了下发 0x9102 停流；
- 码流用 RTMP 推给开源流媒体服务器 [ZLMediaKit](https://github.com/ZLMediaKit/ZLMediaKit)，由它把一路输入转成各种格式；
- 第三方从平台拿到带令牌的播放地址，直接到 ZLMediaKit 上播放。

播放地址是固定的（`/live/{终端号}_{通道}`），**拿地址不会开流**：第三方真正打开地址时，ZLMediaKit 回调平台，平台才让终端推流；没人看了，平台停推、通知终端停流。终端的流量只花在有人看的时候。

## 1. 工作过程

```mermaid
sequenceDiagram
    participant C as 第三方播放器
    participant O as 第三方系统
    participant P as vehicle-hub
    participant Z as ZLMediaKit
    participant T as 车载终端

    O->>P: GET /open/v1/video/urls（开放令牌）
    P-->>O: flv / hls / rtsp … 地址（带转发令牌）
    C->>Z: 打开 http://zlm/live/13800138000_1.live.flv?token=…
    Z->>P: on_play（校验令牌）
    P-->>Z: code 0 放行
    Z->>P: on_stream_not_found（再校验令牌）
    P->>T: 0x9101 开流
    T->>P: 1078 码流
    P->>Z: RTMP 推流（带推流签名）
    Z->>P: on_publish（校验推流签名）
    Z-->>C: 画面（等待上限 general.maxStreamWaitMS，默认 15 秒）
    Note over C,Z: …观看中，其他人打开同一地址直接共用…
    C--xZ: 最后一个人关掉
    Z->>P: on_stream_none_reader
    P-->>Z: close=false（宽限期内有人再来直接出画面）
    Note over P: 宽限期到，先问 ZLMediaKit 还有没有人看（getMediaList）
    P->>Z: 停止 RTMP 推流
    P->>T: 0x9102 停流（平台里也没人在看时）
```

几点说明：

- **一路终端流，多人共享。** 平台页面里有人在看、第三方也在看，终端只推一份；第三方停了，不影响平台里的观看，反过来也一样。
- **平台替第三方「持有」这路流。** 持有期间流不会因为平台里没人看而关闭。持有到期（第一次是「等终端应答 + 等推流 + 宽限期」，之后每次有人播放或 ZLMediaKit 报告没人看都会重新计时）时，平台先调 ZLMediaKit 的 `getMediaList` 确认没人在看才释放；还有人看就顺延。
- **回调丢了也不会一直占着终端。** ZLMediaKit 重启、没配 `on_stream_none_reader` 时，靠上面的巡检兜底；ZLMediaKit 的接口调不通时按「没人看」处理，宁可断开第三方，也不让终端一直推流。
- **只转发实时视频。** 录像回放、对讲不经过转发。对讲通道（默认 36）不能拿来转发。

## 2. 快速开始（Docker）

仓库的 `docker/compose.yaml` 里已经有 ZLMediaKit，用 `media` 档位启动：

```bash
docker compose -f docker/compose.yaml --profile media up -d
```

它的配置文件放在命名卷 `zlm-conf` 里（容器内 `/opt/media/conf/config.ini`），重建容器不会丢。ZLMediaKit 首次启动时如果发现接口密钥还是示例值，会生成一个随机密钥写进配置文件，用下面的命令查看：

```bash
docker compose -f docker/compose.yaml exec zlmediakit grep '^secret' /opt/media/conf/config.ini
```

然后登录平台，打开 **平台互联 → 视频转发**，在「设置」里填：

| 项 | 填什么（compose 部署） |
|---|---|
| 启用 | 打开 |
| ZLMediaKit 接口地址 | `http://zlmediakit:80` |
| 接口密钥 | 上面查到的 `secret` |
| 回调密钥 | 点「生成」 |
| ZLMediaKit 访问平台的地址 | `http://vehicle-hub:8086` |
| 推流地址模板 | `rtmp://zlmediakit:1935/{app}/{stream}` |
| 对外 HTTP 地址 | 第三方能访问到的地址，例如 `http://<服务器公网 IP>:8099` |
| 对外 RTSP / RTMP 地址 | 例如 `rtsp://<公网 IP>:554`、`rtmp://<公网 IP>:1935`（不提供这两种格式可以不填） |

保存后点 **「测试连接」**，再点 **「写入回调配置」**——平台调用 ZLMediaKit 的 `setServerConfig`，打开 `hook.enable` 并把四个回调指向平台，ZLMediaKit 会写回它的 config.ini，不用重启。测试结果里各项打勾就可以用了。

最后在「播放地址」里选一辆车、一个通道，点「获取地址」，页面上能直接播 FLV（和浏览器支持时的 HLS）。

## 3. 平台设置

设置存在系统设置里（键 `media.forward.*`），页面上改了立即生效。页面上没填的项用配置文件 `vh.media.forward.*` 的值；只开媒体角色、没有平台角色的节点只读配置文件。

| 页面上的项 | 系统设置键 | 配置文件 `vh.media.forward.*` | 默认值 | 说明 |
|---|---|---|---|---|
| 启用 | `media.forward.enabled` | `enabled` | `false` | 关掉后不再签发地址，正在转发的流随即停止 |
| ZLMediaKit 接口地址 | `media.forward.api-url` | `api-url` | 空 | 平台访问 ZLMediaKit HTTP 接口用，一般是内网地址；只接受 http / https |
| 接口密钥 | `media.forward.api-secret` | `api-secret` | 空 | ZLMediaKit 的 `api.secret`；页面上只显示「已设置」，不回显 |
| 回调密钥 | `media.forward.hook-secret` | `hook-secret` | 空 | 16~128 位字母数字 `_-`；**没设置时平台拒绝所有回调** |
| 允许回调的来源 IP | `media.forward.hook-allowed-ips` | `hook-allowed-ips` | 空（不限） | 单个 IP 或网段，逗号分隔，例如 `172.16.0.0/12` |
| ZLMediaKit 访问平台的地址 | `media.forward.hook-base-url` | `hook-base-url` | 空 | 「写入回调配置」用：回调地址是 `{这个地址}/media/forward/hook/{回调名}?secret={回调密钥}` |
| 应用名 | `media.forward.app` | `app` | `live` | ZLMediaKit 上的应用名，平台只管这个应用下的流 |
| 推流地址模板 | `media.forward.push-url` | `push-url` | `rtmp://127.0.0.1:1935/{app}/{stream}` | 平台推给 ZLMediaKit 的地址，平台会自动加上推流签名 `sign=` |
| 对外格式 | `media.forward.formats` | `formats` | `FLV,HLS` | 可选 `FLV,WS_FLV,HLS,FMP4,TS,RTSP,RTMP,WEBRTC` |
| 对外 HTTP 地址 | `media.forward.http-base-url` | `http-base-url` | 空（用接口地址） | FLV、WS-FLV、HLS、fMP4、TS、WebRTC 共用；https 时 WS-FLV 自动用 wss |
| 对外 RTSP 地址 | `media.forward.rtsp-base-url` | `rtsp-base-url` | 空 | 没填就不返回 RTSP 地址 |
| 对外 RTMP 地址 | `media.forward.rtmp-base-url` | `rtmp-base-url` | 空 | 没填就不返回 RTMP 地址 |
| 码流 | `media.forward.stream-type` | `stream-type` | `SUB` | 平台里已经有人在看时共用那一路，码流以先打开的为准 |
| 转发声音 | `media.forward.audio` | `audio` | `false` | 终端多是 G.711 / ADPCM，网页播放器不认，只要画面时关掉 |
| 停流宽限期（秒） | `media.forward.grace-seconds` | `grace` | 30 秒 | ZLMediaKit 报告没人看之后再等多久停流 |
| 地址有效期（分钟） | `media.forward.token-ttl-minutes` | `token-ttl` | 60 分钟 | 令牌只在开始播放时校验，看到一半过期不会断 |

配置文件写法（和页面二选一即可）：

```yaml
vh:
  media:
    forward:
      enabled: true
      api-url: http://127.0.0.1:8099
      api-secret: <ZLMediaKit 的 api.secret>
      hook-secret: <自己生成的随机串>
      hook-base-url: http://127.0.0.1:8086
      push-url: rtmp://127.0.0.1:1935/{app}/{stream}
      http-base-url: https://media.example.com
      formats: FLV,HLS,RTSP
      rtsp-base-url: rtsp://media.example.com:554
```

> `vh.media.relay`（把平台里所有在看的流都转推出去）和视频转发互相独立。用了视频转发就不需要再开 `relay`，否则同一路流会推两份。

## 4. ZLMediaKit 配置

「写入回调配置」按钮做的就是下面这些；不想让平台改 ZLMediaKit 的配置，也可以手工改 `config.ini`（改完重启 ZLMediaKit，或用它的 `setServerConfig` 接口）：

```ini
[api]
# 接口密钥，填到平台的「接口密钥」
secret=<随机串>

[hook]
enable=1
on_play=http://<平台地址>/media/forward/hook/on_play?secret=<回调密钥>
on_publish=http://<平台地址>/media/forward/hook/on_publish?secret=<回调密钥>
on_stream_not_found=http://<平台地址>/media/forward/hook/on_stream_not_found?secret=<回调密钥>
on_stream_none_reader=http://<平台地址>/media/forward/hook/on_stream_none_reader?secret=<回调密钥>
```

| 回调 | 平台做什么 | 必需 |
|---|---|---|
| `on_play` | 校验播放地址里的令牌（属于这一路流、没过期），不对就拒绝播放 | 是（不配就没人校验令牌） |
| `on_stream_not_found` | 令牌有效就让终端开流并推过来；令牌无效什么都不做 | 是 |
| `on_stream_none_reader` | 平台持有的流回 `close=false`，宽限期后由平台停推；平台没持有的回 `close=true` | 建议（不配时靠巡检停流，慢一些） |
| `on_publish` | 应用名下只接受带平台推流签名的推流，防止别人往这些流名上推假画面 | 建议 |

平台只处理设置里那个应用名（默认 `live`）下、按 `{终端号}_{通道}` 命名的流；同一台 ZLMediaKit 上别的应用一律放行、不干预。

其他相关配置：

| 配置 | 建议 | 原因 |
|---|---|---|
| `protocol.auto_close` | `0`（默认） | 为 1 时 ZLMediaKit 直接关掉没人看的流、不调 `on_stream_none_reader` |
| `general.maxStreamWaitMS` | 默认 15000，终端慢可以调大 | 播放器打开地址后等流出现的最长时间；平台要先等终端应答 0x9101、再等推流 |
| `general.streamNoneReaderDelayMS` | 默认 20000 | 最后一个人离开多久后调 `on_stream_none_reader`；平台的宽限期在这之后再算 |
| `http.allow_ip_range` | 按需 | 限制哪些来源能调 ZLMediaKit 的 HTTP 接口，默认只允许内网；平台要在允许范围内 |

页面上的「测试连接」会读出这些配置，逐项打勾或给出修改建议。

## 5. 开放接口

```
GET /open/v1/video/urls?vehicleId={车辆 ID}&channel={通道}
GET /open/v1/video/urls?terminalId={终端号}&channel={通道}
Authorization: Bearer vho_xxx（开放令牌，在后台「开放令牌」里创建，权限要选「下发指令」）
```

`vehicleId` 和 `terminalId` 二选一（`vehicleId` 优先，取车辆绑定的主终端），`channel` 1~255。只能取令牌所属组织（含下级）的车辆和终端，超出范围返回 403。返回：

```json
{
  "code": 0,
  "data": {
    "terminalId": "13800138000",
    "channel": 1,
    "stream": "live/13800138000_1",
    "urls": {
      "flv": "https://media.example.com/live/13800138000_1.live.flv?token=AQA…",
      "hls": "https://media.example.com/live/13800138000_1/hls.m3u8?token=AQA…",
      "rtsp": "rtsp://media.example.com:554/live/13800138000_1?token=AQA…"
    },
    "expiresAt": "2026-12-05T10:00:00Z"
  }
}
```

| 键 | 格式 | 地址规则（ZLMediaKit） |
|---|---|---|
| `flv` | HTTP-FLV | `{HTTP 地址}/{应用}/{流}.live.flv` |
| `ws-flv` | WebSocket-FLV | `{ws(s) 地址}/{应用}/{流}.live.flv` |
| `hls` | HLS | `{HTTP 地址}/{应用}/{流}/hls.m3u8` |
| `fmp4` | HTTP-fMP4 | `{HTTP 地址}/{应用}/{流}.live.mp4` |
| `ts` | HTTP-TS | `{HTTP 地址}/{应用}/{流}.live.ts` |
| `rtsp` | RTSP | `{RTSP 地址}/{应用}/{流}` |
| `rtmp` | RTMP | `{RTMP 地址}/{应用}/{流}` |
| `webrtc` | WebRTC 信令 | `{HTTP 地址}/index/api/webrtc?app={应用}&stream={流}&type=play`：POST 本端 SDP，返回 `{"code":0,"sdp":"…","type":"answer"}` |

使用说明：

- 地址的路径固定，只有 `token` 会变。第三方可以每次播放前调一次接口拿新地址，也可以在有效期内复用。
- **不需要停止、保活接口。** 停止就是关掉播放器；没人看之后平台自动停流。
- 第一次打开要等终端开流，通常几秒，最长到 ZLMediaKit 的 `general.maxStreamWaitMS`；平台里或别的第三方已经在看的话是秒开。
- 后台「视频转发 → 播放地址」可以给指定车辆生成同样的地址，交给第三方调试用。
- 每次调用记一条操作审计（开放接口获取视频地址）。

```bash
curl -H "Authorization: Bearer vho_xxx" \
  "https://vh.example.com/open/v1/video/urls?vehicleId=123&channel=1"
```

## 6. 安全

| 环节 | 措施 |
|---|---|
| 拿地址 | 开放令牌认证且要有下发指令权限（只读令牌拿不到：打开地址会让终端推流、耗终端流量），只能拿令牌组织范围内的车辆；后台页面要 `video:live` 权限，设置要 `setting:manage` |
| 播放地址 | 带签名令牌：绑定这一路流（终端号 + 通道）和用途，带过期时间，不能拿去播别的通道，也不能拿去访问平台自己的播放地址；令牌密钥和平台播放令牌共用 `{data-dir}/keys/media-token.key` |
| 开流 | 只有 `on_stream_not_found` 带着有效令牌才会让终端开流，匿名请求碰不到终端 |
| 回调 | 地址里的回调密钥常量时间比较，可再加来源 IP 白名单；回调密钥没设置时拒绝所有回调；认证不过返回 403，什么都不做 |
| 推流 | 平台推流带 `sign=HMAC-SHA256(回调密钥, 应用/流)`，`on_publish` 只放行签名正确的推流 |
| ZLMediaKit 接口 | 地址只接受 http / https、不带账号密码，连接 3 秒、请求 5 秒超时；接口密钥不回显、不写日志 |

部署建议：ZLMediaKit 的 HTTP 端口对外开放时，管理接口靠 `api.secret` 和 `http.allow_ip_range` 保护，不要把 `allow_ip_range` 放开到公网；能用防火墙限制 1935 推流端口只让平台访问更好。

## 7. 需要注意的地方

- **HLS 的令牌校验。** ZLMediaKit 的文档说 `on_play` 覆盖 HLS 播放，HLS 后续的 m3u8 / ts 请求靠 cookie 跟踪同一个会话，所以令牌应当只在开始播放时校验一次；具体行为请在自己的 ZLMediaKit 版本上实测确认。
- **WebRTC。** 文档没有说明 WebRTC 播放会不会触发 `on_play`；如果不触发，已经在转发的流可以不带令牌通过 WebRTC 看到。开 WebRTC 前请在自己的 ZLMediaKit 版本上确认。另外 WebRTC 信令走 `/index/api/webrtc`，从公网访问时可能被 `http.allow_ip_range` 挡住，媒体走 UDP 8000，需要开放端口、必要时配置 `rtc.externIP`。
- **声音。** 终端多是 G.711A / G.711U / ADPCM。浏览器的 FLV、HLS 播放器不支持这些编码，默认不转发声音；第三方用 VLC、NVR 等支持 G.711 的播放器时可以打开。
- **集群。** 回调要打到有媒体角色、正在接终端码流的节点上；平台和媒体分开部署时，媒体节点没有系统设置，转发设置写在它的配置文件里。

## 8. 排障

| 现象 | 看哪里 |
|---|---|
| 播放器 401 / 打不开 | 令牌过期或不是这一路的；平台日志里有「视频转发：拒绝播放」 |
| 一直转圈后失败 | 平台日志「视频转发 … 开流失败」或「终端没有开流」：终端不在线、拒绝、没有这个通道；或者终端推流太慢，调大 `general.maxStreamWaitMS` |
| 平台日志「拒绝来自 … 的回调」 | ZLMediaKit 里回调地址的 `secret` 和平台的回调密钥不一致，或来源 IP 不在白名单 |
| ZLMediaKit 日志里 on_publish 拒绝 | 推流地址里的签名不对：推流模板里的应用名要和设置里的应用名一致 |
| 停了很久终端还在推 | 「视频转发 → 当前转发」看持有到期时间；检查 ZLMediaKit 接口能不能调通（测试连接） |
