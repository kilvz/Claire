# Computer access (MCP): let AI tools on your computer hand tasks to Claire

> Using Claire from a computer? Start with [Use Claire from a computer](computer.md): how to choose between CLI + Skill and MCP, and how to connect. For terminal or Skill-based use, see [CLI and Skill](cli.md).

With "Computer access" on, Claire is an MCP server: an AI tool on your computer that speaks MCP (an MCP client) can hand Claire a job, and Claire does it on the phone its own way (operating apps, using the built-in browser, working with files), then hands back the result. The computer says what to get done; Claire on the phone decides how.

There are two ways to connect. Each has its own switch and token, and both can be on at once:

- **Over USB (recommended)**: with the phone on a cable and USB debugging on, one command on the computer turns it on, without touching the phone. It listens on the phone itself only, so it can't be reached over Wi-Fi.
- **Over Wi-Fi or a private network**: turned on in the phone's settings, off by default. When the computer and the phone are on the same Wi-Fi, or in the same private VPN network (a virtual LAN made by a mesh networking tool), they can connect without any port forwarding on your router. This is also how you use Claire remotely.

## Connecting over USB (recommended)

You need adb on the computer, the phone listed in `adb devices`, and Claire opened at least once (that's when it writes the script onto the phone).

1. On the computer, run:

   ```
   adb shell sh /sdcard/Android/data/com.kilv.claire/files/connect-computer.sh
   ```

   It first starts Claire's phone helper (the same as "Start from a computer"; skipped if it's already running), then turns USB mode on, and finally prints the connection info, like this:

   ```json
   {
       "transport": "streamable-http",
       "url": "http://127.0.0.1:8765/mcp",
       "headers": {
           "Authorization": "Bearer <token>"
       },
       "token": "<token>",
       "port": 8765,
       "forward": "adb forward tcp:8765 tcp:8765",
       "boot": "17"
   }
   ```

2. Forward port 8765 on the computer to the phone:

   ```
   adb forward tcp:8765 tcp:8765
   ```

3. In your MCP client, add a server of type Streamable HTTP (also called "HTTP"): URL `http://127.0.0.1:8765/mcp`, header `Authorization: Bearer <token>`. See the config example under "Connecting over Wi-Fi or a private network" below; just use `http://127.0.0.1:8765/mcp` as the URL.

To see the connection info again later:

```
adb shell cat /sdcard/Android/data/com.kilv.claire/files/mcp-usb.json
```

Once it's on:

- 通知栏里常驻一条「电脑连接已打开」；Mika 退到后台也一直开着。手机上的 设置 › 高级 › 连接电脑 顶部先显示「等待电脑连接」，收到请求后才显示「已收到电脑请求」及时间。
- **拔插数据线**（或电脑上的 adb 重启过）之后，要再运行一次 `adb forward tcp:8765 tcp:8765`。令牌不变。
- 已经开着时再运行第 1 步的命令，令牌不变，已经配好的客户端照常能用。
- **重启手机后自动关掉**，要再运行一次第 1 步的命令；这时令牌会换新的，客户端配置里的令牌也要换上。

To turn it off (any of these; the old token stops working at once and the connection info file is deleted; the next time you turn it on you get a new token):

```
adb shell sh /sdcard/Android/data/com.kilv.claire/files/connect-computer.sh off
```

或者在手机的 设置 › 高级 › 连接电脑 › 高级设置 里关掉「经 USB 连接」，或者点通知上的「关闭」（Wi-Fi 那种开着的话也一起关）。

What the script does can also be done with plain commands (after turning it on, the connection info file takes a second or two to appear):

```
adb shell am start-foreground-service -n com.kilv.claire/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_ON
adb shell cat /sdcard/Android/data/com.kilv.claire/files/mcp-usb.json
adb shell am start-foreground-service -n com.kilv.claire/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_OFF
```

## Connecting over Wi-Fi or a private network

### Turning it on

1. 打开 Mika 的 设置 › 高级 › 连接电脑，选择「MCP」›「Wi-Fi / VPN」，点「开启网络访问」。网络访问默认关闭，切换引导不会自动开启。
2. 打开后通知栏里会常驻一条「电脑连接已打开」，表示 Mika 在后台监听；通知上的「关闭」可以直接关掉。
3. 选择电脑能访问的地址，然后点「复制配置」添加到 MCP 客户端。配置包含地址和令牌；「查看配置」默认收起，展开也只显示令牌占位符。
4. 客户端连接或刷新工具后，确认页面顶部出现「已收到电脑请求」及请求时间。

Access switches, token copying and replacement, and remote wake/unlock are under "Advanced settings", collapsed by default. "CLI / Skill" and "MCP" share the USB / Wi-Fi / VPN connection selector. "CLI / Skill" has two steps: install and connect; connect verifies the connection. Network mode uses the HTTP origin and a token file, without MCP configuration.

The token is stored encrypted on the phone, the same way as provider API keys. Turning the switch off closes the port (if USB mode is still on, only the listener on the phone itself stays). If the default port 8765 is taken by another service on the phone, change it under Advanced settings › Listening port (1024–65535); it applies immediately, and `connect` and `adb forward` on the computer follow the port shown on the phone.

### Connecting from a computer

- **Same Wi-Fi**: use the Wi-Fi address from the list (usually `192.168.*.*` or `10.*.*.*`).
- **Private VPN network**: once the phone and the computer are in the same network, use that network's address from the list (these networks often use the `100.64.*.*` to `100.127.*.*` range).
- When the phone is on mobile data, or the other side has a public address, Claire refuses the connection.

In your MCP client, add a server of type "HTTP" (also called Streamable HTTP), enter the address, and add the header `Authorization: Bearer <token>`. Each client words its config file a little differently; most look like this:

```json
{
  "mcpServers": {
    "mika": {
      "type": "http",
      "url": "http://192.168.1.23:8765/mcp",
      "headers": { "Authorization": "Bearer <token>" }
    }
  }
}
```

You can also try it from a terminal first (use your own address and token):

```sh
curl -s http://192.168.1.23:8765/mcp \
  -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'
```

## Self-hosted remote access

For public remote access, deploy the optional self-hosted gateway. Pair and explicitly enable access under **MCP → Remote**, then copy the config to a client supporting Authorization headers. **CLI / Skill → Remote** uses the same gateway and phone LAN access token. The phone authenticates requests; the gateway manages pairing and forwards requests, without access-token management or OAuth flows. No shared Wi-Fi or VPN is required. The first version is single-owner, single-device. See the [deployment guide](../companions/relay/README.md). HTTPS ends at the gateway, which can read forwarded contents; use one you trust.

## Tools

| Tool | Arguments | What it does |
| --- | --- | --- |
| `mika_run_task` | `goal` (required), `conversation` and `"request_id"` (optional) | Hands Claire a job and returns a `task_id` right away. The task is recorded in a conversation you can see in the app. To follow up on an earlier job, pass the `conversation` that task returned. |
| `mika_task_status` | `task_id` | The task's state now: status, latest progress, what it is waiting for, and the answer when done. |
| `mika_wait_task` | `task_id`, `timeout_s` (optional, default 30, at most 50) | Waits until the status changes (for example Claire starts waiting for an answer, or finishes) or time runs out, then returns the state. Progress notes alone don't count, so it doesn't return on every step. |
| `mika_answer` | `task_id`, `text` | Answers the question Claire asked in this task. |
| `mika_steer_task` | `task_id`, `text` | Adds instructions to a running task (up to 4000 characters), keeping its ID and context. Returns accepted and message_id, not proof of execution. |
| `mika_cancel_task` | `task_id` | Stops the task. |
| `mika_list_tasks` | `limit` (optional, default 10) | The most recent tasks handed over from computers, newest first. |

Statuses:

- `starting`: just handed to the phone, not started yet.
- `running`: in progress, with the latest progress note.
- `queued`: not started yet, waiting behind other tasks (the limit on tasks running at once is reached, or this conversation already has a task running); it starts by itself when its turn comes. Wait or cancel.
- `paused`: waiting for a condition, such as the phone being unlocked (it carries on by itself afterwards).
- `waiting_for_answer`: Claire asked a question; answer with `mika_answer` (answering on the phone works too). If nobody answers for a long time, Claire carries on as if there were no answer.
- `waiting_on_phone`: this step can only be handled by a person on the phone, such as a step handed over for you to do yourself. The computer can't answer it; wait or cancel. The phone shows its usual notification.
- `done`: finished, with the answer; `verified` says whether the answer was checked.
- `failed`: not done, with the reason.
- `cancelled`: stopped.

When the schema of `mika_run_task` includes `"request_id"`, save a lowercase UUID before submitting and use it with `mika_task_status` if you lose the reply. Replaying the same ID, goal and conversation starts only one task. Use a fresh ID for a different request. After a phone process restart, finished tasks retain their results and unfinished tasks report `failed` with `failure_kind=interrupted`. Finished records are kept for 30 days, up to the latest 1000.

Suggested flow: `mika_run_task` → `mika_wait_task` repeatedly → on `waiting_for_answer`, reply with `mika_answer` → until `done` / `failed` / `cancelled`.

After steering, use `mika_task_status` to find the `message_id` in `steers`: `received` means queued, `joined` means added to the context, and `not_applied` means unused when the task ended or was cancelled. An action already executing finishes first; past actions are not undone. Queued/paused, question/approval/handoff-waiting and terminal tasks reject steering. Unconsumed remote instructions never start a new task. Do not automatically resend after a lost response. Older APKs do not list `mika_steer_task`; update the phone app first.

## Remote wake and unlock

在手机的 设置 › 高级 › 连接电脑 › 高级设置 中打开「允许远程亮屏与解锁」，默认关闭。经自托管网关连进来的客户端还要在远程页另开「允许经网关唤醒和解锁」（默认关），否则看不到这三个工具。没有密码的锁屏不需要填写凭据；PIN 或密码在这页的「锁屏凭据」中输入两次保存，电脑不能设置或读取它。

| Tool | Arguments | Purpose |
| --- | --- | --- |
| `mika_device_state` | None | Read screen, keyguard, helper and local permission state. |
| `mika_wake_device` | None | Wake the main screen without authenticating. |
| `mika_unlock_device` | None | Wake and dismiss a swipe lock, or authenticate with the credential saved on the phone. |

Call `mika_unlock_device` before starting a task. Proceed when `status` is `unlocked` and `device.ready` is true. Existing tasks waiting for unlock resume automatically after Android confirms it. An `awake` result only means the screen is on.

PINs must have 4–16 digits. Passwords support 4–64 printable ASCII characters. Pattern locks, SIM PINs and unrecognized vendor credential screens are not entered (`unsupported_keyguard`). Entering a PIN or password requires Android 13 or later: keys are delivered only to the system lock screen, and Android rejects them if another window (an app shown over the lock screen, an incoming call) has focus, so the credential cannot reach another app. On Android 12 only swipe/no-credential locks can be dismissed. Phone control and accessibility must be available; some phones also need a separate developer option that allows input injection over USB debugging.

## 小应用

手机上的小应用（带自己数据库的小程序，比如记账本、取件码板）也能从电脑读写和修改。

| 工具 | 参数 | 做什么 |
| --- | --- | --- |
| `mika_miniapp_list` | 无 | 列出手机上的小应用：编号、名字、用途、各表行数、上次使用时间。`imported=true` 表示是别人写的。 |
| `mika_miniapp_query` | `id`，`action` 或 `sql` 二选一，`params`（可选） | 读小应用的数据：执行它声明的查询动作，或在它的表上跑一条只读 SELECT。 |
| `mika_miniapp_run` | `id`、`action`、`params`（可选） | 执行小应用声明的一个动作，比如记一笔账。写入记为来自电脑，返回撤销编号，可在手机上撤销。要交给 Mika 办的动作在这里会被拒绝，改用 `mika_run_task`。 |
| `mika_miniapp_authoring` | 无 | 怎么写小应用：清单、表和动作、界面组件、增量修改和完整例子。新建或修改前先读。 |
| `mika_miniapp_open` | `id`、`file`（可选） | 不带 `file` 时返回小应用的概况（当前版本、表、动作、文件）；带 `file` 时返回那个文件的全文。 |
| `mika_miniapp_save` | `note`（必填）、`id`、`baseVersion`、`manifest` / `manifestPatch`、`files`、`confirmDestructive` | 新建小应用，或给已有的存一个新版本（可在手机上回退）。检查和手机上保存时一样，没通过就什么都不存，并列出要改的地方。整个请求不超过 256 KB。 |
| `mika_miniapp_import` | `package` | 把电脑上的 `.mikaapp` 安装包（base64 编码）装成一个新的小应用，和手机上的导入走同一条路；数据来源装好后是关着的。整个请求不超过 256 KB。 |

## 电话

经 USB 或 Wi-Fi / 私有网络连接时会列出这几个工具；经自托管网关连接时，要另开远程页的「允许经网关唤醒和解锁」才会列出。拨打和接听都用手机上的「AI 接打电话」，能不能用以手机上的设置为准，电脑打不开这项功能，也设不了它的凭据。

| 工具 | 参数 | 做什么 |
| --- | --- | --- |
| `mika_call_state` | 无 | 读取通话状态、当前通话的 `"call_id"`、可用的 SIM 卡和 AI 通话是否就绪。不返回 API Key。 |
| `mika_call_dial` | `number`（必填）、`"sim_id"`、`task`（可选） | 用 AI 通话给一个号码打电话；`task` 写这通电话要办成什么。可能产生运营商和火山引擎的费用。不拨紧急号码和 USSD / MMI 代码。提交成功不代表已接通，用 `mika_call_state` 跟进。 |
| `mika_call_answer` | `"call_id"` | 用手机上配好的 AI 助手接听正在响铃的这通电话。 |
| `mika_call_hangup` | `"call_id"` | 挂断这通电话。 |
| `mika_call_takeover` | 无 | 停掉 AI 的声音，把正在进行的通话交回手机本人，不挂断。 |

## 安全

- **默认关闭**，打开后才监听；关掉立即停止。
- **USB 方式只在本机（127.0.0.1）上监听**，Wi-Fi 和别的网络上连不到，电脑经 adb 的端口转发进来。手机上别的 App 也能连本机端口，所以照样要令牌，而且 USB 的令牌只认本机来的连接。
- **只有电脑能打开 USB 方式、拿到它的令牌**：Mika 的这个服务只接受持有 `INTERACT_ACROSS_USERS_FULL` 权限的调用方，adb shell 有，普通 App 拿不到（这个权限也没法用 adb 授给别的 App）。令牌写在 Mika 的外部文件目录里（`/sdcard/Android/data/com.wangzan101.mika/files/mcp-usb.json`），安卓 11 起别的 App 读不到这个目录，只有 Mika 和 adb shell 读得到。
- **每个请求都要带令牌**。令牌是 32 字节的随机数，按常量时间比较；同一个地址一分钟内错 5 次，就先封一分钟。
- **不接受浏览器的请求**：带 `Origin` 请求头的一律拒绝，网页没法借你的浏览器碰到这个端口。
- **只接受私有网络**：两端都必须是局域网、私有 VPN 网络或本机的地址，公网地址来的连接当场断开。
- **会真的打电话、装东西**：`mika_call_dial` 会真的拨出电话，可能产生费用；`mika_miniapp_import` 会把电脑传来的安装包装到手机上，`mika_miniapp_save` 和 `mika_miniapp_run` 会改小应用和它的数据。
- **花钱和确认只能在手机上**：电脑交来的任务里，付款、需要你同意的操作永远不会执行，不管「自主模式」开没开；交给你亲手处理的那一步也只能在手机上处理。`mika_answer` 只能回答问题，回答不了这些。
- **只碰电脑自己交来的任务**：电脑停不了你在手机上发起的任务；电脑开的对话编号带固定前缀，接不上你手机上的对话。默认电脑也看不到手机上的对话；在「高级设置」里打开「允许电脑查看历史记录」后，经 USB 或私有网络连接的[电脑任务台](computer.md#电脑任务台mika-ui)可以只读地查看手机保存的对话和运行记录（MCP 工具和自托管网关不提供）。
- 每次运行的记录里写明是电脑（MCP）发起的。
- 传输是明文 HTTP，只适合在自己信任的网络里用；令牌别发给别人，怀疑泄露就「换一个」。

## Security

- **Off by default**; it listens only while on and stops at once when turned off.
- **USB mode listens on the phone itself (127.0.0.1) only**; it can't be reached over Wi-Fi or any other network, and the computer comes in through adb's port forwarding. Other apps on the phone can reach that port too, so the token is still required, and the USB token is only accepted from the phone itself.
- **Only the computer can turn USB mode on and get its token**: Claire's service only accepts callers holding the `INTERACT_ACROSS_USERS_FULL` permission. The adb shell has it; ordinary apps can't get it (and adb can't grant it to other apps). The token is written in Claire's external files folder (`/sdcard/Android/data/com.kilv.claire/files/mcp-usb.json`); since Android 11 other apps can't read that folder, only Claire and the adb shell can.
- **Every request needs the token.** The token is 32 random bytes and is compared in constant time; 5 wrong tries from one address within a minute lock that address out for a minute.
- **No browser requests**: anything carrying an `Origin` header is refused, so web pages can't reach the port through your browser.
- **Private networks only**: both ends must be on a LAN, a private VPN network, or the phone itself; connections from public addresses are dropped immediately.
- **Spending and confirmations stay on the phone**: in tasks handed over from a computer, payments and actions that need your approval are never carried out, whether or not "Autonomous mode" is on; a step handed over for you to do yourself can only be done on the phone. `mika_answer` answers questions only and cannot approve any of these.
- **Only the computer's own tasks**: a computer can't see or stop tasks you started on the phone, and the conversations it opens use a fixed prefix, so it can't join your conversations on the phone.
- Every run record notes that the run was started by a computer (MCP).
- The transport is plain HTTP, so use it only on networks you trust. Don't share the token; if you think it leaked, use "New token".

## When it doesn't work

- **No address in the list**: the phone isn't on Wi-Fi or a private VPN network.
- **Status says "Couldn't start"**: another app may be using the port; turn the switch off and on again.
- **The USB script says the file doesn't exist**: open Claire once, wait a few seconds, and try again. If it's still missing, the Claire on the phone doesn't have this feature yet.
- **Can't connect over USB** (`curl` reports connection refused or reset): run `adb forward tcp:8765 tcp:8765` again; if the phone restarted, run the command that turns it on again first.
- **Port 8765 is already used on the computer** (the forward fails with `cannot bind`, or you get a response that isn't from Claire): pick another free port on the computer, e.g. `adb forward tcp:18765 tcp:8765`, and use `http://127.0.0.1:18765/mcp` in the config. Nothing changes on the phone.
- **HTTP 429**: too many wrong tokens from one address; wait a minute. Over USB, everything on the phone that connects to the local port counts as the same address.
- **The computer can't connect**: make sure both are on the same network; some Wi-Fi networks (guest networks, for example) block devices from reaching each other.
- **The task never starts** (the call fails right away, or the task turns `failed` after two minutes): open Claire on the phone and try again. Android sometimes stops a background app from starting work on its own; once you've opened Claire it works.
- **The task stays `paused`**: the phone is most likely locked. Claire needs the phone unlocked to work.
