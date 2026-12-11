[简体中文](../development.md) | English

# Development Guidelines

## 1. Environment

| Item | Requirement |
|---|---|
| JDK | 21 (Temurin). The protocol library [iot-protocols](https://github.com/xiaowu-iot/iot-protocols) targets Java 8, while the platform uses Java 21 features |
| Maven | 3.9+ |
| Node.js | 22+, needed only when changing the frontend (`vehicle-hub-web`) |
| Framework | Spring Boot 4.2 (Spring Framework 7, Hibernate 7, Jackson 3, Spring Security 7) |

```bash
mvn -B install                         # build and run tests
mvn -B install -DskipTests -Pweb       # build with the frontend packaged into the jar
java -jar vehicle-hub-server/target/vehicle-hub.jar
```

## 2. Modules

| Module | Package | Contents | Depends on |
|---|---|---|---|
| `vehicle-hub-core` | `core` | Event model, event bus, inter-module interfaces (SPI), geo calculation, file storage | — |
| `vehicle-hub-access` | `access` | 808 / active safety attachment / 19056 / 32960 / HJ 1239 / HJ 1322 access, GB/T 28181 signaling, sessions, command gateway | core, protocol libraries |
| `vehicle-hub-media` | `media` | 1078 stream ingest, HTTP-FLV, playback, intercom, RTMP relay | core, protocol-jt1078 |
| `vehicle-hub-platform` | `platform` | Authentication and permissions, asset registry, monitoring, tracks, alarm rules, geofences, commands, reports, settings, open API | core |
| `vehicle-hub-integration` | `integration` | Data push, 808 forwarding, 809 | core, protocol-jt808 / jt809 |
| `vehicle-hub-ai` | `ai` | Model integration, AI assistance, agents, MCP Server | core, platform, integration |
| `vehicle-hub-server` | — | Entry point and default configuration | all |
| `vehicle-hub-web` | — | Frontend (Vue 3 + Vite + TypeScript) | — |

Package names all start with `io.github.xiaowuiot.vehicle.<module>`. **Modules interact only through the interfaces and events in core** and never reference classes from another module directly (the ai module is the exception, since it works on top of the platform by design).

Inter-module interfaces:

| Interface | Implemented by | Used by |
|---|---|---|
| `EventBus` | core (`LocalEventBus`) | all modules |
| `DeviceDirectory` (terminal ID → vehicle) | platform | access, integration, media |
| `DeviceAuthenticator` (808 registration authentication) | platform | access |
| `SessionRegistry`, `CommandGateway` | access | platform, media, integration, ai |
| `GbSignaling` (GB/T 28181 INVITE, BYE, PTZ, catalog refresh) | access | media, platform |
| `GbCredentials` (GB/T 28181 registration passwords) | platform | access |
| `AccessGuard` (data permissions) | platform | media, integration, ai |
| `FileStore` | core (local) / replaceable | access, platform, media |

## 3. Code Style

**Make good use of Java 21:**

- Use `record` for value objects, DTOs, request/response bodies and events; put validation in the compact constructor.
- Use `sealed` for closed type hierarchies (events, commands, push target configurations) and handle them with `switch` pattern matching instead of `instanceof` chains.
- Virtual threads: `spring.threads.virtual.enabled=true` is already on. For your own background tasks, use `Thread.ofVirtual()` or `Executors.newVirtualThreadPerTaskExecutor()`. Do not wrap IO in `synchronized` inside a virtual thread (it pins the carrier thread); use `ReentrantLock`.
- Prefer newer APIs such as `List.getFirst()`, `String.formatted()`, text blocks and `Math.clamp`.

**Lombok:**

- Use `@Data` for mutable configuration classes and form objects.
- Use `@Getter @Setter` on JPA entities and **never `@Data`** (equals / hashCode would touch lazily loaded associations); entities extend `BaseEntity`.
- Always use constructor injection: `@RequiredArgsConstructor` + `private final`, no field-level `@Autowired`.
- Use `@Slf4j` for logging and include key fields such as the terminal ID; log messages may be in Chinese.
- Everything shown to users (exceptions, validation messages, export headers, notifications) must be localized: on the backend use `Messages` / `BizException.i18n` with resource files `i18n/<module>.properties` (English) and `<module>_zh.properties` (Chinese) in each module; on the frontend put text in `vehicle-hub-web/src/locales/<locale>/<module>.ts` and run `npm run i18n:check` before committing.

**Layering:** `controller` (parameter validation and conversion only) → `service` (business logic, transactions) → `repository`. Within each module, packages are organized by feature (`device`, `alarm`, `push`, ...), not by layer.

## 4. API

- Paths: console APIs `/api/v1/<resource>` (plural nouns), open API `/open/v1/...`, media streams `/media/...`, WebSocket `/ws/...`, MCP `/mcp`.
- Return `ApiResponse<T>` everywhere, and `PageResult<T>` for pagination (page numbers start at 1).
- Throw `BizException(errorCode)` on errors; the global exception handler converts it into an `ApiResponse`. Do not try-catch and return errors inside a controller.
- Validate parameters with `jakarta.validation` annotations + `@Valid`.
- Permissions: `@PreAuthorize("hasAuthority('module:action')")` on methods; see section 6 for the permission list.
- Every API carries OpenAPI annotations (`@Tag`, `@Operation`) with descriptions in Chinese.

## 5. Database

- Flyway manages the schema; scripts live in each module's `src/main/resources/db/migration/`. Version numbers are split into per-module ranges to avoid conflicts:

  | Module | Version range |
  |---|---|
  | platform | V100 ~ V199 |
  | integration | V200 ~ V299 |
  | ai | V300 ~ V399 |
  | access | V400 ~ V499 |
  | media | V500 ~ V599 |

- All modules share a single Flyway history table. A script added later by one module (for example V105 in platform) can have a lower version than one another module has already applied (V500), so the server sets `spring.flyway.out-of-order: true`. This is safe as long as numbering follows the module ranges. Released scripts must never be modified; always add a new script for schema changes.

- SQL must be compatible with both H2 (MySQL mode) and MySQL 8: use only `BIGINT`, `INT`, `SMALLINT`, `VARCHAR`, `TEXT`, `BOOLEAN`, `DOUBLE`, `DECIMAL` and `TIMESTAMP(3)`; no stored procedures, triggers, `ENUM` or `JSON` types (store JSON in `TEXT`).
- Table names are prefixed with `vh_` and column names use underscores; every table has an `id BIGINT` primary key plus `created_at`, `updated_at` and `version` (matching `BaseEntity`).
- Always use `Instant` for time; the database stores UTC.
- Large tables (tracks) skip JPA: write in batches with `JdbcTemplate`, one table per month.

## 6. Permissions

| Module | Permissions |
|---|---|
| platform | `org:view` `org:manage` `user:view` `user:manage` `role:manage` `device:view` `device:manage` `vehicle:view` `vehicle:manage` `monitor:view` `track:view` `alarm:view` `alarm:handle` `rule:manage` `fence:manage` `command:send` `report:view` `setting:manage` `audit:view` `openapi:manage` |
| media | `video:live` `video:playback` `video:talk` |
| integration | `push:view` `push:manage` `forward:manage` `jt809:view` `jt809:manage` |
| ai | `ai:use` `ai:manage` `agent:manage` |

The platform's initialization script writes all of these permissions into the permission table, and the built-in "Administrator" role holds every one of them.

## 7. Configuration

- Each module has one `@ConfigurationProperties` class with the prefix `vh.<module>`. **Defaults are defined in the class**; `application.yml` only needs entries that override a default.
- Default ports: Web 8086, 808 7808, active safety attachments 7809, 1078 ingest 7810, 809 slave link 7812, 809 superior role listener 7813, 32960 7814, HJ 1239 7815, HJ 1322 7816, GB/T 28181 SIP 5060.
- Optional features (MQTT, Kafka, AI) are off by default and do not affect startup when unconfigured.

## 8. Testing

- JUnit 5 + AssertJ. Protocol-related tests use real messages generated by the protocol library, not hand-written hex.
- Business rules (alarm evaluation, geofences, push retries) must have unit tests.
- Tests that need a database use H2 and never connect to external services.

## 9. Commits

- Commit messages are written in Chinese and state clearly what changed.
- Never commit `config/application.yml`, `data/`, `logs/` or secrets.
