# Self-hosted remote CLI / MCP

First-version scope: single user, single device, single gateway process. The gateway provides HTTPS CLI / MCP forwarding, and the phone connects outbound over WSS; no inbound public port or extra VPN on the phone is needed. Deployment code and English instructions are in [companions/relay/README.md](../../companions/relay/README.md).

## Deployment and pairing

Prepare a domain pointing at the server, Docker Compose, and inbound TCP 80/443. Do not publish the gateway's HTTP port 8787 directly to the internet.

```sh
cd companions/relay
cp .env.example .env
# Edit .env, set MIKA_DOMAIN to your own domain only, without protocol or path
docker compose build
docker build --target caddy-check .
docker compose run --rm relay -init-owner-key -owner-key-file /data/owner-key
docker compose up -d
docker compose cp relay:/data/owner-key ./owner-key
chmod 600 owner-key
```

View the owner-key file privately on this machine. It is an admin key, not an MCP token, and is not entered into client configuration. Initialization does not overwrite an old key. Caddy obtains certificates automatically and proxies WebSockets; only Caddy publishes host ports. The domain and ports must be reachable; keep the data and certificate volumes.

浏览器打开网关 HTTPS 地址，输入管理密钥，点 Create pairing code。配对码五分钟有效、仅用一次。手机「设置 → 让 AI 用 Mika → 其他连接方式 → 自建网关」点「用自己的服务器（自建网关）」（远程正用 Tailscale 时先退出），填写地址和配对码；配对后仍需显式打开「允许远程访问」。换手机前须撤销旧配对。

### The server already has Nginx

When 80/443 is already used by an existing Nginx, use the separate [compose.nginx.yaml](../../companions/relay/compose.nginx.yaml) instead, and do not merge it with the default Compose file. Configure the same .env and run with a fixed project name:

```sh
docker compose -p mika-relay -f compose.nginx.yaml build
docker compose -p mika-relay -f compose.nginx.yaml run --rm relay -init-owner-key -owner-key-file /data/owner-key
docker compose -p mika-relay -f compose.nginx.yaml up -d
docker compose -p mika-relay -f compose.nginx.yaml cp relay:/data/owner-key ./owner-key
chmod 600 owner-key
```

The gateway is published only to the server's 127.0.0.1:18787; Nginx must be on the same host. Change the domain and certificate paths in [nginx.conf.example](../../companions/relay/nginx.conf.example) to actual values, and add it to the existing http configuration as a separate virtual host. The certificate must cover the domain, and renewal plus smooth reload after renewal must already be in place. First check that the domain, map names and port 18787 have no conflicts, then nginx -t, and after it passes reload smoothly; on failure, roll back only the new configuration. The example keeps WebSocket upgrade and disables buffering, proxy retries and access logging of forwarded requests.

All subsequent Compose commands use the same project name and -f argument. To roll back, disable the new virtual host, validate and smoothly reload Nginx, then docker compose -p mika-relay -f compose.nginx.yaml down; keep the data volumes. Do not change the backend port to a public binding, and do not start the default Compose file's Caddy in this deployment.

## Client and unified token

The phone's existing `McpSettings` access token is used for LAN, remote CLI and MCP alike. The gateway does not generate, validate, digest-store or sync that token; it only forwards `Authorization` transparently, and each request is validated by the phone's `RemoteAccess`. When the LAN switch is off, an explicitly enabled remote connection can still use this token. Temporary USB tokens remain for loopback entries only and cannot be used through remote access.

- MCP：在手机「让 AI 用 Mika › 其他连接方式 › 自建网关」页点「复制 MCP 地址」或「复制 MCP 配置」，交给支持自定义 Authorization 请求头的客户端，地址为 `https://你的域名/mcp`。
- CLI：在「让 AI 用 Mika › 其他连接方式 › 命令行和 Skill」复制访问令牌（每次复制是一个新令牌）到电脑私密文件，运行下面的连接命令（远程连接就绪时，「接一个新的 AI › 发一段话」的连接说明里也带着网关地址）。命令不携带令牌原文。

```sh
chmod 600 /path/to/token
mika connect --url https://mika.example.com --token-file /path/to/token
mika --url https://mika.example.com --token-file /path/to/token doctor
mika --url https://mika.example.com --token-file /path/to/token task list --limit 5
```

每次远程调用都须传入 `--url` 和 `--token-file`；`mika connect` 只验证连接，不保存远程配置。经网关的 HTTP 接口和局域网访问同一份任务服务，行为一致；MCP 经网关和局域网一样只有 `mika_send`、`mika_read`、`mika_file` 三件工具，话交给对话的前台。

### 经网关唤醒和解锁

远程唤醒和解锁让持有令牌的人在手机上输入锁屏 PIN/密码。经网关、经 Tailscale 来的请求和局域网、USB 一样能亮屏和解锁（MCP 上跟 Mika 说「把手机解锁」，HTTP 是 `/api/v1/device`），能不能真的亮屏和解锁只看手机 设置 › 手机操作 的「亮屏和解锁」（默认开，Mika 自己的任务、定时任务、聊天软件和电脑交来的任务共用这一个开关），锁屏凭据存在同一行。远程页不再按连法另设唤醒解锁开关；关掉「亮屏和解锁」时调用返回 `disabled`。

在手机更换访问令牌后，局域网和远程的旧令牌立即失效，无须同步网关；客户端须更新配置。任务归属按令牌位（`RemoteOwnership.NETWORK`）而不是令牌值，换令牌后新令牌照样能查询、下载和导出原来的任务；USB 每次开机换令牌也是同样处理（`RemoteOwnership.USB`）。解除配对仅撤销设备通道，不更换访问令牌；重新配对后持有该令牌的客户端仍能访问。若需使这些客户端失效，应在手机更换令牌。

填不了请求头的网页版 AI（claude.ai、ChatGPT 等）走 OAuth，授权服务在手机上（`RemoteOAuth`）：网关只转发 `/.well-known/oauth-protected-resource[/mcp]`、`/.well-known/oauth-authorization-server` 和 `/oauth/*`，不存任何 OAuth 状态。授权码 + PKCE S256 + 动态登记；授权页要填手机「让 AI 用 Mika › 接一个新的 AI」里「只填网址，授权页输授权码」那一块的 6 位授权码，对上一次就换，全局连错 5 次锁一分钟。访问令牌一小时、刷新令牌 90 天且每次续期都换，只存摘要，归属与访问令牌相同（`RemoteOwnership.NETWORK`）；取消配对、退出 Tailscale 时全部撤销；授权服务的地址（issuer）随当前用的是哪种取 Tailscale 地址或网关地址。这些路径要通道协议 `mika-relay.v3`：网关同时接受 v3、v2 手机，只给 v3 转发授权路径和 `Accept-Language`，v2 手机照常用 MCP/CLI，授权页提示升级。网关只放宽授权页的 CSP（内联样式、表单提交后跳回客户端回调）。`/mcp`、`/api/v1` 上带浏览器 Origin 的请求仍由手机拒绝；现有 MCP 使用无状态 JSON，不增加 SSE。

## Architecture and credential responsibilities

| Credential | Purpose | Where it is kept |
| --- | --- | --- |
| Phone access token | Unified CLI / MCP request authentication | Phone encrypted storage, user-configured clients |
| Device channel credential | A paired phone establishing WSS, unpairing | Phone encrypted storage, gateway digest |
| Admin key | Creating pairing codes, managing unpairing | Gateway private file, in-process digest |

`RemoteAccess.handle` handles authentication and protocol errors uniformly, then enters `RemoteEndpoints`; the local listener and the remote channel share the task service. The LAN private-address check is kept. Remote requests use a non-loopback source and do not gain USB privileges. Failure cooldown is counted separately per caller: the gateway passes the caller address it sees (an IPv4 address, or the /64 prefix of an IPv6) along with the request to the phone, and the phone counts by "gateway + caller", separately from the local listener's address. A caller that repeatedly guesses wrong only cools down itself; during cooldown even the correct token is not let through, so "guessed right" is not revealed to it. When the gateway is behind a reverse proxy all connections come from the proxy, so `-trust-proxy` must be added, making the gateway take the caller from the last X-Forwarded-For appended by the proxy (read only when the immediate peer is a loopback or private address); both Compose files have it added, and the Nginx example overrides that header with `$remote_addr`. The gateway's own admin key, pairing and forwarding rate limits are also counted by the same caller. `McpRuntime` provides the phone's unified token for the remote channel and refuses access when remote is off; pairing itself does not enable remote.

`RelayGateway` validates the HTTPS address and the pairing response and does not follow redirects. `RelayClient` whitelists GET/POST/DELETE for `/mcp`, `/api/v1` and `/api/v1/…`, keeping the query and the Authorization, Origin, X-Claire-Client and protocol headers separately; methods, parameters and task permissions for each endpoint are still checked by the phone. The gateway does not proxy arbitrary URLs or TCP.

`RelaySettings` 使用独立 Keystore 密钥加密、原子保存设备配置，状态流仅含非秘密字段。`RelayNetwork` 感知网络切换，`McpService` 沿用前台服务和它的常驻通知（通知上没有关闭动作）。App 引导使用现有组件、中英繁体资源，切换引导不改变权限，复制时才读取令牌。

The gateway Web UI uses Go templates and embedded local CSS/JS, with no framework, Node build or CDN. Colors, font sizes, spacing, grouped cards and button sizes map to the app's semantic values, adapting to light/dark and narrow screens. Three dictionaries — English, Simplified Chinese and Traditional Chinese — cover the UI, errors, form validation and confirmation dialogs; by default it follows the browser, can be selected separately, and the cookie stores only the language. The admin key is not filled back in, pairing management does not use browser credential storage, and it can be submitted and confirmed even without JS.

## Disconnection and revocation

Turning off remote immediately closes the channel and keeps the pairing; unpairing closes first, then asks the gateway to delete the device identity, and when the network is down it keeps the closed state so it can be retried. The Web UI's "Unpair phone" must be confirmed before it runs.

Connections are re-established with backoff, and operations are not replayed; each request has its own number, and a repeated number on the same connection is not executed. At most eight requests at a time, a 1 MiB body limit, 8 KiB each for query and headers, a 65-second timeout, covering the phone's state waits of up to 50 seconds. When a phone result is too large an error is returned, and the channel is not revoked because of it.

`device_offline` means no channel is available; `delivery_unknown` means it may have executed but the result was lost; you should query task status and not automatically resend tasks, steers or unlocks. For HTTP 5xx on write requests, the CLI conservatively reports `outcome_unknown`. Cancelling a wait cannot undo an action already performed. Commands are not queued while offline.

## Verification and operations

```sh
cd companions/relay
go test -race ./...
go vet ./...
cd ../..
./gradlew :core:test :app:testDebugUnitTest :core:cliTest :core:relayTest
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PdevInstall
```

跨语言测试启动真实 Go 网关，经生产 Kotlin 隧道和手机鉴权调用真实 Python CLI 与 MCP，验证共享任务、统一令牌轮换、USB 令牌拒绝和解除配对。普通 JVM 测试不要求 Go。界面测试为 `RelaySectionTest` 和 `ConnectAiScreenTest`；开发包通过 `devInstall` 与正式版隔离。

`/healthz` only proves the gateway process is up, not that the phone is online. The proxy must preserve Host, WebSocket and protocol headers, override X-Forwarded-For with the caller address, use a timeout greater than 65 seconds, and disable automatic request retries. By default it does not log bodies or credentials, and the reverse proxy must do the same. Backups contain the device identity, and restoring an old backup may restore revoked devices; rotating the admin key requires replacing the private file and restarting, without changing the phone token.

HTTPS terminates at the gateway/proxy, and the gateway can technically read request headers and task contents, so a trusted gateway is required; this scheme is transparent forwarding with phone-side authentication, not end-to-end encryption from client to phone. PIN/password are still handled only on the phone. Android background restrictions, force stop, network loss and reboots affect availability; certificates, standby, network switching and first-unlock restrictions must be verified separately.

## 用 Tailscale（不用服务器）

「远程连接」页的默认方式（另一种是上面的自建网关），代码在 [companions/tailscale](../../companions/tailscale/README.md)。构建时 `:app:tailscaleBinary` 用 Go 把它编成 arm64 的 `libmikats.so` 放进 APK，Mika（`TailscaleNode`）从 nativeLibraryDir 把它当子进程跑：

- 子进程用 tsnet 加入用户自己的 tailnet，`ListenFunnel(":443")` 拿到公网 https（证书在手机上向 Let's Encrypt 申请），把每个请求原样转给 Mika 只监听在 127.0.0.1 随机端口的入口，带上启动时给的随机密钥和 Funnel 那头真实的调用方地址；入口不认密钥一律 403。
- 入口把请求交给和网关同一套门口：`RemoteOAuth` → `RemoteAccess`（局域网访问令牌或 OAuth 令牌，不认 USB 令牌）→ `RemoteEndpoints`，历史和屏幕能力与局域网一样，亮屏和解锁只看「亮屏和解锁」开关。对方地址记成 0.0.0.0、来源 `relay|调用方`，冷却和任务记录按调用方分开。
- 事件走 stdout 的 JSON 行（login / funnel / ready / error / loggedOut），网络和退出登录走 stdin；stdin 关了子进程就退，不会比 Mika 活得久。安卓 11 起子进程读不了网卡和 DNS，由 `TailscaleNetwork` 从默认网络的 LinkProperties 交给它，换网时再交一次、子进程重绑。
- 子进程意外退出时隔 2 秒起重起，最长隔一分钟；登录状态在 `noBackupFilesDir/tailscale`，不进备份。「退出 Tailscale」先让子进程注销这台设备，再删目录。
- 设置在 `settings/remote-tailscale.json`：用 Tailscale 还是自建网关、开关（只在点了「登录 Tailscale」后打开，退出时关上；进远程页不会自动打开）。
- 第三方许可证原文由 `companions/tailscale/notices.py` 按编出的程序生成到 `assets/licenses/Tailscale.txt`，改 `go.mod` 后重跑。
