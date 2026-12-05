简体中文 | [English](mcp.en.md)

# MCP Server：让 Claude 等外部 Agent 接入 vehicle-hub

vehicle-hub 在 `/mcp` 提供 MCP（Model Context Protocol）服务端，把平台助手用的工具开放给外部 Agent：Claude Desktop、Claude Code、Cursor，或者你自己写的行业 Agent。行业业务（环卫、物流……）不进平台，通过 MCP 拿平台的数据和能力。

| 项 | 说明 |
|---|---|
| 传输 | Streamable HTTP：`POST /mcp` 收发 JSON-RPC 2.0，响应为 `application/json`；`GET /mcp` 返回 405（服务端不主动推送）；`DELETE /mcp` 返回 204 |
| 协议版本 | `2025-11-25`，兼容 `2025-06-18`、`2025-03-26`（initialize 时协商） |
| 方法 | `initialize`、`ping`、`tools/list`、`tools/call`，客户端通知（`notifications/*`）不回复 |
| 认证 | `Authorization: Bearer vhk_...`（后台创建的 MCP 访问密钥） |
| 权限 | 工具在密钥绑定用户的身份下执行：权限点、数据权限和这个用户在后台登录时完全一样 |

## 1. 开启

`config/application.yml`：

```yaml
vh:
  ai:
    enabled: true          # AI 总开关，默认关闭
    mcp:
      enabled: true        # 默认开启（总开关打开后生效）
      allowed-origins: []  # 浏览器里直接调用时才需要配置，桌面端 / 命令行客户端不带 Origin
```

MCP 不需要配置模型：工具都是平台自己的查询，模型在客户端那边。

## 2. 创建访问密钥

后台「AI 设置 → MCP 密钥」（权限点 `agent:manage`），或者调接口：

```bash
curl -X POST https://平台地址/api/v1/ai/mcp-keys \
  -H "Authorization: Bearer <登录令牌>" -H "Content-Type: application/json" \
  -d '{"name": "Claude Desktop", "allowWrite": false}'
```

返回里的 `data.key`（`vhk_` 开头）**只显示这一次**，平台只存它的哈希，丢了只能删掉重建。

- 默认绑定当前用户；超级管理员可以用 `userId` 绑定其他用户。建议专门建一个只有查询权限、只能看相关组织的账号给外部 Agent 用。
- 默认只开放只读工具。`allowWrite: true` 时写工具（下发文本、拍照、建推送订阅、回答查岗……）也会出现，但它们**只生成待确认动作**，要有人在平台后台「AI → 待确认动作」里确认才会执行。
- 可以设置 `expiresAt` 过期时间；停用或删除后立即失效。

## 3. 在 Claude Code 里连接

```bash
claude mcp add --transport http vehicle-hub https://平台地址/mcp \
  --header "Authorization: Bearer vhk_你的密钥"
```

或者在项目根目录的 `.mcp.json` 里配置（密钥放环境变量，别提交到仓库）：

```json
{
  "mcpServers": {
    "vehicle-hub": {
      "type": "http",
      "url": "https://平台地址/mcp",
      "headers": { "Authorization": "Bearer ${VH_MCP_KEY}" }
    }
  }
}
```

连上后在 Claude Code 里输入 `/mcp` 能看到 vehicle-hub 和它的工具，直接问「粤B12345 现在在哪」「昨天主动安全报警最多的 5 辆车」即可。

## 4. 在 Claude Desktop 里连接

Claude Desktop 的「设置 → 连接器」添加自定义连接器时不能填自定义请求头，所以用本地桥接工具 [`mcp-remote`](https://www.npmjs.com/package/mcp-remote)（需要 Node.js）把带密钥的 HTTP 服务转成本地进程。编辑 `claude_desktop_config.json`（Windows 在 `%APPDATA%\Claude\`，macOS 在 `~/Library/Application Support/Claude/`）：

```json
{
  "mcpServers": {
    "vehicle-hub": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "https://平台地址/mcp", "--header", "Authorization:${VH_AUTH}"],
      "env": { "VH_AUTH": "Bearer vhk_你的密钥" }
    }
  }
}
```

（请求头写成 `Authorization:${VH_AUTH}`、把 `Bearer ...` 放进环境变量，是为了避开 Windows 上参数里空格被拆开的问题。）保存后重启 Claude Desktop，输入框的工具图标里能看到 vehicle-hub。

## 5. 工具

| 工具 | 只读 | 需要的权限点 | 说明 |
|---|---|---|---|
| `search_vehicles` | 是 | `monitor:view` | 按车牌 / VIN、状态搜车辆 |
| `get_vehicle_status` | 是 | `monitor:view` | 一辆车的当前状态（位置 WGS84、速度、ACC、报警位、驾驶员） |
| `online_stats` | 是 | `monitor:view` | 在线统计和在线率 |
| `track_summary` | 是 | `track:view` | 轨迹统计：里程、时长、速度、停留点（最长 31 天） |
| `query_alarms` | 是 | `alarm:view` | 主动安全报警（含 AI 复核结论）和最近的平台报警 |
| `raw_messages` | 是 | `monitor:view` | 终端最近的原始报文 |
| `diagnose_access` | 是 | `monitor:view` | 接入诊断：为什么不在线 / 鉴权失败 / 定位漂移 |
| `push_target_status` | 是 | `push:view` | 数据推送目标的运行状态（需要互联角色） |
| `jt809_link_status` | 是 | `jt809:view` | 809 上报链路状态、待回答的查岗（需要互联角色） |
| `send_text` | 否 | `command:send` | 下发文本 → 待确认动作 |
| `take_photo` | 否 | `command:send` | 拍照 → 待确认动作 |
| `create_push_subscription` | 否 | `push:manage` | 建推送订阅（先校验）→ 待确认动作 |
| `set_push_target_enabled` | 否 | `push:manage` | 暂停 / 恢复推送目标 → 待确认动作 |
| `answer_post_query` | 否 | `jt809:manage` | 回答 809 查岗 → 待确认动作 |
| `restart_jt809_link` | 否 | `jt809:manage` | 重连 809 链路 → 待确认动作 |

`tools/list` 只返回当前密钥能用的工具（没有权限点的、写工具在只读密钥下都不出现）。车辆参数三选一：`vehicleId`、`plateNo`、`terminalId`；时间参数写 `yyyy-MM-dd HH:mm`（平台时区）或 ISO-8601。

## 6. 用 curl 自测

```bash
KEY=vhk_你的密钥
curl -s https://平台地址/mcp -H "Authorization: Bearer $KEY" -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'

curl -s https://平台地址/mcp -H "Authorization: Bearer $KEY" -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"online_stats","arguments":{}}}'
```

## 7. 常见问题

| 现象 | 原因 |
|---|---|
| HTTP 503 | `vh.ai.enabled` 或 `vh.ai.mcp.enabled` 没打开 |
| HTTP 401，错误码 -32001 | 密钥错了、停用、过期，或者绑定的用户被停用 |
| HTTP 403「不允许的来源」 | 浏览器发起的请求带了 Origin，需要加到 `vh.ai.mcp.allowed-origins` |
| HTTP 400「不支持的协议版本」 | 请求头 `MCP-Protocol-Version` 不是上面支持的版本 |
| 工具列表里少了工具 | 绑定用户没有对应权限点；写工具需要 `allowWrite`；推送 / 809 工具需要本节点启用互联角色 |
| `tools/call` 返回 `isError: true` | 工具执行失败（没有数据权限、参数不对、车辆不存在），`content` 里是原因 |

每次工具调用都记在「AI → 工具调用日志」里（来源 MCP、用户、参数、结果），可以审计外部 Agent 做了什么。
