简体中文 | [English](en/development.md)

# 开发规范

## 1. 环境

| 项 | 要求 |
|---|---|
| JDK | 21（Temurin），协议库 [iot-protocols](https://github.com/xiaowu-iot/iot-protocols) 编译目标是 8，平台用 21 的特性 |
| Maven | 3.9+ |
| Node.js | 22+，只有改前端（`vehicle-hub-web`）时需要 |
| 框架 | Spring Boot 4.2（Spring Framework 7、Hibernate 7、Jackson 3、Spring Security 7） |

```bash
mvn -B install                         # 构建并跑测试
mvn -B install -DskipTests -Pweb       # 连前端一起打进 jar
java -jar vehicle-hub-server/target/vehicle-hub.jar
```

## 2. 模块

| 模块 | 包 | 内容 | 依赖 |
|---|---|---|---|
| `vehicle-hub-core` | `core` | 事件模型、事件总线、模块之间的接口（SPI）、地理计算、文件存储 | — |
| `vehicle-hub-access` | `access` | 808 / 主动安全附件 / 19056 / 32960 / HJ 1239 / HJ 1322 接入，GB/T 28181 信令，会话，指令网关 | core、协议库 |
| `vehicle-hub-media` | `media` | 1078 收流、HTTP-FLV、回放、对讲、RTMP 转推 | core、protocol-jt1078 |
| `vehicle-hub-platform` | `platform` | 认证权限、台账、监控、轨迹、报警规则、围栏、指令、报表、设置、开放接口 | core |
| `vehicle-hub-integration` | `integration` | 数据推送、808 转发、809 | core、protocol-jt808 / jt809 |
| `vehicle-hub-ai` | `ai` | 模型接入、AI 辅助、Agent、MCP Server | core、platform、integration |
| `vehicle-hub-server` | — | 启动入口和默认配置 | 全部 |
| `vehicle-hub-web` | — | 前端（Vue 3 + Vite + TypeScript） | — |

包名统一以 `io.github.xiaowuiot.vehicle.<模块>` 开头。**模块之间只通过 core 里的接口和事件交互**，不直接引用别的模块的类（ai 模块除外，它本来就是在平台之上做事）。

模块之间的接口：

| 接口 | 谁实现 | 谁用 |
|---|---|---|
| `EventBus` | core（`LocalEventBus`） | 所有模块 |
| `DeviceDirectory`（终端号 → 车辆） | platform | access、integration、media |
| `DeviceAuthenticator`（808 注册鉴权） | platform | access |
| `SessionRegistry`、`CommandGateway` | access | platform、media、integration、ai |
| `GbSignaling`（国标点播、挂断、云台、刷新目录） | access | media、platform |
| `GbCredentials`（国标设备注册密码） | platform | access |
| `AccessGuard`（数据权限） | platform | media、integration、ai |
| `FileStore` | core（本地）/ 可替换 | access、platform、media |

## 3. 代码风格

**用好 Java 21：**

- 值对象、DTO、请求响应体、事件都用 `record`；需要校验的在紧凑构造器里校验。
- 封闭的类型层次用 `sealed`（事件、指令、推送目标配置），处理时用 `switch` 模式匹配，不写 `instanceof` 链。
- 虚拟线程：`spring.threads.virtual.enabled=true` 已打开；自己起后台任务用 `Thread.ofVirtual()` 或 `Executors.newVirtualThreadPerTaskExecutor()`。虚拟线程里不要用 `synchronized` 包住 IO（会钉住载体线程），用 `ReentrantLock`。
- `List.getFirst()`、`String.formatted()`、文本块、`Math.clamp` 这类新 API 优先。

**Lombok：**

- 可变的配置类、表单对象用 `@Data`。
- JPA 实体用 `@Getter @Setter`，**不要用 `@Data`**（equals / hashCode 会碰延迟加载的关联），继承 `BaseEntity`。
- 依赖注入一律构造器注入：`@RequiredArgsConstructor` + `private final`，不用字段 `@Autowired`。
- 日志 `@Slf4j`，带上终端号等关键字段；日志可以用中文。
- 返回给用户的信息（异常、校验提示、导出表头、通知内容）一律走多语言：后端用 `Messages` / `BizException.i18n`，资源文件在各模块 `i18n/<模块>.properties`（英文）和 `<模块>_zh.properties`（中文）；前端文案放 `vehicle-hub-web/src/locales/<语言>/<模块>.ts`，提交前跑 `npm run i18n:check`。

**分层：** `controller`（只做参数校验和转换）→ `service`（业务、事务）→ `repository`。每个模块按功能分包（`device`、`alarm`、`push`……），不按层分包。

## 4. 接口

- 路径：后台接口 `/api/v1/<资源>`（复数名词），开放接口 `/open/v1/...`，媒体流 `/media/...`，WebSocket `/ws/...`，MCP `/mcp`。
- 返回统一用 `ApiResponse<T>`，分页用 `PageResult<T>`（页码从 1 开始）。
- 出错抛 `BizException(错误码)`，由全局异常处理转成 `ApiResponse`；不要在 controller 里 try-catch 返回错误。
- 参数校验用 `jakarta.validation` 注解 + `@Valid`。
- 权限：方法上 `@PreAuthorize("hasAuthority('模块:动作')")`，权限点见第 6 节。
- 所有接口写 OpenAPI 注解（`@Tag`、`@Operation`），中文说明。

## 5. 数据库

- Flyway 管理表结构，脚本放各模块 `src/main/resources/db/migration/`。版本号按模块分段，避免冲突：

  | 模块 | 版本段 |
  |---|---|
  | platform | V100 ~ V199 |
  | integration | V200 ~ V299 |
  | ai | V300 ~ V399 |
  | access | V400 ~ V499 |
  | media | V500 ~ V599 |

- 各模块共用一张 Flyway 历史表，模块后加的脚本（比如 platform 的 V105）版本号会小于别的模块已经执行过的版本（V500），所以服务端配置了 `spring.flyway.out-of-order: true`，按版本段编号的前提下这是安全的。已经发布的脚本不能再改，改表结构一律加新脚本。

- SQL 同时兼容 H2（MySQL 模式）和 MySQL 8：只用 `BIGINT`、`INT`、`SMALLINT`、`VARCHAR`、`TEXT`、`BOOLEAN`、`DOUBLE`、`DECIMAL`、`TIMESTAMP(3)`；不用存储过程、触发器、`ENUM`、`JSON` 类型（JSON 存 `TEXT`）。
- 表名前缀 `vh_`，列名下划线；每张表有 `id BIGINT` 主键、`created_at`、`updated_at`、`version`（对应 `BaseEntity`）。
- 时间一律 `Instant`，数据库存 UTC。
- 大表（轨迹）不用 JPA，用 `JdbcTemplate` 批量写，按月分表。

## 6. 权限点

| 模块 | 权限点 |
|---|---|
| platform | `org:view` `org:manage` `user:view` `user:manage` `role:manage` `device:view` `device:manage` `vehicle:view` `vehicle:manage` `monitor:view` `track:view` `alarm:view` `alarm:handle` `rule:manage` `fence:manage` `command:send` `report:view` `setting:manage` `audit:view` `openapi:manage` |
| media | `video:live` `video:playback` `video:talk` |
| integration | `push:view` `push:manage` `forward:manage` `jt809:view` `jt809:manage` |
| ai | `ai:use` `ai:manage` `agent:manage` |

platform 的初始化脚本把这些权限点全部写进权限表，内置「管理员」角色拥有全部权限。

## 7. 配置

- 每个模块一个 `@ConfigurationProperties` 类，前缀 `vh.<模块>`，**默认值写在类里**，`application.yml` 只在需要改默认值时写。
- 端口默认值：Web 8086，808 7808，主动安全附件 7809，1078 收流 7810，809 从链路 7812，809 上级角色监听 7813，32960 7814，HJ 1239 7815，HJ 1322 7816，GB/T 28181 SIP 5060。
- 可选功能（MQTT、Kafka、AI）默认关闭，没配置时不影响启动。

## 8. 测试

- JUnit 5 + AssertJ。协议相关的测试用协议库生成的真实报文，不手写十六进制。
- 业务规则（报警判断、围栏、推送重试）必须有单元测试。
- 需要数据库的测试用 H2，不连外部服务。

## 9. 提交

- 提交信息用中文，说清楚改了什么。
- 不提交 `config/application.yml`、`data/`、`logs/`、密钥。
