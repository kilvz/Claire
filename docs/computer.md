# Use Claire from a computer

AI tools on your computer (or you, in a terminal) can hand a job to Claire on your phone, check progress, answer its follow-up questions and get the result back. The computer says what to get done; Claire on the phone decides how. This page helps you pick an entry point and a connection, then points you to the step-by-step guides.

AI agents: go straight to the [agent quick path](agent-quickstart.md).

On the phone: install the APK ([Releases](https://github.com/kilvz/Claire/releases/latest)), open Claire once and add a model. If Claire only needs to chat, browse the web and work with files, Android 11 is enough; to let it operate phone apps, also finish the phone-control setup in the [setup guide](setup-guide.md) (Android 12+).

Prerequisites for the mobile version: install the APK ([Releases](https://github.com/wangzan101/Mika/releases/latest)), open Mika once, and configure the model. When Mika is only allowed to chat, surf the Internet, and process files, Android 10 is enough; if you want it to operate the mobile app, you must also press [SETUP-GUIDE](setup-guide.md) to complete the mobile operation settings (Android 12+).

Both entry points reach the same task service on the phone. **Normally one is enough**; you can use both if you need to connect different clients.

| Your situation | Pick | Read |
| --- | --- | --- |
| Your computer agent can run commands and supports Skills | **Skill**: includes its own CLI script, so no separate CLI install and no MCP configuration | [Install the Skill](computer-install.md#skill-install) |
| You want to submit tasks from a terminal or script | **CLI**: the `mika` command | [Install the CLI](computer-install.md#cli-install), [connection and task commands](cli.md) |
| You use a client that speaks MCP | **MCP**: Claire acts as an MCP server | [Computer access (MCP)](mcp.md) |

Not sure? If your agent supports Skills, use the Skill; otherwise use MCP.

## Step 2: pick a connection (USB or Wi-Fi / VPN)

These two connection methods can be used for both entrances. In the phone's Settings › Advanced › Connect to Computer, "CLI/Skill" and "MCP" share the same connection method selection.

| | USB (recommended) | Wi-Fi / private VPN |
| --- | --- | --- |
| When to use | The mobile phone is connected to the computer with a data cable | Don’t want to plug in the wire, or no one is near the mobile phone (remote use) |
| How to open | A command on the computer without touching the phone; CLI `connect` will open it for you | Turn on "Network Access" in the phone's Settings › Advanced › Connect to Computer, it is off by default |
| The computer must have | adb (Android platform-tools), the mobile phone will be displayed as `device` in `adb devices` | Be in the same Wi-Fi or the same private VPN network as the mobile phone |
| Where to monitor | Only on the mobile phone, not connected to Wi-Fi | Only accept addresses of LAN and private VPN networks, public network and mobile data are not accepted |

Each connection has its own switch and token, and both can be on at once. The connection is plain HTTP, so use it only on networks you trust, and don't share the token. Payments and anything that needs your consent can only be handled on the phone; tasks from the computer never approve them for you.

## Step 3: follow the guide

- **CLI or Skill**: Press [Install, Upgrade and Uninstall](computer-install.md) to install it first, and then look at [Connect and Task Command](cli.md).
- **MCP**: Press [Computer Connection (MCP)](mcp.md), there are step-by-step instructions for both USB and Wi-Fi/VPN connection methods.
- **Feishu**: After scanning the optional [Feishu Connector](feishu.md) code to create or associate the robot, assign tasks and receive results in Feishu private chat; the connector process on the computer must always be online.
- **Let the AI ​​​​assistant on the computer install it for you**: When your phone is connected to the computer via USB, give it the instructions [install-with-agent.md]: it will first install Mika on the phone; if you also want to access it from the computer, it will configure it according to the entrance you selected.

## Task desk (`mika ui`)

When you don’t want to type commands, connect your phone and run `mika ui`, and a computer browser will open a task console: assign tasks, check step progress, answer follow-up questions, add requirements, cancel tasks, and recent tasks assigned by other portals will also be listed. When the page is in the background, reading is paused by default, and it is switched back and updated again; the steps that need to be taken over must be processed on the mobile phone. The interface displays Simplified Chinese or English according to the browser language.

To get alerts while working in another window, open the phone connection details at the bottom left, turn on **Desktop notifications** and allow notifications in your browser. The desk alerts you when a task needs an answer or a phone takeover, finishes or fails. Click a notification to open the exact turn. Existing states and ordinary progress updates stay quiet.

After turning on "Allow computer to view history" in "Settings → Advanced → Connect to Computer → Advanced Settings" on your phone, conversations saved on your phone will also be listed on the left, including conversations initiated directly on your phone. Use "Load more conversations" and "Load earlier rounds" to continue scrolling. Tasks initiated by the mobile phone can be viewed here, and continued or handled on the mobile phone. This switch is turned off by default. The authorization scope includes all conversations, running records, and recorded Trace text. The USB and private network connections are shared.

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
