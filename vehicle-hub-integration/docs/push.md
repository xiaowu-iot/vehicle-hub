简体中文 | [English](push.en.md)

# 数据推送对接说明

vehicle-hub 把车辆数据按「订阅」推送到第三方系统，支持 Webhook、MQTT、Kafka，全部在后台配置，改完立即生效。

- **推送目标**：往哪里送（Webhook 地址 / MQTT broker / Kafka 集群）。
- **订阅**：哪些事件 × 哪些车 × 满足什么条件 → 哪个目标，可选报文模板（坐标系、精度、时间格式、字段名）。

投递语义是**至少一次**：网络抖动、对方超时都会重发，重发时消息 ID 不变。**接收方必须按 `id` 去重。**

## 1. 标准报文

```json
{
  "id": "1234567890123456789",
  "type": "location",
  "occurredAt": "2026-12-04T00:30:05.123Z",
  "device": {
    "terminalId": "13800138000",
    "vehicleId": "2000001",
    "plateNo": "粤B12345",
    "plateColor": 2,
    "vin": "LSVAM4187C2184847",
    "orgId": "3000001"
  },
  "data": { }
}
```

| 字段 | 说明 |
|---|---|
| `id` | 消息 ID，字符串（64 位整数，避免 JavaScript 丢精度）。重发不变，用来去重 |
| `type` | 事件类型编码，见第 2 节 |
| `occurredAt` | 平台收到 / 产生事件的时间，ISO-8601 UTC |
| `device` | 终端和车辆。`vehicleId`、`orgId` 是字符串；未建档的终端只有 `terminalId` |
| `data` | 事件内容，每种事件不同 |

约定：时间一律 ISO-8601 UTC；坐标 WGS84；值为空的字段不输出。坐标系、时间格式、小数位、字段名都可以在订阅的报文模板里改，见第 3 节。

## 2. 事件类型和 data

| type | 名称 | data 字段 |
|---|---|---|
| `device.online` | 上线 | `protocol`、`protocolVersion`、`remoteAddress`、`nodeId`、`connectedAt` |
| `device.offline` | 下线 | `protocol`、`reason` |
| `location` | 位置 | 见下方「位置」；另有 `replay`（true 为盲区补传，时间可能早于之前收到的点） |
| `safety.alarm` | 主动安全报警 | `category`（ADAS / DSM / TPMS / BSD）、`typeCode`、`typeName`、`level`（1 / 2）、`status`（0 不可用 1 开始 2 结束）、`alarmId`、`alarmKey`、`attachmentCount`、`dialect`、`alarmTime`、`details`、`position` |
| `safety.attachment` | 报警附件 | `alarmKey`、`alarmNo`、`fileName`、`fileKey`、`size` |
| `media` | 多媒体 | `mediaId`、`mediaType`（0 图像 1 音频 2 视频）、`format`、`eventCode`、`channel`、`fileKey`、`position` |
| `pass-through` | 透传数据 | `passThroughType`、`values`（按传感器模板解析后的值）、`payloadHex` |
| `driver` | 驾驶员身份 | `state`（1 插卡 2 拔卡）、`time`、`readResult`、`name`、`certificateNo`、`issuer`、`validUntil`、`idCardNo` |
| `recorder` | 行驶记录仪数据 | `command`、`data` |
| `energy` | 新能源 / 排放数据 | `protocol`、`vin`、`command`、`collectedAt`、`data` |
| `command.reply` | 指令应答 | `requestMessageId`、`replyMessageId`、`status`、`success`、`body`、`repliedAt` |
| `alarm.raised` | 报警产生 | 见下方「报警」 |
| `alarm.closed` | 报警结束 | 同上，带 `endedAt` |
| `alarm.handled` | 报警处理 | 报警字段 + `result`（CONFIRMED / FALSE_ALARM / IGNORED / RESOLVED）、`remark`、`operator` |

原始报文（`raw`）不支持推送，需要原样转发终端报文请用「808 转发」。

**位置**（`location` 的 data，以及其他事件里的 `position`）：

| 字段 | 说明 |
|---|---|
| `lng`、`lat` | 经纬度，WGS84 |
| `altitude` | 海拔，米 |
| `speed` | 速度，km/h |
| `direction` | 方向，0~359，正北为 0 |
| `gpsTime` | 定位时间 |
| `located`、`accOn` | 是否定位、ACC 是否开 |
| `alarmFlags`、`statusFlags` | 808 报警位、状态位（32 位整数） |
| `mileage`、`fuel`、`recorderSpeed`、`signal`、`satellites` | 里程 km、油量 L、记录仪速度、信号强度、卫星数，终端没报就没有 |
| `extras` | 其他附加信息 |

**报警**（`alarm.*` 的 data）：`alarmId`（字符串）、`source`（TERMINAL / PLATFORM / ACTIVE_SAFETY / ENERGY / UPPER_PLATFORM）、`alarmType`（如 `PLATFORM_OVERSPEED`）、`typeName`、`level`（1 提示 2 一般 3 严重 4 紧急）、`startedAt`、`endedAt`、`detail`、`position`。

后台「订阅 → 预览」可以看到每种事件的样例报文；`GET /api/v1/push/event-types` 返回全部类型和样例 data。

## 3. 过滤条件和报文模板

过滤条件作用在标准报文上，多个条件是「并且」：

```json
[
  {"field": "data.speed", "op": "GT", "value": 80},
  {"field": "data.alarmType", "op": "IN", "value": ["ADAS_FCW", "ADAS_LDW"]},
  {"field": "data.level", "op": "GE", "value": 2}
]
```

比较方式：`EQ` `NE` `GT` `GE` `LT` `LE` `IN` `NOT_IN` `CONTAINS` `EXISTS` `NOT_EXISTS`。数字按数值比（`"2"` 和 `2` 相等）。

模板让推出去的报文直接符合对方已有的格式，对方不用再写转换。模板分两部分，都可选。过滤条件始终按标准报文判断，不受模板影响。

**报文格式**（`format`）作用于整条报文，每项不填就和标准报文一致：

| 字段 | 取值 | 说明 |
|---|---|---|
| `coordinate` | `WGS84`（默认）/ `GCJ02` / `BD09` | 坐标系：GCJ-02 给高德、腾讯地图，BD-09 给百度地图。所有经纬度（位置、报警位置、32960 定位）都会转换；境外坐标和未定位的 0,0 不偏移 |
| `coordinateUnit` | `DEGREE`（默认）/ `MICRO_DEGREE` | 经纬度单位：度（小数），或百万分之一度（整数，同 808 报文） |
| `coordinateScale` | 0~8 | 经纬度保留几位小数，6 位约 0.1 米 |
| `numberScale` | 0~6 | 其他小数（速度、里程、油量等）保留几位，四舍五入；0 位输出整数。本来就是整数的字段不变 |
| `timeFormat` | `ISO_UTC`（默认）/ `ISO_OFFSET` / `DATETIME` / `EPOCH_MILLIS` / `EPOCH_SECONDS` | 时间格式：`2026-12-05T02:30:00Z`、`2026-12-05T10:30:00+08:00`、`2026-12-05 10:30:00`、毫秒时间戳、秒时间戳 |
| `timeZone` | 如 `Asia/Shanghai` | `ISO_OFFSET`、`DATETIME` 按哪个时区换算，不填用平台业务时区（`vh.zone`） |
| `naming` | `CAMEL`（默认）/ `SNAKE` / `PASCAL` | 字段命名：`plateNo` / `plate_no` / `PlateNo`。只改标准字段名，字段映射里自己写的名字不改 |

**字段映射**（`fields`）从标准报文里挑字段、改名、调整层级（点表示嵌套），可以加固定值，可以单独指定某个字段的小数位。没写的字段不输出，`id` 总会保留：

```json
{
  "fields": [
    {"source": "device.plateNo", "target": "vehicle.plate"},
    {"source": "data.lng", "target": "vehicle.lon"},
    {"source": "data.lat", "target": "vehicle.lat"},
    {"source": "data.speed", "target": "vehicle.speed", "scale": 0},
    {"source": "data.gpsTime", "target": "time"},
    {"target": "platformCode", "value": "SZ-001"}
  ],
  "format": {"coordinate": "GCJ02", "coordinateScale": 6, "timeFormat": "DATETIME"}
}
```

输出（经纬度已经转成高德坐标）：

```json
{"id": "...", "vehicle": {"plate": "粤B12345", "lon": 114.062979, "lat": 22.540379, "speed": 62}, "time": "2026-12-05 10:30:00", "platformCode": "SZ-001"}
```

后台编辑订阅时，点「用样例数据预览」可以对照看标准报文和实际推出去的报文。

## 4. Webhook

`POST` 到配置的地址，`Content-Type: application/json; charset=utf-8`。

| 请求头 | 说明 |
|---|---|
| `X-VH-Message-Id` | 消息 ID（单条模式） |
| `X-VH-Batch-Size` | 本次条数（批量模式，请求体是 JSON 数组） |
| `X-VH-Timestamp` | Unix 秒 |
| `X-VH-Signature` | `sha256=` + 十六进制小写的 HMAC-SHA256(密钥, 时间戳 + "." + 请求体原文)，配置了密钥才有 |

**返回 2xx 表示收到。** 408、429、5xx、超时会按指数退避重试；其他 4xx 视为明确拒收，直接进死信（修好后在后台「重新投递」）。

### 验签示例

验签必须用请求体**原始字节**，不要先解析 JSON 再序列化。时间戳和本机相差超过 5 分钟的拒绝，防重放。

Java：

```java
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

public static boolean verify(String secret, String timestamp, String signature, String rawBody) throws Exception {
    long ts = Long.parseLong(timestamp);
    if (Math.abs(System.currentTimeMillis() / 1000 - ts) > 300) {
        return false;
    }
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    String expected = "sha256=" + HexFormat.of().formatHex(
            mac.doFinal((timestamp + "." + rawBody).getBytes(StandardCharsets.UTF_8)));
    return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
            signature.getBytes(StandardCharsets.US_ASCII));
}
```

Python：

```python
import hashlib, hmac, time

def verify(secret: str, timestamp: str, signature: str, raw_body: bytes) -> bool:
    if abs(time.time() - int(timestamp)) > 300:
        return False
    mac = hmac.new(secret.encode(), timestamp.encode() + b"." + raw_body, hashlib.sha256)
    return hmac.compare_digest("sha256=" + mac.hexdigest(), signature)
```

Node.js：

```js
const crypto = require("crypto");

function verify(secret, timestamp, signature, rawBody /* Buffer */) {
  if (Math.abs(Date.now() / 1000 - Number(timestamp)) > 300) return false;
  const mac = crypto.createHmac("sha256", secret).update(timestamp + ".").update(rawBody).digest("hex");
  const expected = Buffer.from("sha256=" + mac);
  const actual = Buffer.from(signature);
  return expected.length === actual.length && crypto.timingSafeEqual(expected, actual);
}
```

## 5. MQTT

每条消息发布一次，主题由模板生成，默认 `vh/{terminalId}/{type}`，可用变量 `{terminalId}`、`{type}`、`{vehicleId}`（未绑定车辆为 `unbound`）。QoS 默认 1。消息体就是报文 JSON。

## 6. Kafka

每条消息一条记录，**消息键是终端号**：同一台车落在同一分区，分区内有序。生产者开启幂等（`enable.idempotence`）、`acks=all`、lz4 压缩；SASL、SSL 等参数在「额外属性」里配（含 password / secret / jaas 的键加密存库）。

## 7. 可靠性

- 每个目标一个有界内存队列和一个投递线程，一个目标坏了不影响其他目标。
- 失败先就地退避重试，还不行落库（outbox）按指数退避继续重试；连续失败触发熔断，暂停一段时间再探测。
- 目标恢复后优先把 outbox 里积压的送完，再送新的，大致保持先后顺序；严格的顺序请按 `occurredAt` 排。
- 超过最大投递次数进死信，可以在后台按条或按时间段重新投递，消息 ID 不变。
- 按目标可以限速（每秒条数）。
- 每个目标的成功、失败、积压、平均耗时按分钟统计，保留 7 天；Micrometer 指标 `vh.push.messages`、`vh.push.latency`、`vh.push.backlog`（标签 `target`）。
