[简体中文](push.md) | English

# Data Push Integration Guide

vehicle-hub pushes vehicle data to third-party systems according to "subscriptions". Webhook, MQTT and Kafka are supported, all configured in the console and effective immediately after saving.

- **Push target**: where to send (Webhook URL / MQTT broker / Kafka cluster).
- **Subscription**: which events × which vehicles × which conditions → which target, with an optional message template (coordinate system, precision, time format, field names).

Delivery is **at-least-once**: network jitter or a timeout on the receiving side causes a resend, and the message ID stays the same on resend. **Receivers must deduplicate by `id`.**

## 1. Standard Message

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

| Field | Description |
|---|---|
| `id` | Message ID, a string (a 64-bit integer, sent as a string to avoid precision loss in JavaScript). Unchanged on resend; use it for deduplication |
| `type` | Event type code, see section 2 |
| `occurredAt` | Time the platform received or generated the event, ISO-8601 UTC |
| `device` | Terminal and vehicle. `vehicleId` and `orgId` are strings; a terminal that has not been registered has only `terminalId` |
| `data` | Event content, which differs per event |

Conventions: all times are ISO-8601 UTC; coordinates are WGS84; fields with empty values are omitted. The coordinate system, time format, decimal places and field names can all be changed in the subscription's message template, see section 3.

## 2. Event Types and data

| type | Name | data fields |
|---|---|---|
| `device.online` | Online | `protocol`, `protocolVersion`, `remoteAddress`, `nodeId`, `connectedAt` |
| `device.offline` | Offline | `protocol`, `reason` |
| `location` | Location | See "Location" below; also `replay` (true for blind-spot backfill, whose time may be earlier than points already received) |
| `safety.alarm` | Active safety alarm | `category` (ADAS / DSM / TPMS / BSD), `typeCode`, `typeName`, `level` (1 / 2), `status` (0 unavailable, 1 started, 2 ended), `alarmId`, `alarmKey`, `attachmentCount`, `dialect`, `alarmTime`, `details`, `position` |
| `safety.attachment` | Alarm attachment | `alarmKey`, `alarmNo`, `fileName`, `fileKey`, `size` |
| `media` | Multimedia | `mediaId`, `mediaType` (0 image, 1 audio, 2 video), `format`, `eventCode`, `channel`, `fileKey`, `position` |
| `pass-through` | Pass-through data | `passThroughType`, `values` (values parsed with the sensor template), `payloadHex` |
| `driver` | Driver identity | `state` (1 card inserted, 2 card removed), `time`, `readResult`, `name`, `certificateNo`, `issuer`, `validUntil`, `idCardNo` |
| `recorder` | Driving recorder data | `command`, `data` |
| `energy` | New energy / emission data | `protocol`, `vin`, `command`, `collectedAt`, `data` |
| `command.reply` | Command reply | `requestMessageId`, `replyMessageId`, `status`, `success`, `body`, `repliedAt` |
| `alarm.raised` | Alarm raised | See "Alarm" below |
| `alarm.closed` | Alarm ended | Same as above, with `endedAt` |
| `alarm.handled` | Alarm handled | Alarm fields + `result` (CONFIRMED / FALSE_ALARM / IGNORED / RESOLVED), `remark`, `operator` |

Raw messages (`raw`) cannot be pushed. To forward terminal messages unchanged, use "808 forwarding".

**Location** (the data of `location`, and `position` in other events):

| Field | Description |
|---|---|
| `lng`, `lat` | Longitude and latitude, WGS84 |
| `altitude` | Altitude, meters |
| `speed` | Speed, km/h |
| `direction` | Heading, 0~359, with due north as 0 |
| `gpsTime` | Fix time |
| `located`, `accOn` | Whether a fix is available, whether ACC is on |
| `alarmFlags`, `statusFlags` | 808 alarm flags and status flags (32-bit integers) |
| `mileage`, `fuel`, `recorderSpeed`, `signal`, `satellites` | Mileage in km, fuel in L, recorder speed, signal strength, satellite count; absent if the terminal did not report them |
| `extras` | Other additional information |

**Alarm** (the data of `alarm.*`): `alarmId` (string), `source` (TERMINAL / PLATFORM / ACTIVE_SAFETY / ENERGY / UPPER_PLATFORM), `alarmType` (such as `PLATFORM_OVERSPEED`), `typeName`, `level` (1 notice, 2 minor, 3 serious, 4 urgent), `startedAt`, `endedAt`, `detail`, `position`.

In the console, "Subscriptions → Preview" shows a sample message for each event; `GET /api/v1/push/event-types` returns all types with sample data.

## 3. Filters and Message Templates

Filters apply to the standard message; multiple conditions are combined with AND:

```json
[
  {"field": "data.speed", "op": "GT", "value": 80},
  {"field": "data.alarmType", "op": "IN", "value": ["ADAS_FCW", "ADAS_LDW"]},
  {"field": "data.level", "op": "GE", "value": 2}
]
```

Operators: `EQ` `NE` `GT` `GE` `LT` `LE` `IN` `NOT_IN` `CONTAINS` `EXISTS` `NOT_EXISTS`. Numbers are compared by value (`"2"` equals `2`).

A template makes the pushed message match the format the receiver already uses, so the receiver needs no conversion code. A template has two optional parts. Filters are always evaluated against the standard message and are not affected by the template.

**Message format** (`format`) applies to the whole message; any item left out stays the same as the standard message:

| Field | Values | Description |
|---|---|---|
| `coordinate` | `WGS84` (default) / `GCJ02` / `BD09` | Coordinate system: GCJ-02 for AMap and Tencent Maps, BD-09 for Baidu Maps. All longitudes and latitudes (location, alarm position, 32960 position) are converted; coordinates outside China and unlocated 0,0 are not shifted |
| `coordinateUnit` | `DEGREE` (default) / `MICRO_DEGREE` | Unit for longitude and latitude: degrees (decimal), or millionths of a degree (integer, as in 808 messages) |
| `coordinateScale` | 0~8 | Decimal places kept for longitude and latitude; 6 places is about 0.1 m |
| `numberScale` | 0~6 | Decimal places kept for other decimals (speed, mileage, fuel, etc.), rounded; 0 outputs an integer. Fields that are already integers are unchanged |
| `timeFormat` | `ISO_UTC` (default) / `ISO_OFFSET` / `DATETIME` / `EPOCH_MILLIS` / `EPOCH_SECONDS` | Time format: `2026-12-05T02:30:00Z`, `2026-12-05T10:30:00+08:00`, `2026-12-05 10:30:00`, millisecond timestamp, second timestamp |
| `timeZone` | e.g. `Asia/Shanghai` | Time zone used by `ISO_OFFSET` and `DATETIME`; if omitted, the platform's business time zone (`vh.zone`) is used |
| `naming` | `CAMEL` (default) / `SNAKE` / `PASCAL` | Field naming: `plateNo` / `plate_no` / `PlateNo`. Only standard field names are changed; names you write yourself in field mappings are left alone |

**Field mapping** (`fields`) selects fields from the standard message, renames them and adjusts their nesting (dots denote nesting). You can add fixed values and set the decimal places of an individual field. Fields not listed are not output, and `id` is always kept:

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

Output (longitude and latitude already converted to AMap coordinates):

```json
{"id": "...", "vehicle": {"plate": "粤B12345", "lon": 114.062979, "lat": 22.540379, "speed": 62}, "time": "2026-12-05 10:30:00", "platformCode": "SZ-001"}
```

When editing a subscription in the console, click "Preview with sample data" to compare the standard message with what is actually pushed.

## 4. Webhook

`POST` to the configured URL with `Content-Type: application/json; charset=utf-8`.

| Request header | Description |
|---|---|
| `X-VH-Message-Id` | Message ID (single mode) |
| `X-VH-Batch-Size` | Number of messages in this request (batch mode; the body is a JSON array) |
| `X-VH-Timestamp` | Unix seconds |
| `X-VH-Signature` | `sha256=` + lowercase hex of HMAC-SHA256(secret, timestamp + "." + raw request body); present only if a secret is configured |

**A 2xx response means received.** 408, 429, 5xx and timeouts are retried with exponential backoff; other 4xx responses are treated as an explicit rejection and go straight to the dead letter queue (redeliver from the console once fixed).

### Signature Verification Examples

Verify against the **raw bytes** of the request body; do not parse the JSON and serialize it again. Reject requests whose timestamp differs from local time by more than 5 minutes, to prevent replay.

Java:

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

Python:

```python
import hashlib, hmac, time

def verify(secret: str, timestamp: str, signature: str, raw_body: bytes) -> bool:
    if abs(time.time() - int(timestamp)) > 300:
        return False
    mac = hmac.new(secret.encode(), timestamp.encode() + b"." + raw_body, hashlib.sha256)
    return hmac.compare_digest("sha256=" + mac.hexdigest(), signature)
```

Node.js:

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

Each message is published once, with the topic generated from a template. The default is `vh/{terminalId}/{type}`, and the available variables are `{terminalId}`, `{type}` and `{vehicleId}` (`unbound` if no vehicle is bound). QoS defaults to 1. The payload is the message JSON.

## 6. Kafka

One record per message, with the **terminal ID as the message key**: all messages of one vehicle land in the same partition and are ordered within it. The producer uses idempotence (`enable.idempotence`), `acks=all` and lz4 compression; SASL, SSL and similar settings go in "Extra properties" (keys containing password / secret / jaas are stored encrypted).

## 7. Reliability

- Each target has its own bounded in-memory queue and delivery thread, so one failing target does not affect the others.
- On failure, delivery is first retried in place with backoff; if that still fails, the message is written to the database (outbox) and retried with exponential backoff. Consecutive failures trip a circuit breaker, which pauses delivery for a while and then probes again.
- After a target recovers, the backlog in the outbox is delivered first and then new messages, which roughly preserves order; for strict ordering, sort by `occurredAt`.
- Messages that exceed the maximum number of delivery attempts go to the dead letter queue. They can be redelivered in the console individually or by time range, with the same message ID.
- Each target can be rate-limited (messages per second).
- Success, failure, backlog and average latency per target are aggregated per minute and kept for 7 days; Micrometer metrics are `vh.push.messages`, `vh.push.latency` and `vh.push.backlog` (tag `target`).
