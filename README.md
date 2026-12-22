<div align="center">

# vehicle-hub（小物车辆设备平台）

**开源的通用车辆设备平台**

终端接入 → 实时监控 → 报警处置 → 视频 → 数据推送 → AI 值守，一个平台走完

[English](README.en.md) · [在线体验](https://vehicle.xiaowuiot.com) · [快速开始](#快速开始) · [功能一览](#功能一览) · [文档](#文档) · [版本历史](#版本历史) · [配套教程](https://learn.xiaowuiot.com)

[![版本](https://img.shields.io/badge/%E7%89%88%E6%9C%AC-v0.1.0-brightgreen)](#版本历史)
[![许可证](https://img.shields.io/badge/%E8%AE%B8%E5%8F%AF%E8%AF%81-Apache--2.0-blue)](LICENSE)
[![JDK](https://img.shields.io/badge/JDK-21-orange)](#开发)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6db33f)](#开发)
[![QQ](https://img.shields.io/badge/QQ-177183719-12B7F5?logo=tencentqq&logoColor=white)](#联系作者)

</div>

<p align="center"><img src="docs/images/screen.jpg" alt="监控指挥大屏" width="100%"></p>

## 亮点

- **标准协议全覆盖**：JT/T 808（2011 / 2013 / 2019 混接）、JT/T 1078 音视频、JT/T 809 上下级平台、主动安全（苏标、粤标、浙标、川标等地方标准）、GB/T 19056 行驶记录仪、GB/T 32960 新能源车、HJ 1239 重型柴油车、HJ 1322 非道路移动机械、GB/T 28181（2016 / 2022）车载云台、球机、NVR
- **AI 加持的监控指挥大屏**：真实底图上实时显示车辆和报警；点车直接看轨迹、实时视频、录像回放、对讲、下发指令；AI 定时播报态势，AI 值守给每条新报警出处置建议并可一键执行
- **报警闭环**：终端报警、平台规则（超速、疲劳、离线、围栏、偏离路线等）、主动安全统一处置；附件缺失时一键调取报警时段的录像和轨迹还原现场
- **视频开箱即用**：1078 实时视频按需拉流、多人共享一路，录像回放、双向对讲；国标通道绑到车辆上，和 1078 通道并排看、在页面上控云台；经 ZLMediaKit 给第三方提供 FLV、WS-FLV、HLS（m3u8）、fMP4（mp4）、TS、RTSP、RTMP、WebRTC 地址
- **数据按需推送**：Webhook / MQTT / Kafka 订阅推送，字段名、精度、时间格式可配，坐标一键转高德 / 百度；808 转发、809 上报、开放接口
- **终端运维可视化**：参数分组设置、1078 视频配置、远程控制、单台远程升级，不用记参数 ID
- **一个 jar 起步，可拆分部署**：内置 H2 单机即可运行，生产切 MySQL 8；接入、媒体、平台、互联、AI 按角色启用
- **中英文双语**：界面、接口返回信息、文档都提供中英文

## 界面预览

<table>
  <tr>
    <td width="50%"><img src="docs/images/monitor.jpg" alt="实时监控"><br><p align="center">实时监控：车辆列表、地图、车辆详情、视频和指令</p></td>
    <td width="50%"><img src="docs/images/track.jpg" alt="轨迹回放"><br><p align="center">轨迹回放：速度曲线、停留点、倍速播放</p></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/images/alarms.jpg" alt="报警处置"><br><p align="center">报警处置：终端报警、平台规则、主动安全统一处理</p></td>
    <td width="50%"><img src="docs/images/ops.jpg" alt="平台监控"><br><p align="center">平台监控：节点角色、主机和 JVM、报文累计、三方通信状态</p></td>
  </tr>
</table>

## 架构

<p align="center"><img src="docs/images/architecture.png" alt="vehicle-hub 整体架构" width="100%"></p>

终端经接入层、媒体层进来，统一变成事件发到事件总线，平台、互联、AI 各自订阅。单机时这些角色都在一个 jar 里，规模大了同一个 jar 起多份、每份只开一部分角色。详见 [架构说明](docs/architecture.md)。

## 快速开始

需要 JDK 21、Maven 3.9+、Node.js 22。

```bash
# 1. 安装协议库（尚未发布到 Maven 中央仓库）
git clone https://github.com/xiaowu-iot/iot-protocols.git
(cd iot-protocols && mvn -B install -DskipTests)

# 2. 构建平台（含前端）
git clone https://github.com/xiaowu-iot/vehicle-hub.git && cd vehicle-hub
(cd vehicle-hub-web && npm ci && npm run build)
mvn -B install -DskipTests -Pweb

# 3. 启动
java -jar vehicle-hub-server/target/vehicle-hub.jar
```

- 浏览器打开 <http://localhost:8086>，管理员 `admin` 的初始密码在首次启动日志里（只打印一次）。
- 把终端的服务器地址设为本机 IP、端口 `7808`。未登记的终端默认自动建档，也可配置为进入「注册审核」或直接拒绝。
- 终端能访问到的本机地址填在 `vh.public-host`：主动安全附件和视频推流地址会按它下发给终端。
- 接国标设备（车载云台、球机、NVR）：设备里 SIP 服务器填本机 IP、端口 `5060`，服务器编码、域、默认密码见后台「系统管理 → 国标接入」。看国标设备的画面需要部署 ZLMediaKit（Docker 的 `media` 档位），见 [国标接入](docs/gb28181.md)。
- 级联到上级国标平台（把车辆的 1078 视频以 28181 给公安、城管、应急等平台）：后台「平台互联 → 国标级联」填上级给的编码和密码，本地端口 `5061`（UDP），同样需要 ZLMediaKit，见 [国标接入](docs/gb28181.md) 第 9 节。
- 手边没有终端：用配套的车辆设备模拟器 [Wusim](#配套工具) 批量模拟 808 终端和 32960 新能源车连上来。
- 默认使用内置 H2，数据在 `./data`。生产环境改用 MySQL 8，参考 [config/application.yml.example](config/application.yml.example)。
- 附件、照片、升级包默认存在本地目录 `./data/files`。文件多或者多机部署时可以换成对象存储：`vh.storage.s3.provider` 选 `aws` / `minio` / `aliyun` / `tencent`，一般只要再填 region、桶名和密钥（MinIO 再填地址）；其他 S3 兼容服务用 `custom`。四家的写法和注意事项（OSS、COS 只支持虚拟主机风格，MinIO 用路径风格）见 [文件存储](docs/storage.md)。
- 要用域名、HTTPS 访问页面：前面放 Nginx，视频和实时推送走 WebSocket，配置见 [网页端反向代理](docs/reverse-proxy.md)。
- 终端要走 TLS：在平台前面放 HAProxy 或云负载均衡卸载 TLS，各接入端口打开 `proxy-protocol` 拿终端真实地址，见 [TLS 与负载均衡](docs/tls-proxy.md)。

### Docker

```bash
docker compose -f docker/compose.yaml up -d                   # 平台 + MySQL
docker compose -f docker/compose.yaml --profile media up -d   # 再加 ZLMediaKit（视频转发、国标设备点播）
docker compose -f docker/compose.yaml --profile storage up -d # 再加 MinIO（对象存储，配置见 docs/storage.md）
```

## 功能一览

- **设备接入**：JT/T 808-2011 / 2013 / 2019 混接，按终端或型号指定协议版本和主动安全地方标准；报警附件服务；GB/T 19056、GB/T 32960、HJ 1239、HJ 1322；GB/T 28181 设备注册（摘要认证 MD5 / SHA-256）、心跳、目录、设备信息、移动位置订阅；未登记终端自动建档、待审核或拒绝
- **实时监控**：WebSocket 推送，上千辆车流畅显示；按组织分组的车辆树；23 种俯视车标随车型显示、颜色表示状态；设备影子、报文监视
- **轨迹回放**：按车速着色（正常绿色、超速红色，越快越深）、信号缺失画虚线；停留点、里程统计、漂移过滤
- **历史数据**：每个定位点的全部字段，含油量、信号、卫星数和其余位置附加信息（和轨迹存在同一张月表、同一条时间轴），可选列、导出 Excel / CSV，开放接口也能查
- **报警**：终端报警位、平台规则（超速、疲劳、离线、超时停车、围栏进出、区域超速、停留、偏离路线）、主动安全；报警时段录像和轨迹回放；处置闭环；钉钉、企业微信、飞书、邮件、Webhook 通知
- **视频**：JT/T 1078 实时视频、录像查询与回放、随路声音、双向对讲、云台控制（0x9301~0x9306）；终端按通道列表配置，通道号可以跳号、可标云台；视频监控按组织树选车，主子码流切换；国标通道实时点播（按需 INVITE、多人共享、没人看自动 BYE）和云台控制（方向、变倍、聚焦、光圈）
- **监控大屏**：1920×1080 自适应；车辆状态、今日运营、组织分布、里程排行、报警分析和趋势；点车看轨迹、视频、回放、对讲、下发指令
- **AI 与 Agent**：AI 播报、AI 报警处置建议（可按级别自动处置）、主动安全报警图片复核、报文解读、接入诊断、安全日报、平台助手（查询和下发常用指令，写操作需人确认）、运维值守、MCP Server；模型自行配置（OpenAI 兼容接口或 Claude），未配置时播报和处置建议按模板与规则工作
- **平台互联**：数据推送（订阅、过滤、报文模板、失败重试、熔断、死信重投）、808 转发（一车多平台）、JT/T 809 上下级平台、GB/T 28181 级联（作为下级平台注册到公安、城管、应急等视频联网平台，车辆的 1078 视频转成 28181 推上去，终端不用改）、开放接口（令牌分只读 / 指令权限）
- **终端运维**：分组参数读写、1078 音视频参数与通道配置、重启、恢复出厂、切换服务器、远程升级
- **台账与权限**：组织、车辆、终端、终端型号、SIM 卡、驾驶员、传感器模板；角色与数据权限；导入导出
- **平台监控**：CPU、内存、连接数、视频流、推送积压，各条推送 / 转发 / 809 链路状态，24 小时运行曲线

平台不包含行业业务。行业系统通过数据推送、开放接口或 MCP 接入。

## 端口

| 端口 | 用途 |
|---|---|
| 8086 | Web：后台、接口、视频播放、WebSocket |
| 7808 | JT/T 808 终端接入 |
| 7809 | 主动安全报警附件 |
| 7810 | JT/T 1078 音视频收流 |
| 7812 | JT/T 809 从链路（作为下级） |
| 7813 | JT/T 809 接收下级平台（作为上级，默认关闭） |
| 7814 / 7815 / 7816 | GB/T 32960 / HJ 1239 / HJ 1322 |
| 5060（UDP + TCP） | GB/T 28181 SIP 信令 |
| 5061（UDP） | GB/T 28181 级联（作为下级平台连上级），没有启用的上级时不占用 |
| 30000-35000（UDP + TCP） | GB/T 28181 收流，在 ZLMediaKit 上（`rtp_proxy.port_range`，每路点播一个端口，可以改小） |

## 版本历史

| 版本 | 日期 | 主要内容 |
|---|---|---|
| v0.1.0 | 2026-12-05 | 首个版本：808 / 1078 / 809 / 主动安全 / 19056 / 32960 / HJ 1239 接入，实时监控、轨迹、报警、视频、监控大屏、数据推送、终端运维、AI 与 Agent、中英文双语 |

1.0 之前接口可能调整，升级前请查看对应版本说明。

## 配套工具

**[Wusim 车辆设备模拟器](https://wusim.xiaowuiot.com)**：开源、跨平台（Windows / Linux）的桌面工具，不用真机就能测平台。

- 批量生成上千台 JT/T 808（2011 / 2013 / 2019）终端和 GB/T 32960 新能源车，沿真实道路行驶，按场景报警（超速、疲劳、紧急报警、盲区补传……）
- 报文工作台：选消息出报文、粘贴即解析；平台下发的指令可以故意回失败、不回、延迟，专测平台的异常处理
- 源码：GitHub <https://github.com/xiaowu-iot/wusim> · Gitee <https://gitee.com/xiaowu-iot/wusim>
- 下载：[GitHub Releases](https://github.com/xiaowu-iot/wusim/releases/latest) · [使用文档](https://wusim.xiaowuiot.com/guide.html)

## 文档

| 文档 | 说明 |
|---|---|
| [架构说明](docs/architecture.md) | 模块划分、事件模型、部署角色 |
| [开发规范](docs/development.md) | 环境、构建、编码和测试约定 |
| [数据推送](vehicle-hub-integration/docs/push.md) | 报文格式、报文模板、签名校验 |
| [视频转发](vehicle-hub-media/docs/forwarding.md) | 经 ZLMediaKit 给第三方 FLV / WS-FLV / HLS（m3u8）/ fMP4（mp4）/ TS / RTSP / RTMP / WebRTC |
| [国标接入](docs/gb28181.md) | GB/T 28181 设备接入、点播、云台、绑定车辆、级联到上级国标平台、端口和 ZLMediaKit 配置 |
| [文件存储](docs/storage.md) | 本地目录或 S3 兼容对象存储（AWS S3、MinIO、OSS、COS）的配置、下载方式、从本地迁移 |
| [网页端反向代理](docs/reverse-proxy.md) | 用 Nginx 做域名和 HTTPS：WebSocket 转发、平台配置、视频播不了的排查 |
| [TLS 与负载均衡](docs/tls-proxy.md) | 终端走 TLS：前置 HAProxy / 云负载均衡卸载 TLS，接入端口开 PROXY 协议拿终端真实地址 |
| [MCP](vehicle-hub-ai/docs/mcp.md) | 让 Claude 等 Agent 直接使用平台 |
| [前端开发](vehicle-hub-web/README.md) | 前端工程、多语言约定 |

## 开发

```bash
mvn -B install                                  # 构建并运行后端测试
cd vehicle-hub-web
npm run dev                                     # 前端开发服务器（代理到 8086）
npm run type-check && npm run lint && npm run i18n:check
```

## 目录结构

```
vehicle-hub-core/          共享内核：事件模型、事件总线、模块间接口、地理计算、文件存储
vehicle-hub-access/        终端接入：808、主动安全附件、19056、32960 / HJ 1239 / HJ 1322、28181 SIP 信令，会话与指令网关
vehicle-hub-media/         媒体：1078 收流、HTTP-FLV、回放、对讲、视频转发、国标点播调度（ZLMediaKit）
vehicle-hub-platform/      平台：认证权限、台账、监控、轨迹、报警、围栏、通知、报表、远程升级、开放接口、大屏
vehicle-hub-integration/   平台互联：数据推送、808 转发、809、28181 级联
vehicle-hub-ai/            AI 与 Agent：模型接入、AI 辅助、平台助手、运维值守、MCP Server
vehicle-hub-server/        启动入口：一个 jar 按角色（vh.roles）启用各模块
vehicle-hub-web/           前端：Vite + Vue 3 + TypeScript + Element Plus
docker/                    Dockerfile 与 compose
config/                    配置示例
docs/                      架构与开发文档
```

技术栈：JDK 21（虚拟线程、record、sealed + 模式匹配）、Spring Boot 4.2、Netty、H2 / MySQL 8 + Flyway、Vue 3。协议编解码在 [iot-protocols](https://github.com/xiaowu-iot/iot-protocols)。

## 支持项目

如果 vehicle-hub 对你有帮助，欢迎点个 ⭐ Star，或者推荐给身边做车辆平台的朋友，这是对项目最大的支持。

遇到问题、有好的想法，欢迎提 Issue，每条都会看。

如果你愿意，也可以请作者喝杯咖啡，所有支持都会用在项目的持续维护上。谢谢！

<p>
  <img src="docs/images/sponsor-card-wechat.png" alt="微信支付" width="240">
  &emsp;&emsp;&emsp;&emsp;&emsp;
  <img src="docs/images/sponsor-card-alipay.png" alt="支付宝" width="240">
</p>

付款时请核对收款方为「小物学长」，收款码以本仓库（GitHub xiaowu-iot/vehicle-hub、Gitee 官方仓库）为准，其他地方的复制品与本项目无关。

名单按付款记录显示的昵称列出（已打码）；想换成别的昵称或附上 GitHub 主页，可以提个 Issue、加 QQ 177183719，或在公众号私信告诉我。

### 致谢

| 昵称 | 时间 |
|---|---|
| 🦊\*u | 2026-12 |

[查看全部致谢名单](https://github.com/xiaowu-iot/.github/blob/main/SPONSORS.md)

## 许可证

[Apache-2.0](LICENSE)，见 [NOTICE](NOTICE)。

## 联系作者

作者：小物学长

- **QQ**：177183719
- **邮箱**：177183719@qq.com
- 使用问题、功能建议欢迎提 [Issue](https://github.com/xiaowu-iot/vehicle-hub/issues)；平台开发的系统讲解见[配套教程](https://learn.xiaowuiot.com)
