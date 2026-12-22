<div align="center">

# vehicle-hub

**An open-source, general-purpose vehicle device platform**

Device access → live monitoring → alarm handling → video → data push → AI on duty, all in one platform

[简体中文](README.md) · [Live demo](https://vehicle.xiaowuiot.com) · [Quick start](#quick-start) · [Features](#features) · [Docs](#docs) · [Releases](#releases)

[![Version](https://img.shields.io/badge/version-v0.1.0-brightgreen)](#releases)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)
[![JDK](https://img.shields.io/badge/JDK-21-orange)](#development)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6db33f)](#development)
[![QQ](https://img.shields.io/badge/QQ-177183719-12B7F5?logo=tencentqq&logoColor=white)](#contact)

</div>

<p align="center"><img src="docs/images/screen.en.jpg" alt="Command screen" width="100%"></p>

## Highlights

- **Full coverage of the standard protocols**: JT/T 808 (2011 / 2013 / 2019 mixed), JT/T 1078 audio and video, JT/T 809 platform interconnection, active safety (Jiangsu, Guangdong, Zhejiang, Sichuan and other regional standards), GB/T 19056 driving recorders, GB/T 32960 new energy vehicles, HJ 1239 heavy-duty diesel vehicles, HJ 1322 non-road mobile machinery, GB/T 28181 (2016 / 2022) vehicle PTZ cameras, dome cameras and NVRs
- **AI-assisted command-center screen**: live vehicles and alarms on a real base map; click a vehicle for its track, live video, playback, two-way talk and commands; AI reads out situation briefings, and with AI on duty every new alarm gets handling advice you can apply in one click
- **Closed-loop alarms**: terminal alarms, platform rules (overspeed, fatigue, offline, geofences, route deviation…) and active safety handled in one place; when attachments are missing, pull the recordings and track of the alarm period to reconstruct the incident
- **Video out of the box**: JT/T 1078 live video pulled on demand and shared by many viewers, recording playback and two-way talk; GB/T 28181 channels bound to vehicles play next to the 1078 channels, with PTZ control on the page; FLV, WS-FLV, HLS (m3u8), fMP4 (mp4), TS, RTSP, RTMP and WebRTC URLs for third parties via ZLMediaKit
- **Data where you need it**: Webhook / MQTT / Kafka subscriptions with configurable field names, precision and time format, plus coordinate conversion to AMap / Baidu; 808 forwarding, 809 reporting, open API
- **Visual terminal operations**: grouped parameter settings, 1078 video settings, remote control and per-terminal OTA, without memorizing parameter IDs
- **Start with one jar, split when you grow**: runs standalone on embedded H2, switch to MySQL 8 for production; access, media, platform, integration and AI enabled by role
- **Bilingual**: UI, API messages and documentation in Chinese and English

## Screenshots

<table>
  <tr>
    <td width="50%"><img src="docs/images/monitor.en.jpg" alt="Live monitor"><br><p align="center">Live monitor: vehicle list, map, vehicle details, video and commands</p></td>
    <td width="50%"><img src="docs/images/track.en.jpg" alt="Track playback"><br><p align="center">Track playback: speed chart, stops, variable-speed replay</p></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/images/alarms.en.jpg" alt="Alarms"><br><p align="center">Alarms: terminal alarms, platform rules and active safety in one place</p></td>
    <td width="50%"><img src="docs/images/ops.en.jpg" alt="Platform monitor"><br><p align="center">Platform monitor: node roles, host and JVM, message totals, third-party links</p></td>
  </tr>
</table>

## Architecture

<p align="center"><img src="docs/images/architecture.en.png" alt="vehicle-hub architecture" width="100%"></p>

Terminals come in through the access and media roles and are turned into events on the event bus; the platform, integration and AI roles each subscribe to it. On a single machine all roles run in one jar; as load grows, start several instances of the same jar, each with only some roles enabled. See [architecture](docs/en/architecture.md).

## Quick start

Requires JDK 21, Maven 3.9+ and Node.js 22.

```bash
# 1. Install the protocol libraries (not on Maven Central yet)
git clone https://github.com/xiaowu-iot/iot-protocols.git
(cd iot-protocols && mvn -B install -DskipTests)

# 2. Build the platform (with the web UI)
git clone https://github.com/xiaowu-iot/vehicle-hub.git && cd vehicle-hub
(cd vehicle-hub-web && npm ci && npm run build)
mvn -B install -DskipTests -Pweb

# 3. Run
java -jar vehicle-hub-server/target/vehicle-hub.jar
```

- Open <http://localhost:8086>. The initial password of `admin` is printed once in the first startup log.
- Point your terminals at this host, port `7808`. Unregistered terminals are registered automatically by default; they can also be held in "Registration review" or rejected.
- Set `vh.public-host` to an address the terminals can reach: it is sent to terminals for active safety attachments and video streaming.
- GB/T 28181 devices (vehicle PTZ cameras, dome cameras, NVRs): set the SIP server on the device to this host, port `5060`; the server ID, domain and default password are under System → GB/T 28181 access. Watching GB/T 28181 video needs ZLMediaKit (the Docker `media` profile), see [GB/T 28181 access](docs/en/gb28181.md).
- Cascading to a superior GB/T 28181 platform (sending vehicle JT/T 1078 video to public security, city management or emergency platforms): fill in the IDs and password from the superior under Integrations → GB/T 28181 cascading; the local port is `5061` (UDP); ZLMediaKit is needed as well, see section 9 of [GB/T 28181 access](docs/en/gb28181.md).
- No terminals at hand? Use the companion simulator [Wusim](#companion-tools) to bring JT/T 808 terminals and GB/T 32960 EVs online in bulk.
- Embedded H2 is used by default with data in `./data`. For production use MySQL 8, see [config/application.yml.example](config/application.yml.example).
- Attachments, photos and upgrade packages are kept in the local directory `./data/files` by default. With many files or a multi-node deployment you can switch to object storage: set `vh.storage.s3.provider` to `aws` / `minio` / `aliyun` / `tencent` and usually just add the region, bucket and keys (plus the URL for MinIO); use `custom` for other S3-compatible services. Examples and notes for all four (OSS and COS only support virtual-hosted style, MinIO uses path-style) are in [File storage](docs/en/storage.md).
- Opening the web UI over a domain name or HTTPS: put Nginx in front. Video and live updates use WebSocket, see [Reverse proxy](docs/en/reverse-proxy.md) for the configuration.
- Terminals over TLS: put HAProxy or a cloud load balancer in front to terminate TLS and enable `proxy-protocol` on the device ports to get real terminal addresses, see [TLS and load balancers](docs/en/tls-proxy.md).

### Docker

```bash
docker compose -f docker/compose.yaml up -d                   # platform + MySQL
docker compose -f docker/compose.yaml --profile media up -d   # plus ZLMediaKit (video forwarding, GB/T 28181 live view)
docker compose -f docker/compose.yaml --profile storage up -d # plus MinIO (object storage, see docs/en/storage.md)
```

## Features

- **Device access**: mixed JT/T 808-2011 / 2013 / 2019, protocol version and active safety regional standard per terminal or model; alarm attachment service; GB/T 19056, GB/T 32960, HJ 1239, HJ 1322; GB/T 28181 registration (digest MD5 / SHA-256), keepalive, catalog, device info, mobile position subscription; unregistered terminals auto-registered, held for review or rejected
- **Live monitoring**: WebSocket push, smooth with thousands of vehicles; vehicle tree grouped by organization; 23 top-down vehicle-type icons colored by status; device shadow, message monitor
- **Track playback**: colored by speed (green when normal, red when speeding, darker when faster), dashed where data is missing; stops, mileage, drift filtering
- **History data**: every field of each position, including fuel, signal, satellites and the other 0x0200 additional info (stored in the same monthly table and on the same timeline as the track), selectable columns, Excel / CSV export, also available in the open API
- **Alarms**: terminal alarm flags, platform rules (overspeed, fatigue, offline, overtime parking, geofence enter / exit, zone overspeed, dwell, route deviation), active safety; recordings and track for the alarm period; closed-loop handling; DingTalk, WeCom, Feishu, email and webhook notifications
- **Video**: JT/T 1078 live video, recording search and playback, audio, two-way talk, PTZ control (0x9301-0x9306); terminals take a channel list where channel numbers may skip and PTZ channels are marked; pick vehicles from the organization tree, switch main / sub streams; GB/T 28181 live view (INVITE on demand, shared by viewers, BYE when nobody watches) and PTZ control (pan / tilt, zoom, focus, iris)
- **Monitoring screen**: adaptive 1920×1080; vehicle status, today's operations, vehicles by organization, mileage ranking, alarm analysis and trends; click a vehicle for track, video, playback, talk and commands
- **AI and agents**: AI briefings, AI alarm handling advice (optional automatic handling by level), active safety image review, message interpretation, access diagnosis, daily safety report, platform assistant (queries and common commands, writes need human confirmation), ops watch, MCP Server; bring your own model (OpenAI-compatible API or Claude); without a model, briefings and advice fall back to templates and rules
- **Platform interconnection**: data push (subscriptions, filters, message templates, retries, circuit breaker, dead-letter redelivery), 808 forwarding (one vehicle to several platforms), JT/T 809 superior / subordinate platforms, GB/T 28181 cascading (register as a subordinate platform with public security, city management or emergency video networks and send vehicle JT/T 1078 video as GB/T 28181, no terminal changes), open API (read-only or command tokens)
- **Terminal operations**: grouped parameter read / write, 1078 audio / video parameters and channels, reboot, factory reset, switch server, OTA upgrade
- **Ledger and permissions**: organizations, vehicles, terminals, terminal models, SIM cards, drivers, sensor templates; roles and data scopes; import and export
- **Platform monitoring**: CPU, memory, connections, video streams, push backlog, the state of every push / forwarding / 809 link, 24-hour charts

The platform contains no industry-specific business logic. Industry systems connect through data push, the open API or MCP.

## Ports

| Port | Purpose |
|---|---|
| 8086 | Web: console, API, video playback, WebSocket |
| 7808 | JT/T 808 terminal access |
| 7809 | Active safety alarm attachments |
| 7810 | JT/T 1078 audio / video ingest |
| 7812 | JT/T 809 sub link (as a subordinate) |
| 7813 | JT/T 809 subordinate platforms (as a superior, off by default) |
| 7814 / 7815 / 7816 | GB/T 32960 / HJ 1239 / HJ 1322 |
| 5060 (UDP + TCP) | GB/T 28181 SIP signaling |
| 5061 (UDP) | GB/T 28181 cascading (as a subordinate platform), not bound while no superior is enabled |
| 30000-35000 (UDP + TCP) | GB/T 28181 media, on ZLMediaKit (`rtp_proxy.port_range`, one port per live stream, can be narrowed) |

## Releases

| Version | Date | Highlights |
|---|---|---|
| v0.1.0 | 2026-12-05 | First release: 808 / 1078 / 809 / active safety / 19056 / 32960 / HJ 1239 access, live monitoring, tracks, alarms, video, monitoring screen, data push, terminal operations, AI and agents, Chinese and English |

APIs may change before 1.0; check the release notes before upgrading.

## Companion tools

**[Wusim vehicle device simulator](https://wusim.xiaowuiot.com)**: an open-source, cross-platform (Windows / Linux) desktop tool for testing the platform without real hardware.

- Brings thousands of JT/T 808 (2011 / 2013 / 2019) terminals and GB/T 32960 EVs online, driving real roads and raising alarms on cue (speeding, fatigue, emergency, blind-area backfill…)
- Packet workbench: pick a message to build it, paste one to parse it; answer platform commands with failures, no reply or delays to test error handling
- Source: GitHub <https://github.com/xiaowu-iot/wusim> · Gitee <https://gitee.com/xiaowu-iot/wusim>
- Download: [GitHub Releases](https://github.com/xiaowu-iot/wusim/releases/latest) · [User guide](https://wusim.xiaowuiot.com/guide-en.html)

## Docs

| Document | Description |
|---|---|
| [Architecture](docs/en/architecture.md) | Modules, event model, deployment roles |
| [Development](docs/en/development.md) | Environment, build, coding and testing conventions |
| [Data push](vehicle-hub-integration/docs/push.en.md) | Message format, message templates, signature verification |
| [Video forwarding](vehicle-hub-media/docs/forwarding.md) | FLV / WS-FLV / HLS (m3u8) / fMP4 (mp4) / TS / RTSP / RTMP / WebRTC for third parties via ZLMediaKit |
| [GB/T 28181 access](docs/en/gb28181.md) | GB/T 28181 devices, live view, PTZ, vehicle binding, cascading to a superior GB/T 28181 platform, ports and ZLMediaKit setup |
| [File storage](docs/en/storage.md) | Local directory or S3-compatible object storage (AWS S3, MinIO, OSS, COS): settings, downloads, migrating from local |
| [Reverse proxy](docs/en/reverse-proxy.md) | Domain name and HTTPS with Nginx: WebSocket forwarding, platform settings, troubleshooting video |
| [TLS and load balancers](docs/en/tls-proxy.md) | Terminals over TLS: terminate TLS on HAProxy or a cloud load balancer and enable the PROXY protocol on device ports to get real terminal addresses |
| [MCP](vehicle-hub-ai/docs/mcp.en.md) | Let Claude and other agents use the platform directly |
| [Web UI](vehicle-hub-web/README.en.md) | Frontend project and i18n conventions |

## Development

```bash
mvn -B install                                  # build and run the backend tests
cd vehicle-hub-web
npm run dev                                     # frontend dev server (proxies to 8086)
npm run type-check && npm run lint && npm run i18n:check
```

## Project layout

```
vehicle-hub-core/          Shared kernel: event model, event bus, module interfaces, geo utilities, file storage
vehicle-hub-access/        Device access: 808, active safety attachments, 19056, 32960 / HJ 1239 / HJ 1322, 28181 SIP signaling, sessions and command gateway
vehicle-hub-media/         Media: 1078 ingest, HTTP-FLV, playback, talk, video forwarding, GB/T 28181 live view (ZLMediaKit)
vehicle-hub-platform/      Platform: auth, ledger, monitoring, tracks, alarms, geofences, notifications, reports, OTA, open API, screen
vehicle-hub-integration/   Interconnection: data push, 808 forwarding, 809, 28181 cascading
vehicle-hub-ai/            AI and agents: model access, AI assist, platform assistant, ops watch, MCP Server
vehicle-hub-server/        Entry point: one jar enabling modules by role (vh.roles)
vehicle-hub-web/           Web UI: Vite + Vue 3 + TypeScript + Element Plus
docker/                    Dockerfile and compose
config/                    Configuration example
docs/                      Architecture and development docs
```

Stack: JDK 21 (virtual threads, records, sealed types + pattern matching), Spring Boot 4.2, Netty, H2 / MySQL 8 + Flyway, Vue 3. Protocol codecs live in [iot-protocols](https://github.com/xiaowu-iot/iot-protocols).

## Support

If vehicle-hub helps you, please give it a ⭐ Star or share it with others working on vehicle platforms. That means a lot.

Questions and ideas are always welcome in Issues.

If you'd like to, you can also buy the author a coffee. Every bit goes into keeping the project maintained. Thank you!

<p>
  <img src="docs/images/sponsor-card-wechat-en.png" alt="WeChat Pay" width="240">
  &emsp;&emsp;&emsp;&emsp;&emsp;
  <img src="docs/images/sponsor-card-alipay-en.png" alt="Alipay" width="240">
</p>

Please make sure the payee shows as "小物学长". Only the QR codes in this official repository are valid.

Names are shown as they appear in the payment record (masked). If you'd like a different name or a link to your GitHub profile, open an issue or message me on QQ (177183719).

### Thanks

| Name | Date |
|---|---|
| 🦊\*u | 2026-12 |

[See the full list](https://github.com/xiaowu-iot/.github/blob/main/SPONSORS.md)

## License

[Apache-2.0](LICENSE), see [NOTICE](NOTICE).

## Contact

Author: 小物学长

- **QQ**: 177183719
- **Email**: 177183719@qq.com
- Questions and feature requests are welcome as [issues](https://github.com/xiaowu-iot/vehicle-hub/issues)
