[简体中文](../architecture.md) | English

# Architecture

## 1. Scope

vehicle-hub covers only the common part of a vehicle device platform: **get devices connected, make data visible, deliver commands, and send data onward**. Industry business logic (sanitation, muck trucks, buses, school buses, regulatory rules for passenger/hazmat vehicles, and so on) stays out of the platform; downstream systems build it on top of data push, the open API, or MCP.

## 2. Requirements Breakdown

| Requirement | Platform module |
|---|---|
| Terminals can connect and be identified | Access: 808 access service, sessions, authentication, device registry |
| Where a vehicle is, where it has been | Monitoring: device shadow, real-time push, track storage, playback |
| Know when something goes wrong | Alarms: terminal alarms, platform rules, active safety, handling, notification |
| See the scene | Video: 1078 signaling, media service, playback, intercom |
| Hand data to other systems | Interconnection: data push, 808 forwarding, 809 superior/subordinate platforms, open API |
| Less manual work | Intelligence: AI assistance, agents, MCP Server |
| Deliverable to customers | Delivery: permissions, audit, deployment, upgrade |

## 3. Overall Structure

```mermaid
flowchart LR
    T["Vehicle terminal<br/>808 / 1078 / 32960"] --> A
    GB["GB/T 28181 device<br/>PTZ / dome camera / NVR"] -- "SIP" --> A
    GB -- "PS/RTP" --> Z["ZLMediaKit"]
    LP["Subordinate platform (809)"] --> X

    subgraph S["vehicle-hub (one jar, enabled by role)"]
        A["access<br/>808, active safety attachments, 32960 / HJ 1239 / HJ 1322, 28181 signaling"]
        M["media<br/>1078 ingest, remux, distribution"]
        B(["EventBus"])
        P["platform<br/>registry, monitoring, tracks, alarms, commands, permissions, AI"]
        X["integration (interconnection)<br/>push, 808 forwarding, 809, open API"]
        A --> B
        B --> P
        B --> X
        P -- "commands via CommandGateway" --> A
        P -- "stream request 0x9101" --> A
        M -- "GB/T 28181 INVITE / BYE" --> A
    end

    T -- "media stream" --> M
    M -- "openRtpServer" --> Z
    Z -- "hooks" --> M
    Z -- "GB/T 28181 FLV" --> W
    M -- "HTTP-FLV" --> W["Browser"]
    P --> W
    X --> O["Third-party platforms<br/>Webhook / MQTT / Kafka / 808 / 809 superior"]
    X -.MCP / API.-> AG["External agents, industry systems"]
```

Key design decisions:

1. **The protocol library is independent.** All encoding and decoding lives in iot-protocols; the platform depends only on its interfaces. The library does not depend on Spring and can be used on its own.
2. **Access and business logic are separated by a bus.** The access layer only receives, decodes and acknowledges; decoded messages go onto the event bus (`EventBus`), and the platform and push each subscribe to it. A slow subscriber never holds back access.
3. **Signaling and media are separate.** The 808 connection carries only signaling such as 0x9101 / 0x9102, while the media stream goes straight to the media role, so the two can be scaled independently.
4. **Push is a first-class citizen.** It is not an add-on to alarm notification: it subscribes to the uplink bus directly and has its own queue, retries and logs.
5. **One jar, enabled by role.** Small deployments run every role in one process; larger ones start several instances of the same jar, each with only some roles enabled.

## 4. Roles

| Role | Contents | Ports (defaults, configurable) |
|---|---|---|
| `access` | 808 access, active safety attachment service, 32960 / HJ 1239 / HJ 1322 access, GB/T 28181 SIP signaling | 808: 7808; attachments: 7809; 32960: 7814; HJ 1239: 7815; HJ 1322: 7816; SIP: 5060 (UDP + TCP) |
| `media` | 1078 stream ingest, HTTP-FLV playback, intercom | Ingest: 7810; playback: forwarded through the Web port |
| `platform` | Web console, API, WebSocket | 8086 |
| `integration` | Data push, 808 forwarding, 809 subordinate / superior, open API | Listening when acting as superior over 809: 7813; slave link when acting as subordinate: 7812 |

```yaml
vh:
  roles: [access, media, platform, integration]   # all enabled by default
```

## 5. Standalone and Cluster

Everything that has to work across processes is abstracted behind an interface. The standalone implementation is in-memory and needs neither Redis nor Kafka:

| Interface | Purpose | Standalone implementation |
|---|---|---|
| `SessionRegistry` | Which access node a terminal is connected to | In-memory Map |
| `CommandGateway` | Send a command and wait for the reply | Direct call to the session |
| `EventBus` | Distributes events: locations, alarms, sessions, command replies | In-process bounded queue (`LocalEventBus`) |
| `TrackStore` | Track read/write | MySQL / H2, one table per month |
| `FileStore` | Attachments, photos, upgrade packages | Local directory; can be switched to S3-compatible object storage (`vh.storage.type=s3`, see [File storage](storage.md)) |

Video streams are currently scheduled by `StreamManager` inside the media process (on-demand pulling, one stream shared by many viewers, close after a grace period). To run several media nodes, add a layer in front of it that records which stream lives on which node.

## 6. Data Storage

| Data | Characteristics | Storage |
|---|---|---|
| Registry, users, alarms, rules, push configuration | Small volume, many relations, transactional | H2 (works out of the box) / MySQL 8, JPA |
| Track points | High volume, append-only, queried by vehicle and time | One table per month, batched writes via JdbcTemplate; `TrackStore` can be swapped for a time-series database |
| Device shadow (last position, status) | Read-heavy, frequently overwritten | Memory + periodic persistence |
| Raw messages | For troubleshooting | The most recent few per terminal kept in memory; full recording can be enabled on demand |
| Attachments, photos, recording clips | Files | `FileStore`: local directory or S3-compatible object storage (AWS S3, MinIO, OSS, COS) |

## 7. Capacity Estimate

Assuming one point every 10 seconds while a vehicle is driving:

| Scale | Uplink messages | Track points per day | Notes |
|---|---|---|---|
| 1,000 vehicles | ~100 / s | ~8.64 million | Handled easily by a single node |
| 10,000 vehicles | ~1,000 / s | ~86.4 million | A single node works; the bottleneck is database writes, so batch them and use monthly tables |

Video is estimated at about 1 Mbps per stream: with 50 streams watched at once, inbound and outbound traffic are each about 50 Mbps, so bandwidth hits its limit before CPU does. Load-testing methods and results will be published in a later benchmark document.

## 8. Technology Choices

| Item | Choice | Rationale |
|---|---|---|
| Protocol library | Java 8 + Netty 4.1 | Can be embedded into legacy systems; Netty is the de facto standard for long-lived connections |
| Server | JDK 21 + Spring Boot 4.2 | Virtual threads, records, sealed types; mature ecosystem, delivered as a single jar |
| Database | H2 / MySQL 8 | H2 works as soon as it is downloaded; MySQL is the most common customer environment |
| Frontend | Vite + Vue 3 + TypeScript + Element Plus | Type checking and modern tooling; bundled into the jar on release, so deployment is still a single file |
| i18n | vue-i18n + Spring MessageSource | UI and API messages in Chinese and English, switched per user |
| Map | Leaflet + AMap / Tianditu tiles | Usable without a key; coordinate conversion is done uniformly on the backend |
| Video playback | HTTP-FLV + mpegts.js | No browser plugin; only remuxed, never transcoded, so CPU usage is low |
| Streaming extension | RTMP relay to ZLMediaKit | Hand HLS and WebRTC over to a dedicated media server |
