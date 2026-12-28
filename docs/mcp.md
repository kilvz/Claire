# 电脑连接（MCP）：让电脑上和网页版的 AI 跟 Mika 说话

> Using Claire from a computer? Start with [Use Claire from a computer](computer.md): how to choose between CLI + Skill and MCP, and how to connect. For terminal or Skill-based use, see [CLI and Skill](cli.md).

With "Computer access" on, Claire is an MCP server: an AI tool on your computer that speaks MCP (an MCP client) can hand Claire a job, and Claire does it on the phone its own way (operating apps, using the built-in browser, working with files), then hands back the result. The computer says what to get done; Claire on the phone decides how.

在「让 AI 用 Mika」里打开电脑连接后，Mika 就是一个 MCP 服务器：电脑上或网页版的 AI（MCP 客户端）可以像你一样跟 Mika 说话，把你的原话交给它；Mika 在手机上用自己的方式去做（操作 App、用内置浏览器、处理文件），做的过程和结果它都看得到，原样告诉你。怎么做由手机上的 Mika 决定。

这些都在手机上「让 AI 用 Mika」那一页：侧栏最上面一行，设置里也有同一行。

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

- 通知栏里常驻一条「Mika 正在运行」；Mika 退到后台也一直开着。远程连接没开时，手机上 设置 › 让 AI 用 Mika 顶部的卡片写着「只在身边能连」。
- After **unplugging and unplugging the data cable** (or restarting adb on the computer), run `adb forward tcp:8765 tcp:8765` again. The token remains unchanged.
- If you run the command in step 1 when it is already enabled, the token will remain unchanged and the configured client can still be used.
- **Automatically shut down after restarting the phone**, you need to run the command in step 1 again; at this time, the token will be replaced with a new one, and the token in the client configuration must also be replaced.

To turn it off (any of these; the old token stops working at once and the connection info file is deleted; the next time you turn it on you get a new token):

```
adb shell sh /sdcard/Android/data/com.kilv.claire/files/connect-computer.sh off
```

或者在手机 设置 › 让 AI 用 Mika › 其他连接方式 里关掉「经 USB 连接」。

What the script does can also be done with plain commands (after turning it on, the connection info file takes a second or two to appear):

```
adb shell am start-foreground-service -n com.kilv.claire/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_ON
adb shell cat /sdcard/Android/data/com.kilv.claire/files/mcp-usb.json
adb shell am start-foreground-service -n com.kilv.claire/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_OFF
```

## Connecting over Wi-Fi or a private network

### Turning it on

1. 打开 Mika 的 设置 › 让 AI 用 Mika › 其他连接方式，在「电脑在身边」里打开「经 Wi-Fi 连接」。网络访问默认关闭。
2. 打开后通知栏里会常驻一条「Mika 正在运行」，表示 Mika 在后台监听；要关就回到上一步的开关关掉。
3. 打开后，「经 Wi-Fi 连接」下面列出手机的地址（如 `http://192.168.1.5:8765`），点电脑能访问的那一个复制；再回到 让 AI 用 Mika 页，在「接一个新的 AI」的「填地址和令牌」里复制「请求头的值」（或者直接复制整段「MCP 配置」）。在 MCP 客户端里添加：地址后面加 `/mcp`，请求头 `Authorization: Bearer <令牌>`，例如

   ```json
   {"mcpServers": {"mika": {"url": "http://192.168.1.5:8765/mcp", "headers": {"Authorization": "Bearer <令牌>"}}}}
   ```
4. 在客户端里连接或刷新工具，能列出 Mika 的工具就是连上了。

连别的 AI 都在 让 AI 用 Mika 页的「接一个新的 AI」里，页顶一段话列出能接的 AI，下面三种接法选一种（块与块之间写「或」，不是三步），按那个 AI 要你填什么来选，每样右边一个「复制」：**填地址和令牌**——AI 的 MCP 设置能填网址和请求头、或能粘一段 JSON 的（WorkBuddy、豆包工作、Cursor，Claude Code、Codex 的配置文件），分别复制服务器网址、请求头名称 `Authorization` 和请求头的值 `Bearer <令牌>`，传输类型选 HTTP，要粘整段的就复制分隔线下面的「MCP 配置（JSON）」；**只填网址，授权页输授权码**——只有一个网址框、填不了请求头的网页版 AI（claude.ai、Claude Desktop、Today），复制网址，在授权页里输入授权码，见下面「网页版 AI」；**发一段话，让它自己连**——会自己动手配置的 Agent（Manus、Claude Code、Codex），复制连接说明发给它，它自己选 Skill、CLI 还是 MCP 并连上。说明里带着访问令牌（远程就绪时还写明就连这台手机的公网地址、不走数据线），不用再单独给令牌，只发给你自己的 AI。授权码那种要先打开远程连接（没开时那一块只有「去打开」）；填地址和令牌开了远程连接或「经 Wi-Fi 连接」就能用。每次复制连接说明、请求头的值、MCP 配置或命令行的访问令牌，带出去的都是一个新令牌，一个 AI 一个；复制了没人用的令牌 7 天后失效。远程就绪后 让 AI 用 Mika 页顶上只剩「远程连接 · 已就绪」一行，下面是「接一个新的 AI」「和 Mika 的对话」，再下面「已接入的 AI」把所有连进来的 AI 列在一起（授权码接入的、凭令牌接入的、经数据线的），名字后面的小标签写经远程、Wi-Fi 还是 USB，下面写最近什么时候用过。点一个进去看它怎么接的、它交来的对话，最下面「移除」：它的令牌或授权当场作废，交来的对话留着。经数据线的拔线就断，不在这里移除。以前版本大家共用的那个访问令牌照样能用，用它连进来的也列出来，移除其中一个会换掉这个共用令牌，用它的一起断开（页上会先说清）。「其他连接方式」里是经 USB、经 Wi-Fi 的开关，还有「自建网关」和「命令行和 Skill」；「命令行和 Skill」页有访问令牌和「安装和命令文档」（打开[命令行说明](cli.md)）。使用 CLI 时网络方式用 HTTP 根地址和令牌文件（`mika connect --url http://地址:8765 --token-file …`），不需要 MCP 配置。常驻通知不想看到时，长按它在系统里关掉这一类通知，电脑连接照常可用。

令牌和服务商的 API Key 一样加密存在手机上。关掉开关，端口就关了（USB 那种还开着的话，只留本机上的监听）。默认端口 8765 被手机上其他服务占用时，页面上会写「没能开启：…」，点「换个端口」换一个（1024–65535），改完立即生效；电脑上的 `connect` 和 `adb forward` 都以手机上显示的端口为准。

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

## 远程连接

远程连接在 设置 › 让 AI 用 Mika 顶部的卡片上打开，卡片写着它现在的状态。默认 **用 Tailscale**（不用服务器）；要换成 **自建网关**，在「其他连接方式 › 自建网关」点「用自己的服务器（自建网关）」（Tailscale 开着时要先退出 Tailscale 才能点），网关配对前点「改用 Tailscale」换回来。两种都由手机鉴权：每个请求要访问令牌或网页版 AI 的授权，和 Wi-Fi 连接共用一个访问令牌。

### 用 Tailscale（不用服务器）

Mika 在手机里跑一个 Tailscale 节点，用你自己的免费 Tailscale 账号拿到一个公网 https 地址（`https://mika.<你的网络名>.ts.net`），claude.ai、ChatGPT 和任何地方的电脑都能连。不会自动开启，点了才开始：

1. 在顶部卡片点「登录 Tailscale」，再点「去登录」，在浏览器里登录或注册 Tailscale（可用 GitHub、Google、Microsoft 账号）。
2. 卡片写着「还差一步」时点「去开启」，在打开的网页上点「Enable Funnel」（同时打开 HTTPS 证书和公网权限，只做一次）。
3. 卡片变成「已就绪 · 在哪都能连」，下面是 MCP 地址（`https://….ts.net/mcp`），点「复制」。接 AI 都在「接一个新的 AI」里：能填请求头或配置的用「填地址和令牌」；claude.ai、Claude Desktop、Today 用「只填网址，授权页输授权码」，见下面「网页版 AI」；Manus、Claude Code、Codex 也可以用「发一段话，让它自己连」，远程就绪时说明里已带上手机的公网地址。

加密在手机上才解开，Tailscale 的中转服务器看不到内容；第一次就绪前手机要申请证书，大约半分钟。这个地址是公开的（证书记录可查），会有扫描请求，没有令牌或授权一律拒绝。点就绪的卡片进「远程连接」页，那里的「退出 Tailscale」让这台手机离开你的 Tailscale 网络、关掉远程连接，并撤销网页版 AI 的授权。只有 arm64 手机带这个功能，别的手机只有自建网关。

### 自建网关

公网远程连接也可使用自托管网关：在「其他连接方式 › 自建网关」换成自建网关、配对后打开「允许远程访问」，用「复制 MCP 地址」「复制 MCP 配置」把 HTTPS 配置给支持 Authorization 请求头的客户端。手机主动连接，不需要同一 Wi-Fi 或 VPN。CLI / Skill 用 `mika connect --url <网关地址> --token-file <令牌文件>` 连，共用手机的局域网访问令牌，由手机鉴权；网关不管理访问令牌。首版为单用户、单设备，部署见[自托管远程 CLI / MCP](dev/remote-mcp.md)。网关终止 HTTPS，可读取转发内容，请使用可信网关。

### 网页版 AI（claude.ai、Claude Desktop、Today 等）

这类 AI 跑在别人的服务器上，配置里填不了请求头，只认授权登录（OAuth）。远程访问就绪后（Tailscale 出现了地址，或网关配好、打开了「允许远程访问」）：

1. 在手机 设置 › 让 AI 用 Mika › 接一个新的 AI 的「只填网址，授权页输授权码」里复制网址（`https://….ts.net/mcp` 或 `https://你的域名/mcp`），下面是授权码。
2. 在 AI 的「添加连接器」（名字因产品而异）里粘贴这个地址，点连接。
3. 弹出的授权页由手机上的 Mika 提供（经 Tailscale 或网关转发）。核对授权完要跳回的网站，输入手机上显示的 6 位授权码，点「允许」。

授权码用一次就换，也可以点「换一个」；全局连错 5 次先锁一分钟。授权过的 AI 和别的 AI 一起列在「已接入的 AI」里，点进去可以单个「移除」，取消配对网关、退出 Tailscale 时也一并撤销。拿到的令牌和访问令牌权限一样（同样的对话、同样看手机上的「亮屏和解锁」开关），只是一小时一换、可以单独收回。要求手机和网关都是这个版本或更新；旧网关照常转发 MCP，只是网页版 AI 连不进来。

## 工具

连上之后，电脑或网页版 AI 只有三件工具。它们像你一样跟 Mika 说话：你的原话交给 Mika，由 Mika 自己决定是直接回答、开始在手机上做事，还是接着处理已经在办的事。别的 AI 和你在 Mika 里打字走的是同一条路，看到的也是同一段对话。

| Tools | Parameters | What to do |
| --- | --- | --- |
| `mika_send` | `text`（必填，你的原话）、`conversation`、`new`、`attachments`（可选） | 把一句话交给 Mika，等 Mika 回完这一句再返回（通常几秒；回得久时先返回 `replying: true`）。返回这段对话里新的内容和游标 `cursor`。回答 Mika 的问题、补一句要求、让它停下，都是再发一句话。没带 `conversation` 时接着这个 AI 最近的那段对话；你说了要开新对话，它传 `new: true`。`attachments` 是 `mika_file` 传完的上传编号，带附件的一句和在 Mika 里一样直接开始做。 |
| `mika_read` | `conversation`、`cursor`（可选） | 看 `cursor` 之后的新内容：Mika 说的话、在办的事走过的每一步、在等你回答的问题、结果和文件。Mika 说了话、要你回答或处理、做完了时马上返回；普通的进展不单独返回，随下一次一起给，一步不少。不带 `conversation` 时列出最近的对话，包括你在手机上开的。 |
| `mika_file` | 传：先 `name`、`size`，再 `upload_id`、`offset`、`data`（Base64，每块最多 128 KiB），放弃用 `upload_id`、`discard: true`；取：`conversation`、`file_id`、`offset` | 把电脑上的文件传给 Mika（每次最多 9 件、合计 200 MiB），或取走对话里的文件。图片直接作为图片返回，AI 能看、能给你看；别的文件按 Base64 分块读。 |

返回的文字就是这段对话此刻的样子，一行一项：谁说了什么（经别的 AI 说的标「via …」）、Mika 说了什么、派出的事、带的文件（每个带 `file_id`），最后是「In progress」下在办的事：状态、走过的每一步、在等什么（问题原文和选项）。长结果在 Mika 交给你的文档里，回话里是结论和要点。

- **等多久**：由手机定，AI 不用填。一次调用手机最多等 20 秒；各家 AI 等一次调用的上限不同，手机记下每个 AI 实际在多久时放弃，之后只等到那之前的四分之三。`mika_send` 到时间还没回完时返回 `replying: true`，用 `mika_read` 接着拿，不丢不重；就算某次被 AI 那头掐断，Mika 照常做，下次看从游标接上。
- **接哪段对话**：带了 `conversation` 就接那段；没带就接这个 AI 最近说过话的那段，不论隔了多久。那段在手机上删了时开一段新的，返回里的 `note` 会说明。
- **在手机上接着说**：别的 AI 开的对话就是普通对话，手机上打开就能接着说，是同一段对话、同一件事；它下次 `mika_read` 看得到你在手机上说的。
- **能做的事和手机上一样**：授权过的 AI 就是你本人，交给 Mika 的事和在手机上打字一样，包括建定时、读你授权的文件夹、生成图片和音视频、操作手机上的 App。付款、确认、交给你亲手做的一步仍只能在手机上做。
- **通知**：AI 正用 `mika_read` 跟着时，做完了它会告诉你，手机上不另发通知；它没在跟时照常通知。要你在手机上确认或接手的，总会通知。
- **出错时**：返回一句能原样转给你的话，比如「Mika 还没设置模型，请在手机上打开 Mika 设置」。

连上时，Mika 会告诉对方它在手机上能做什么（和 Mika 自己看的是同一份能力清单），并请对方把 Mika 的话原样给你看，尤其是问题、选项和要你在手机上做的那一步。

亮屏和解锁、打电话、小应用这些，也是直接跟 Mika 说，比如「把手机解锁」「给 138… 打个电话问营业时间」「在记账本里记一笔 30 元午饭」。亮屏和解锁看手机 设置 › 手机操作 里的「亮屏和解锁」（默认开），和 Mika 自己的任务、定时任务、聊天软件共用这一个开关。

## Security

- **Close by default**, monitor only after turning it on; stop immediately after turning it off.
- **USB mode only monitors on this machine (127.0.0.1)**. Wi-Fi and other networks cannot be connected. The computer forwards it through the adb port. Other apps on the phone can also connect to the local port, so a token is still required, and the USB token only recognizes connections from the local computer.
- **Only the computer can open the USB mode and get its token**: Mika's service only accepts callers with `INTERACT_ACROSS_USERS_FULL` permissions, which are available in adb shell and cannot be obtained by ordinary apps (this permission cannot be granted to other apps using adb). The token is written in Mika's external file directory (`/sdcard/Android/data/com.wangzan101.mika/files/mcp-usb.json`). Since Android 11, other apps cannot read this directory, only Mika and adb shell can read it.
- **Every request comes with a token**. The token is a 32-byte random number that is compared in constant time; if the same address is incorrect five times within a minute, it will be blocked for one minute.
- **Do not accept requests from browsers**: Request headers with `Origin` will be rejected. Web pages cannot access this port through your browser.
- **Only accept private networks**: Both ends must be LAN, private VPN network or the address of this machine. The connection from the public network address will be disconnected on the spot.
- **连上的就是你本人**：持有令牌或授权过的 AI 能做的事和你在手机上一样，能看到、接着说你在手机上开的对话，所以令牌别给别人，授权页只在自己的 AI 上点「允许」。
- **花钱和确认只能在手机上**：付款、需要你同意的操作、交给你亲手处理的一步，只能在手机上做，别的 AI 替你答不了。
- 经别的 AI 说的话在对话里标着是从哪来的（「经 Claude」）。
- 传输是明文 HTTP，只适合在自己信任的网络里用；令牌别发给别人，怀疑泄露就在「已接入的 AI」里移除用它的那个 AI，再给它复制一份新的。

## Security

- **列表里没有地址**：手机没连 Wi-Fi，也没连私有 VPN 网络。
- **状态写「没能开启」**：端口可能被别的 App 占了；关掉再打开试试。
- **USB 方式的脚本提示文件不存在**：先打开一次 Mika，等几秒再试；还是没有的话，手机上的 Mika 版本还不带这个功能。
- **经 USB 连不上**（`curl` 报连接被拒或断开）：再运行一次 `adb forward tcp:8765 tcp:8765`；手机重启过的话，先再运行一次打开的命令。
- **电脑上 8765 端口被别的程序占了**（转发报 `cannot bind`，或者连上后返回的不是 Mika 的内容）：电脑这边换一个空闲端口，比如 `adb forward tcp:18765 tcp:8765`，再把配置里的地址改成 `http://127.0.0.1:18765/mcp`。手机那边不用改。
- **返回 429**：同一个地址错的令牌试了太多次，等一分钟再试。经 USB 时手机上所有连本机端口的都算同一个地址。
- **电脑连不上**：确认两边在同一个网络；有的 Wi-Fi（比如访客网络）不让设备之间互相访问。
- **事情没开始**（Mika 说开始了，过一会儿说没做成）：打开一下手机上的 Mika 再试。安卓有时不让后台的 App 自己开始干活，打开过 Mika 之后就好了。
- **一直停在等解锁**：多半是手机锁屏了。在手机上解锁，或在 设置 › 手机操作 里开着「亮屏和解锁」时跟 Mika 说「把手机解锁」。
