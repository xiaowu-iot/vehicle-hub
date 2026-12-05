[简体中文](mcp.md) | English

# MCP Server: Connect Claude and Other External Agents to vehicle-hub

vehicle-hub provides an MCP (Model Context Protocol) server at `/mcp`, exposing the tools used by the platform assistant to external agents: Claude Desktop, Claude Code, Cursor, or an industry agent of your own. Industry business logic (sanitation, logistics, ...) stays out of the platform and gets platform data and capabilities through MCP.

| Item | Description |
|---|---|
| Transport | Streamable HTTP: `POST /mcp` carries JSON-RPC 2.0 in both directions, with `application/json` responses; `GET /mcp` returns 405 (the server never pushes on its own); `DELETE /mcp` returns 204 |
| Protocol version | `2025-11-25`, compatible with `2025-06-18` and `2025-03-26` (negotiated at initialize) |
| Methods | `initialize`, `ping`, `tools/list`, `tools/call`; client notifications (`notifications/*`) get no reply |
| Authentication | `Authorization: Bearer vhk_...` (an MCP access key created in the console) |
| Permissions | Tools run as the user the key is bound to: permissions and data access are exactly the same as when that user logs in to the console |

## 1. Enabling

`config/application.yml`:

```yaml
vh:
  ai:
    enabled: true          # master AI switch, off by default
    mcp:
      enabled: true        # on by default (takes effect once the master switch is on)
      allowed-origins: []  # only needed for direct calls from a browser; desktop / CLI clients send no Origin
```

MCP needs no model configuration: the tools are the platform's own queries, and the model lives on the client side.

## 2. Creating an Access Key

In the console under "AI Settings → MCP Keys" (permission `agent:manage`), or through the API:

```bash
curl -X POST https://your-platform/api/v1/ai/mcp-keys \
  -H "Authorization: Bearer <login token>" -H "Content-Type: application/json" \
  -d '{"name": "Claude Desktop", "allowWrite": false}'
```

The `data.key` in the response (starting with `vhk_`) is **shown only once**. The platform stores only its hash, so if you lose it you have to delete the key and create a new one.

- By default the key is bound to the current user; a super administrator can bind it to another user with `userId`. It is best to create a dedicated account for external agents that has query permissions only and can see only the relevant organizations.
- Only read-only tools are exposed by default. With `allowWrite: true`, write tools (send text, take photo, create push subscription, answer a roll-call query, ...) also appear, but they **only produce pending actions**; someone has to confirm them in the console under "AI → Pending Actions" before they run.
- You can set an `expiresAt` expiry time; disabling or deleting a key takes effect immediately.

## 3. Connecting from Claude Code

```bash
claude mcp add --transport http vehicle-hub https://your-platform/mcp \
  --header "Authorization: Bearer vhk_your_key"
```

Or configure it in `.mcp.json` at the project root (keep the key in an environment variable and do not commit it to the repository):

```json
{
  "mcpServers": {
    "vehicle-hub": {
      "type": "http",
      "url": "https://your-platform/mcp",
      "headers": { "Authorization": "Bearer ${VH_MCP_KEY}" }
    }
  }
}
```

Once connected, type `/mcp` in Claude Code to see vehicle-hub and its tools, then just ask things like "Where is 粤B12345 right now?" or "Which 5 vehicles had the most active safety alarms yesterday?"

## 4. Connecting from Claude Desktop

When adding a custom connector under "Settings → Connectors", Claude Desktop does not let you set custom request headers. So use the local bridge tool [`mcp-remote`](https://www.npmjs.com/package/mcp-remote) (requires Node.js) to turn the key-protected HTTP service into a local process. Edit `claude_desktop_config.json` (on Windows in `%APPDATA%\Claude\`, on macOS in `~/Library/Application Support/Claude/`):

```json
{
  "mcpServers": {
    "vehicle-hub": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "https://your-platform/mcp", "--header", "Authorization:${VH_AUTH}"],
      "env": { "VH_AUTH": "Bearer vhk_your_key" }
    }
  }
}
```

(The header is written as `Authorization:${VH_AUTH}` with `Bearer ...` placed in an environment variable to avoid the problem on Windows where spaces inside an argument get split.) After saving, restart Claude Desktop; vehicle-hub appears under the tools icon in the input box.

## 5. Tools

| Tool | Read-only | Required permission | Description |
|---|---|---|---|
| `search_vehicles` | Yes | `monitor:view` | Search vehicles by plate / VIN and status |
| `get_vehicle_status` | Yes | `monitor:view` | Current status of one vehicle (position in WGS84, speed, ACC, alarm flags, driver) |
| `online_stats` | Yes | `monitor:view` | Online statistics and online rate |
| `track_summary` | Yes | `track:view` | Track statistics: mileage, duration, speed, stops (up to 31 days) |
| `query_alarms` | Yes | `alarm:view` | Active safety alarms (including AI review conclusions) and recent platform alarms |
| `raw_messages` | Yes | `monitor:view` | Most recent raw messages from a terminal |
| `diagnose_access` | Yes | `monitor:view` | Access diagnosis: why a terminal is offline / fails authentication / shows position drift |
| `push_target_status` | Yes | `push:view` | Running status of data push targets (requires the interconnection role) |
| `jt809_link_status` | Yes | `jt809:view` | 809 upstream link status and pending roll-call queries (requires the interconnection role) |
| `send_text` | No | `command:send` | Send text → pending action |
| `take_photo` | No | `command:send` | Take a photo → pending action |
| `create_push_subscription` | No | `push:manage` | Create a push subscription (validated first) → pending action |
| `set_push_target_enabled` | No | `push:manage` | Pause / resume a push target → pending action |
| `answer_post_query` | No | `jt809:manage` | Answer an 809 roll-call query → pending action |
| `restart_jt809_link` | No | `jt809:manage` | Reconnect the 809 link → pending action |

`tools/list` returns only the tools the current key can use (tools lacking the permission, and write tools under a read-only key, do not appear). For vehicle parameters, provide exactly one of `vehicleId`, `plateNo` or `terminalId`; time parameters are written as `yyyy-MM-dd HH:mm` (platform time zone) or ISO-8601.

## 6. Testing with curl

```bash
KEY=vhk_your_key
curl -s https://your-platform/mcp -H "Authorization: Bearer $KEY" -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'

curl -s https://your-platform/mcp -H "Authorization: Bearer $KEY" -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"online_stats","arguments":{}}}'
```

## 7. Troubleshooting

| Symptom | Cause |
|---|---|
| HTTP 503 | `vh.ai.enabled` or `vh.ai.mcp.enabled` is not turned on |
| HTTP 401, error code -32001 | The key is wrong, disabled or expired, or the bound user has been disabled |
| HTTP 403 "origin not allowed" (the platform's message is in Chinese) | A browser-initiated request carries an Origin, which must be added to `vh.ai.mcp.allowed-origins` |
| HTTP 400 "unsupported protocol version" (the platform's message is in Chinese) | The `MCP-Protocol-Version` request header is not one of the supported versions above |
| Tools missing from the list | The bound user lacks the matching permission; write tools need `allowWrite`; push / 809 tools need the interconnection role enabled on this node |
| `tools/call` returns `isError: true` | The tool failed (no data permission, wrong arguments, vehicle not found); the reason is in `content` |

Every tool call is recorded under "AI → Tool Call Log" (source MCP, user, arguments, result), so you can audit what an external agent has done.
