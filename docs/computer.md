# Use Claire from a computer

AI tools on your computer (or you, in a terminal) can hand a job to Claire on your phone, check progress, answer its follow-up questions and get the result back. The computer says what to get done; Claire on the phone decides how. This page helps you pick an entry point and a connection, then points you to the step-by-step guides.

AI agents: go straight to the [agent quick path](agent-quickstart.md).

On the phone: install the APK ([Releases](https://github.com/kilvz/Claire/releases/latest)), open Claire once and add a model. If Claire only needs to chat, browse the web and work with files, Android 11 is enough; to let it operate phone apps, also finish the phone-control setup in the [setup guide](setup-guide.md) (Android 12+).

Prerequisites for the mobile version: install the APK ([Releases](https://github.com/wangzan101/Mika/releases/latest)), open Mika once, and configure the model. When Mika is only allowed to chat, surf the Internet, and process files, Android 10 is enough; if you want it to operate the mobile app, you must also press [SETUP-GUIDE](setup-guide.md) to complete the mobile operation settings (Android 12+).

Both entry points reach the same task service on the phone. **Normally one is enough**; you can use both if you need to connect different clients.

**通常选一种就够了**；要同时接入不同的客户端时，也可以并用。两种入口不一样：经 MCP，电脑上的 AI 像你一样跟 Mika 说话，和你在手机上用 Mika 是同一段对话、同样的能力；CLI 直接开任务、查状态，适合脚本。

| 你的情况 | 选 | 去看 |
| --- | --- | --- |
| 用的是支持 MCP 的客户端（Claude Code、claude.ai、ChatGPT 等） | **MCP**：Mika 当 MCP 服务器 | [电脑连接（MCP）](mcp.md) |
| 电脑上的 Agent 加不了 MCP，但能执行命令、支持 Skill | **Skill**：自带 CLI 脚本，不用另装 CLI | [安装 Skill](computer-install.md#skill安装) |
| You want to submit tasks from a terminal or script | **CLI**: the `mika` command | [Install the CLI](computer-install.md#cli-install), [connection and task commands](cli.md) |

拿不准时：能加 MCP 就用 MCP，否则用 Skill。

## Step 2: pick a connection (USB or Wi-Fi / VPN)

两种入口都能用这两种连法。最省事的是在手机 设置 › 让 AI 用 Mika › 接一个新的 AI 的「发一段话，让它自己连」里复制连接说明，发给电脑上的 AI，让它自己选、自己连；自己动手时照下面的步骤做。

| | USB (recommended) | Wi-Fi / private VPN |
| --- | --- | --- |
| When to use | The mobile phone is connected to the computer with a data cable | Don’t want to plug in the wire, or no one is near the mobile phone (remote use) |
| 怎么打开 | 电脑上一条命令，不用碰手机；CLI 的 `connect` 会替你打开 | 在手机 设置 › 让 AI 用 Mika › 其他连接方式 里打开「经 Wi-Fi 连接」，默认关着 |
| The computer must have | adb (Android platform-tools), the mobile phone will be displayed as `device` in `adb devices` | Be in the same Wi-Fi or the same private VPN network as the mobile phone |
| Where to monitor | Only on the mobile phone, not connected to Wi-Fi | Only accept addresses of LAN and private VPN networks, public network and mobile data are not accepted |

两种连法各有自己的开关和令牌，可以都开。电脑或网页版 AI 不在同一网络时，在 让 AI 用 Mika 页顶部的卡片上打开远程连接（Tailscale 或自建网关），见[电脑连接（MCP）](mcp.md#远程连接)。连接是明文 HTTP，只在自己信任的网络里用；令牌别发给别人。付款、需要你同意的操作只能在手机上处理，电脑交来的任务不会替你点。

## Step 3: follow the guide

- **CLI or Skill**: Press [Install, Upgrade and Uninstall](computer-install.md) to install it first, and then look at [Connect and Task Command](cli.md).
- **MCP**: Press [Computer Connection (MCP)](mcp.md), there are step-by-step instructions for both USB and Wi-Fi/VPN connection methods.
- **Feishu**: After scanning the optional [Feishu Connector](feishu.md) code to create or associate the robot, assign tasks and receive results in Feishu private chat; the connector process on the computer must always be online.
- **Let the AI ​​​​assistant on the computer install it for you**: When your phone is connected to the computer via USB, give it the instructions [install-with-agent.md]: it will first install Mika on the phone; if you also want to access it from the computer, it will configure it according to the entrance you selected.

## Task desk (`mika ui`)

When you don’t want to type commands, connect your phone and run `mika ui`, and a computer browser will open a task console: assign tasks, check step progress, answer follow-up questions, add requirements, cancel tasks, and recent tasks assigned by other portals will also be listed. When the page is in the background, reading is paused by default, and it is switched back and updated again; the steps that need to be taken over must be processed on the mobile phone. The interface displays Simplified Chinese or English according to the browser language.

To get alerts while working in another window, open the phone connection details at the bottom left, turn on **Desktop notifications** and allow notifications in your browser. The desk alerts you when a task needs an answer or a phone takeover, finishes or fails. Click a notification to open the exact turn. Existing states and ordinary progress updates stay quiet.

左侧还会列出手机保存的对话，包括直接在手机上发起的对话。用「加载更多对话」和「加载更早的轮次」继续翻阅。手机发起的任务可在这里查看，在手机上继续或处理追问。不用在手机上另开，连上的电脑都能只读地查看所有对话、运行记录和已录制的 Trace 正文，各种连接方式都一样。

The sidebar groups the latest 50 remote tasks by conversation. Read each turn in the center and use the composer to continue after a turn ends. Select **View process** to expand the phone’s report and the updates observed in this tab above that turn’s reply. Select **Hide process** to collapse it. The composer keeps your current draft. Select **New chat** to start a separate conversation.

On the phone, open **Settings → Connect a computer → Advanced** and enable **Allow computers to view history** to include saved phone conversations in the sidebar. **Load more conversations** and **Load earlier turns** page through the archive. Tasks started on the phone can be viewed here and continued or answered on the phone. This permission is off by default and covers all conversations, run records and recorded Trace bodies over both USB and private-network connections.

Each turn’s **View process** can show saved run events and detailed Trace entries, including model attempts, tool calls, timing, input and cached tokens, and the first changed request block. **Read request and reply** loads redacted text one page at a time. Recordings update while the page is visible, and switching the inspected turn keeps the composer’s draft. Detailed recording must have been enabled beforehand in Developer options in a debug or perf build. Missing, rotated and incomplete records are identified in the view.

On a phone with task recovery, the desk matches a missing submission receipt by ID when the connection returns. Choose **Find task** if the task is outside the recent list. If the phone has no record yet, choose **Retry with the same ID**. The tab keeps the pending request across a reload until you recover it, retry successfully or dismiss it.

- When there are multiple ADB devices, select one on the page, or specify it with `mika ui --device SERIAL` when starting; Wi-Fi/private VPN connections continue to use `--url` and `--token-file`.
- Use `python3 <skill directory>/mika/scripts/mika_cli.py ui` when only Skill is installed (`py -3` for Windows).
- For new tasks or questions, you can click "Attach File" to attach a file, or you can paste the image in the clipboard directly into the input box. Up to 9 files, totaling no more than 200 MiB; you can remove them before sending, or just send the files without writing text. The phone will import them into the workspace of this conversation, and files with the same name will be automatically numbered.
- When the task exports the result file on the mobile phone, a download button with the file name and size will be displayed in that round. Click it to save a copy. As a result, the file is missing or has been modified, and an error will be reported. Attachments and downloads require that both the mobile phone and the task platform support it.
- If the browser does not open automatically, add `--no-open` and copy the link typed from the terminal to the local browser.
- The taskbench only listens to the random port of the local `127.0.0.1`, and generates a new link every time it is started; the key in the link is the right to use, do not send it to others. Press Ctrl+C in the terminal to close the task console, and the tasks that have been assigned to the mobile phone will continue to run as usual.

## Export a run record

When a task is stuck, the result looks wrong, or another tool on the computer needs to debug it, pull that turn's redacted record over the same connection. It is the same event stream as the phone's process view, redacted again, and it does not include screenshot files.

```bash
mika task export TASK_OR_RUN_ID --json
```

The JSON has `exportFormat` 1 and states `task_id`, `conversation_id` and run_id (`conversation_id` is the same value as `conversation` on `task status`). `partial: true` means the turn is still in progress and the events are what has been written so far. An unknown id fails with an explicit error. For one event per line: `mika task export ID --events`.

**View process** on the desk is still the progress observed in that page, not this full event stream. Downloading the same JSON from the desk, or attaching an OTLP Trace or screenshots, is left for later.
