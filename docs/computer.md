# Use Claire from a computer

AI tools on your computer (or you, in a terminal) can hand a job to Claire on your phone, check progress, answer its follow-up questions and get the result back. The computer says what to get done; Claire on the phone decides how. This page helps you pick an entry point and a connection, then points you to the step-by-step guides.

AI agents: go straight to the [agent quick path](agent-quickstart.md).

On the phone: install the APK ([Releases](https://github.com/kilvz/Claire/releases/latest)), open Claire once and add a model. If Claire only needs to chat, browse the web and work with files, Android 11 is enough; to let it operate phone apps, also finish the phone-control setup in the [setup guide](setup-guide.md) (Android 12+).

Prerequisites for the mobile version: install the APK ([Releases](https://github.com/kilvz/Claire/releases/latest)), open Claire once, and configure the model. When Claire is only allowed to chat, surf the Internet, and process files, Android 10 is enough; if you want it to operate the mobile app, you must also press [SETUP-GUIDE](setup-guide.md) to complete the mobile operation settings (Android 12+).

Both entry points reach the same task service on the phone. **Normally one is enough**; you can use both if you need to connect different clients.

**Normally one is enough**; you can also use both when you need to connect different clients at the same time. The two entry points differ: over MCP, the AI on your computer talks to Claire just like you do, in the same conversation and with the same capabilities as when you use Claire on the phone; the CLI starts tasks and checks status directly, which suits scripts.

| Your situation | Choose | See |
| --- | --- | --- |
| You use a client that supports MCP (Claude Code, claude.ai, ChatGPT, etc.) | **MCP**: Claire acts as an MCP server | [Computer connection (MCP)](mcp.md) |
| The agent on your computer can't add MCP, but can run commands and supports Skills | **Skill**: ships with CLI scripts, no separate CLI install needed | [Install the Skill](computer-install.md#skill-install) |
| You want to submit tasks from a terminal or script | **CLI**: the `claire` command | [Install the CLI](computer-install.md#cli-install), [connection and task commands](cli.md) |

When in doubt: if you can add MCP, use MCP; otherwise use the Skill.

## Step 2: pick a connection (USB or Wi-Fi / VPN)

Both entry points work with both connection methods. The easiest way is to copy the connection instructions from Settings › Let AI use Claire › Connect a new AI › "Send a message and let it connect itself" on the phone, send them to the AI on your computer, and let it choose and connect on its own; if you do it yourself, follow the steps below.

| | USB (recommended) | Wi-Fi / private VPN |
| --- | --- | --- |
| When to use | The mobile phone is connected to the computer with a data cable | Don’t want to plug in the wire, or no one is near the mobile phone (remote use) |
| How to turn it on | One command on the computer, no need to touch the phone; the CLI's `connect` turns it on for you | On the phone, open Settings › Let AI use Claire › Other connection methods and turn on "Connect over Wi-Fi"; off by default |
| The computer must have | adb (Android platform-tools), the mobile phone will be displayed as `device` in `adb devices` | Be in the same Wi-Fi or the same private VPN network as the mobile phone |
| Where to monitor | Only on the mobile phone, not connected to Wi-Fi | Only accept addresses of LAN and private VPN networks, public network and mobile data are not accepted |

Each connection method has its own switch and token, and you can turn on both. When the AI on your computer or the web version is not on the same network, turn on remote connection (Tailscale or a self-hosted gateway) on the card at the top of the Let AI use Claire page; see [Computer connection (MCP)](mcp.md#remote-connection). The connection is plain HTTP, so use it only on networks you trust; don't send the token to anyone else. Payments and operations that need your consent can only be handled on the phone; tasks submitted from the computer will not tap on your behalf.

## Step 3: follow the guide

- **CLI or Skill**: Press [Install, Upgrade and Uninstall](computer-install.md) to install it first, and then look at [Connect and Task Command](cli.md).
- **MCP**: Press [Computer Connection (MCP)](mcp.md), there are step-by-step instructions for both USB and Wi-Fi/VPN connection methods.
- **Feishu**: After scanning the optional [Feishu Connector](feishu.md) code to create or associate the robot, assign tasks and receive results in Feishu private chat; the connector process on the computer must always be online.
- **Let the AI ​​​​assistant on the computer install it for you**: When your phone is connected to the computer via USB, give it the instructions [install-with-agent.md]: it will first install Claire on the phone; if you also want to access it from the computer, it will configure it according to the entrance you selected.

## Task desk (`claire ui`)

When you don’t want to type commands, connect your phone and run `claire ui`, and a computer browser will open a task console: assign tasks, check step progress, answer follow-up questions, add requirements, cancel tasks, and recent tasks assigned by other portals will also be listed. When the page is in the background, reading is paused by default, and it is switched back and updated again; the steps that need to be taken over must be processed on the mobile phone. The interface displays Simplified Chinese or English according to the browser language.

To get alerts while working in another window, open the phone connection details at the bottom left, turn on **Desktop notifications** and allow notifications in your browser. The desk alerts you when a task needs an answer or a phone takeover, finishes or fails. Click a notification to open the exact turn. Existing states and ordinary progress updates stay quiet.

The left side also lists conversations saved on the phone, including conversations started directly on the phone. Use **Load more conversations** and **Load earlier turns** to keep browsing. Tasks started on the phone can be viewed here, and continued or answered on the phone. No need to open anything extra on the phone: any connected computer can view all conversations, run records and recorded Trace bodies read-only, the same for every connection method.

The sidebar groups the latest 50 remote tasks by conversation. Read each turn in the center and use the composer to continue after a turn ends. Select **View process** to expand the phone’s report and the updates observed in this tab above that turn’s reply. Select **Hide process** to collapse it. The composer keeps your current draft. Select **New chat** to start a separate conversation.

On the phone, open **Settings → Connect a computer → Advanced** and enable **Allow computers to view history** to include saved phone conversations in the sidebar. **Load more conversations** and **Load earlier turns** page through the archive. Tasks started on the phone can be viewed here and continued or answered on the phone. This permission is off by default and covers all conversations, run records and recorded Trace bodies over both USB and private-network connections.

Each turn’s **View process** can show saved run events and detailed Trace entries, including model attempts, tool calls, timing, input and cached tokens, and the first changed request block. **Read request and reply** loads redacted text one page at a time. Recordings update while the page is visible, and switching the inspected turn keeps the composer’s draft. Detailed recording must have been enabled beforehand in Developer options in a debug or perf build. Missing, rotated and incomplete records are identified in the view.

On a phone with task recovery, the desk matches a missing submission receipt by ID when the connection returns. Choose **Find task** if the task is outside the recent list. If the phone has no record yet, choose **Retry with the same ID**. The tab keeps the pending request across a reload until you recover it, retry successfully or dismiss it.

- When there are multiple ADB devices, select one on the page, or specify it with `claire ui --device SERIAL` when starting; Wi-Fi/private VPN connections continue to use `--url` and `--token-file`.
- Use `python3 <skill directory>/mika/scripts/mika_cli.py ui` when only Skill is installed (`py -3` for Windows).
- For new tasks or questions, you can click "Attach File" to attach a file, or you can paste the image in the clipboard directly into the input box. Up to 9 files, totaling no more than 200 MiB; you can remove them before sending, or just send the files without writing text. The phone will import them into the workspace of this conversation, and files with the same name will be automatically numbered.
- When the task exports the result file on the mobile phone, a download button with the file name and size will be displayed in that round. Click it to save a copy. As a result, the file is missing or has been modified, and an error will be reported. Attachments and downloads require that both the mobile phone and the task platform support it.
- If the browser does not open automatically, add `--no-open` and copy the link typed from the terminal to the local browser.
- The taskbench only listens to the random port of the local `127.0.0.1`, and generates a new link every time it is started; the key in the link is the right to use, do not send it to others. Press Ctrl+C in the terminal to close the task console, and the tasks that have been assigned to the mobile phone will continue to run as usual.

## Export a run record

When a task is stuck, the result looks wrong, or another tool on the computer needs to debug it, pull that turn's redacted record over the same connection. It is the same event stream as the phone's process view, redacted again, and it does not include screenshot files.

```bash
claire task export TASK_OR_RUN_ID --json
```

The JSON has `exportFormat` 1 and states `task_id`, `conversation_id` and run_id (`conversation_id` is the same value as `conversation` on `task status`). `partial: true` means the turn is still in progress and the events are what has been written so far. An unknown id fails with an explicit error. For one event per line: `claire task export ID --events`.

**View process** on the desk is still the progress observed in that page, not this full event stream. Downloading the same JSON from the desk, or attaching an OTLP Trace or screenshots, is left for later.
