# Use Claire from a computer

AI tools on your computer (or you, in a terminal) can hand a job to Claire on your phone, check progress, answer its follow-up questions and get the result back. The computer says what to get done; Claire on the phone decides how. This page helps you pick an entry point and a connection, then points you to the step-by-step guides.

AI agents: go straight to the [agent quick path](agent-quickstart.md).

On the phone: install the APK ([Releases](https://github.com/kilvz/Claire/releases/latest)), open Claire once and add a model. If Claire only needs to chat, browse the web and work with files, Android 11 is enough; to let it operate phone apps, also finish the phone-control setup in the [setup guide](setup-guide.md) (Android 12+).

手机端的前提：装好 APK（[Releases](https://github.com/wangzan101/Mika/releases/latest)）、打开过一次 Mika、配好模型。只让 Mika 聊天、上网、处理文件时，安卓 10 就行；要它操作手机 App，还要按[设置指南](setup-guide.md)完成手机操作设置（安卓 12+）。

Both entry points reach the same task service on the phone. **Normally one is enough**; you can use both if you need to connect different clients.

| Your situation | Pick | Read |
| --- | --- | --- |
| Your computer agent can run commands and supports Skills | **Skill**: includes its own CLI script, so no separate CLI install and no MCP configuration | [Install the Skill](computer-install.md#skill-install) |
| You want to submit tasks from a terminal or script | **CLI**: the `mika` command | [Install the CLI](computer-install.md#cli-install), [connection and task commands](cli.md) |
| You use a client that speaks MCP | **MCP**: Claire acts as an MCP server | [Computer access (MCP)](mcp.md) |

Not sure? If your agent supports Skills, use the Skill; otherwise use MCP.

## Step 2: pick a connection (USB or Wi-Fi / VPN)

两种入口都能用这两种连法。在手机的 设置 › 高级 › 连接电脑 里，「CLI / Skill」和「MCP」共用同一个连接方式选择。

| | USB (recommended) | Wi-Fi / private VPN |
| --- | --- | --- |
| 什么时候用 | 手机用数据线连着电脑 | 不想插线，或者人不在手机旁边（远程用） |
| 怎么打开 | 电脑上一条命令，不用碰手机；CLI 的 `connect` 会替你打开 | 在手机的 设置 › 高级 › 连接电脑 里打开「网络访问」，默认关着 |
| 电脑上要有 | adb（Android platform-tools），手机在 `adb devices` 里显示为 `device` | 和手机在同一个 Wi-Fi，或同一个私有 VPN 网络里 |
| 监听在哪 | 只在手机本机上，Wi-Fi 上连不到 | 只接受局域网、私有 VPN 网络的地址，公网和移动数据不接受 |

Each connection has its own switch and token, and both can be on at once. The connection is plain HTTP, so use it only on networks you trust, and don't share the token. Payments and anything that needs your consent can only be handled on the phone; tasks from the computer never approve them for you.

## Step 3: follow the guide

- **CLI 或 Skill**：先按[安装、升级和卸载](computer-install.md)装好，再看[连接与任务命令](cli.md)。
- **MCP**：按[电脑连接（MCP）](mcp.md)，USB 和 Wi-Fi / VPN 两种连法都有一步步的说明。
- **飞书**：可选的[飞书连接器](feishu.md)扫码创建或关联机器人后，在飞书私聊里派任务、收结果；电脑上的连接器进程要一直在线。
- **让电脑上的 AI 助手替你装**：手机经 USB 连着电脑时，把[用电脑上的 AI 助手安装](install-with-agent.md)这份说明交给它：它先把 Mika 装到手机上；你也要电脑访问的话，它会按你选的入口接着配好。

## Task desk (`mika ui`)

不想敲命令时，连好手机后运行 `mika ui`，电脑浏览器会打开一个任务台：派任务、看步骤进度、回答追问、追加要求、取消任务，其他入口派的近期任务也会列出来。页面在后台时默认暂停读取，切回来再更新；需要接管的步骤要在手机上处理。界面按浏览器语言显示简体中文或英文。

To get alerts while working in another window, open the phone connection details at the bottom left, turn on **Desktop notifications** and allow notifications in your browser. The desk alerts you when a task needs an answer or a phone takeover, finishes or fails. Click a notification to open the exact turn. Existing states and ordinary progress updates stay quiet.

在手机「设置 → 高级 → 连接电脑 → 高级设置」打开「允许电脑查看历史记录」后，左侧还会列出手机保存的对话，包括直接在手机上发起的对话。用「加载更多对话」和「加载更早的轮次」继续翻阅。手机发起的任务可在这里查看，在手机上继续或处理追问。此开关默认关闭，授权范围包含所有对话、运行记录和已录制的 Trace 正文，USB 与私有网络连接共用。

The sidebar groups the latest 50 remote tasks by conversation. Read each turn in the center and use the composer to continue after a turn ends. Select **View process** to expand the phone’s report and the updates observed in this tab above that turn’s reply. Select **Hide process** to collapse it. The composer keeps your current draft. Select **New chat** to start a separate conversation.

On the phone, open **Settings → Connect a computer → Advanced** and enable **Allow computers to view history** to include saved phone conversations in the sidebar. **Load more conversations** and **Load earlier turns** page through the archive. Tasks started on the phone can be viewed here and continued or answered on the phone. This permission is off by default and covers all conversations, run records and recorded Trace bodies over both USB and private-network connections.

Each turn’s **View process** can show saved run events and detailed Trace entries, including model attempts, tool calls, timing, input and cached tokens, and the first changed request block. **Read request and reply** loads redacted text one page at a time. Recordings update while the page is visible, and switching the inspected turn keeps the composer’s draft. Detailed recording must have been enabled beforehand in Developer options in a debug or perf build. Missing, rotated and incomplete records are identified in the view.

On a phone with task recovery, the desk matches a missing submission receipt by ID when the connection returns. Choose **Find task** if the task is outside the recent list. If the phone has no record yet, choose **Retry with the same ID**. The tab keeps the pending request across a reload until you recover it, retry successfully or dismiss it.

- 多台 ADB 设备时，在页面里选一台，或启动时用 `mika ui --device SERIAL` 指定；Wi-Fi / 私有 VPN 连接沿用 `--url` 和 `--token-file`。
- 只装了 Skill 时用 `python3 <技能目录>/mika/scripts/mika_cli.py ui`（Windows 用 `py -3`）。
- 新任务或追问都可以点「附加文件」附上文件，也可以把剪贴板里的图片直接粘贴到输入框。最多 9 个文件、合计不超过 200 MiB；发送前可以移除，也可以只发文件不写文字。手机会把它们导入这段对话的工作区，重名文件自动编号。
- 任务在手机上导出了结果文件时，那一轮会显示带文件名和大小的下载按钮，点它保存一份。结果文件不见了或被改过会报错。附件和下载需要手机和任务台都是支持它的版本。
- 浏览器没自动打开时加 `--no-open`，把终端打出的链接复制到本机浏览器。
- 任务台只监听本机 `127.0.0.1` 的随机端口，每次启动生成新的链接；链接里的密钥就是使用权，不要发给别人。终端按 Ctrl+C 关掉任务台，已经交给手机的任务照常运行。

## Export a run record

When a task is stuck, the result looks wrong, or another tool on the computer needs to debug it, pull that turn's redacted record over the same connection. It is the same event stream as the phone's process view, redacted again, and it does not include screenshot files.

```bash
mika task export TASK_OR_RUN_ID --json
```

The JSON has `exportFormat` 1 and states `task_id`, `conversation_id` and run_id (`conversation_id` is the same value as `conversation` on `task status`). `partial: true` means the turn is still in progress and the events are what has been written so far. An unknown id fails with an explicit error. For one event per line: `mika task export ID --events`.

**View process** on the desk is still the progress observed in that page, not this full event stream. Downloading the same JSON from the desk, or attaching an OTLP Trace or screenshots, is left for later.
