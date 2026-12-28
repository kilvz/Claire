# Computer CLI and Agent Skill

> Using Claire from a computer? Start with [Use Claire from a computer](computer.md): how to choose between CLI + Skill and MCP, and how to connect.

> 从电脑使用 Mika，先看[从电脑使用 Mika](computer.md)：怎么在 CLI + Skill 和 MCP 之间选、怎么连。

CLI 调用手机上的普通 HTTP 任务 API,直接开任务、查状态;这套接口目前冻结(不加新功能)。MCP 不走这条路:经 MCP 是像用户一样跟 Mika 说话,话交给对话的前台,见[电脑连接(MCP)](mcp.md)。CLI 不需要 MCP SDK、握手、工具发现或 MCP 客户端配置。Skill 告诉电脑 Agent 怎样使用 CLI、处理追问和报告真实结果;手机上的 Mika 仍负责规划和执行。

```mermaid
flowchart LR
    Skill["Computer agent + Skill"] --> CLI["Claire CLI"]
    Shell["User / shell script"] --> CLI
    subgraph Phone["Android phone · shared listener and authentication"]
        API["RemoteTaskApi · /api/v1"]
        Shared["RemoteTaskService · shared task operations"]
        Hub["RemoteTaskHub · one task index"]
        Engine["TaskService / TaskRun / AgentLoop"]
        API --> Shared
        Shared --> Hub --> Engine
    end
    CLI -->|"HTTP, optionally forwarded through ADB"| API
```

## Installation and maintenance

See the [CLI / Skill installation guide](computer-install.md) for installation, updates, rollback and removal. Normally choose either the CLI or MCP. The phone must support task API v1, first shipped in Claire 2.0.0.

With only the Skill installed, `mika` below means `python3 <skills-directory>/mika/scripts/mika_cli.py` (`py -3` on Windows).

## Connect

ADB mode requires Android platform-tools and either USB or connected wireless ADB. For wireless ADB, this computer must be paired and connected to the phone, which must appear as `device` in `adb devices`. Pairing Claire's built-in helper on the phone does not pair the computer; both also differ from direct LAN access below.

```bash
mika devices --json
mika connect --device SERIAL --json
mika doctor --device SERIAL --json
```

You may omit `--device` when exactly one device is online; the existing ANDROID_SERIAL environment variable is also supported. Multiple devices require a choice, and connection failure never selects a different phone. `connect` runs Claire's official bootstrap script to enable computer access and start the required helper; it does not submit a task. Other commands only read the current connection.

Each invocation reads the current token, port and boot number, allocates its own temporary `adb forward tcp:0` mapping, then removes only that mapping. Tokens stay in process memory; bootstrap output is captured instead of printed. Exiting the CLI leaves the phone service and ongoing tasks running.

同一台手机并排装了调试版时，可以用 `mika connect --package com.wangzan101.mika.dev` 连接。它是连接选项，每个走 ADB 的子命令都接受，后续命令继续指定同一个包名即可。省略 `--package` 时连接 `com.wangzan101.mika`。如果两个版本都开启电脑连接，请为它们设置不同的监听端口。`--package` 用于 ADB 连接，不能与 `--url` 同用。

The CLI handles forwarding; you do not need the MCP instructions for manually forwarding a fixed port. After reconnecting the cable, make sure the same phone is back in ADB. After a phone reboot or turning off computer access, run `connect` again.

If another program on the computer occupies the default ADB server port (usually 5037) and conflicts with the ADB used by Claire, you can specify a separate server port for Claire:

```bash
mika --adb-server-port 5038 devices --json
mika --adb-server-port 5038 connect --device SERIAL --json
```

它和 `--device` 一样是连接选项,每个子命令都接受。这是电脑上 ADB 服务器的端口,与手机上 Mika 的监听端口无关,也不能与 `--url` 同用。不指定时沿用 adb 自己的选择(包括 `ANDROID_ADB_SERVER_PORT` 环境变量)。换了服务器端口后,无线 ADB 设备要在这个服务器上重新 `adb -P 5038 connect`。有的手机拔插 USB 时会重启 `adbd`,由 USB 启动的手机助手会随之退出;在 Mika 里完成无线调试配对后,手机端会自己重新拉起助手。

Alternatively, use a LAN/private-network connection explicitly enabled in the phone's settings:

```bash
mika --url http://PHONE:8765 --token-file /path/to/private-token-file doctor --json
```

The private token file contains only the access token. Use the server origin or `/api/v1` URL, not `/mcp`; URL credentials are rejected. The CLI refuses redirects and ignores ambient HTTP proxies. The server retains its private-network restrictions. Plain LAN HTTP does not encrypt traffic; ADB or a trusted private network can be used.

## Read-only screen reading over ADB

```bash
mika screen --device SERIAL --json
# Debug build installed side by side
mika screen --device SERIAL --package com.wangzan101.mika.dev --json
```

`screen` runs the screen-reading entry point in the Claire APK as the shell user over authorized ADB, reading the accessible windows and control trees on each display (including Claire's virtual display); each window carries a `display_id`. It connects using Android's public `UiAutomation` capability with `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`, so Claire's accessibility service keeps running while reading the screen; the system's built-in `adb shell uiautomator dump` uses a connection that suppresses other accessibility services and would temporarily disconnect Claire, so do not use it as a substitute. When the system cannot provide such a connection it reports an error directly, without falling back to a suppressing method.

Read-only: no taps, no input, no settings changes, and no task service needed on the phone. Password fields (and their child controls) output no text or description, only `password: true`; a single read covers at most 2500 controls and 60 levels, each text at most 1000 characters, and the whole output is about 1 million characters; focused and active windows are read first. When exceeded, `truncated` is true and `truncated_by` names which limit (`nodes`, `depth`, `text`, `output`); check `node_count` and `truncated` before using the result. When another UI automation session is occupying it, returns `screen_unavailable` (`reason` is `connect_failed`); when the phone cannot finish reading within 15 seconds, returns `timeout`. Requires a Claire version that includes this entry point; older versions return `reason` `outdated_app` and prompt for an update, ADB errors are `adb_failed`, and output that is not screen-reading output is `unreadable`; none of these treat raw phone output as a result. This command is not available with a LAN-only connection (`--url`).

## Troubleshoot App notifications not being received

```bash
mika notification-doctor --device SERIAL --package com.example.app --json
```

When notifications from an App cannot be received, use it to read the notification-related configuration of the App via ADB, without requiring the task service on the phone. `--dependency package name` checks related packages together (repeatable), `--listener package name/class name` checks the authorization and binding of a notification listening service, `--user ID` checks other Android users or clones (default 0). It doesn't open the app, change settings, or return notification content. No problem found in the report does not mean that the notification will be delivered. Try it with a real notification later. This command does not exist when only using LAN connection (`--url`).

## Task command

```bash
mika --device SERIAL task run --goal-file task.txt --json
mika --device SERIAL task status TASK_ID --json
mika --device SERIAL task wait TASK_ID --timeout 45 --json
mika --device SERIAL task answer TASK_ID --text-file answer.txt --json
mika --device SERIAL task steer TASK_ID --text "Only summarize today's messages" --json
mika --device SERIAL task cancel TASK_ID --json
mika --device SERIAL task list --limit 10 --json
mika --device SERIAL task export TASK_OR_RUN_ID --json
```

Use `--goal` / `--text` for simple text, or UTF-8 files for multiline input. A file argument of `-` reads stdin. `run --conversation CONVERSATION_ID` starts another task in an existing remote conversation; `answer` only answers an open question. Existing mcp- conversation IDs remain valid across both interfaces. Their historical prefix does not mean the CLI uses MCP.

`run` returns as soon as a task ID is available. Each `wait` lasts at most 50 seconds and returns on a status change or completion. An existing question or phone handoff is returned immediately. Budget expiry returns the current state without failing, cancelling or resubmitting the phone task. Cancellation's `accepted` is an acknowledgement; query the task and observe cancelled before reporting that it has stopped.

`steer` adds instructions to a `running` remote task without changing its task ID or context. It also accepts `--text-file` (a file or `-` for stdin), up to 4000 characters. `accepted: true` and `message_id` acknowledge inbox delivery only. Query `status` and find the message in `steers`: `received` means queued, `joined` means added to this task's context, and `not_applied` means unused when the task ended or was cancelled. `joined` does not prove successful execution. An action already executing finishes first; steering does not undo past actions.

Queued, paused, question-waiting, phone-handoff and terminal tasks reject steering (409). Use `answer` for questions and the phone for handoff/approvals. Even a race with task completion never starts another task. Do not repeat a write whose response was lost: query the same task, and report uncertainty if no message ID was received and delivery cannot be established. Steering requires the APK's `task_steer` capability; older APKs prompt an update instead of falling back to a new task.

`export` pulls the redacted on-disk record for a task id or run id (the same `run.json` and `events.jsonl` as the phone's process view, redacted again). The default is one JSON object with `exportFormat` 1. The header maps `task_id`, `conversation_id` and run_id, and `events` is an array. `partial: true` means the run is still in progress and the events are what has been written so far. `--events` prints the header as the first line and then one event per line. Screenshot files are omitted; `media` events keep only the id and step. An unknown id fails with an explicit error. Runs started on the phone itself are not exported. Older APKs without the run_export capability ask you to update.

导出只写到标准输出，没有 `--output` 参数，要存成文件请重定向，例如 `mika task export RUN_ID --events > run.jsonl`。加了 `--events` 时输出原样的 NDJSON，`--json` 不起作用，换行固定为 LF（Windows 上也一样）。CLI 最多读 32 MiB，超过时报 `export_too_large`。手机声明 `run_export_chunks` 时，CLI 按块拉取（每块最多 512 KiB）再拼起来，所以局域网、USB 和中继三种连接都能导出超过 1 MiB 的记录；任务还在跑、记录在拉取途中变了时会从头再拉，连续三次都在变则报 `export_changed`，等任务结束再导。

`task list` 用 `--limit` 控制条数，范围 1–50，默认 10。还有更早的任务时结果带 `next_before`，把它传给 `--before` 取下一页。本机对话和运行记录的分页（`offset` / `limit`）只在下面的 HTTP 历史接口里提供，CLI 没有对应命令。

`--json` 将成功结果和错误都作为单个 JSON 对象写入 stdout;默认输出缩进 JSON,错误写入 stderr。连接选项和 `--json` 可以写在命令前后。可用 `--request-timeout` 调整 HTTP 超时（1–120 秒，默认 15）;等待请求的读取预算至少是任务等待时间加 5 秒。`--adb` 指定 ADB 程序（默认 `adb`），`--version` 显示 CLI 版本。Mika 自己的 `--package`（指定 Mika 的应用 ID）不能用于 `devices` 和 `notification-doctor`；`notification-doctor` 的 `--package` 指要排查的 App。

| Exit code | Meaning |
| --- | --- |
| 0 | Successful call; a task may still be active or awaiting user action, or cancellation may still be pending. |
| 1 | Explicit API rejection, or a task observed as failed / cancelled. |
| 2 | Input, configuration, connection or protocol incompatibility. |
| 4 | Write outcome unknown; the phone may have accepted it, and it was not retried. |
| 130 | A local read/wait was interrupted; no phone task cancellation was requested. |

On a phone advertising `task_recovery`, the CLI generates a lowercase UUID before submitting and the phone records it before starting the task. For automation, save your own UUID first and pass it to `task run --request-id UUID --goal ...`. A lost receipt returns exit 4 with the `task_id`. Reconnect to the same phone and run `mika task status UUID`. If the phone still returns 404 and you intend to retry, use the same ID, goal and conversation argument. A replay returns the existing task. Reusing the ID for a different request returns 409. The CLI never automatically resends a write.

After an app process restart the same ID retrieves the answer and verification fields, failure reason or cancellation. An unfinished task returns `failed` with `failure_kind=interrupted`. Deleting a conversation clears its remote task contents. Its used IDs return 410 and cannot start tasks again. Finished task records are kept for 30 days, up to the latest 1000; after that the same ID counts as a new request. IDs held only in memory before upgrading cannot be reconstructed. Ordinary submissions still work on older phones with the previous recent-task lookup. An explicit `--request-id` requires a compatible phone; the error then names the phone version and the missing capability, and dropping the flag submits normally.

`doctor` checks connectivity/API and available device state; it explicitly reports model configuration as unverified. It neither invokes a model nor starts a task, and cannot establish real-device task acceptance. Missing `verified` means unknown. Payment confirmations, phone handoff and access to phone-local tasks retain the same boundaries as MCP.

## Task attachments and downloads

Phones advertising `task_files` accept up to 9 attachments totalling 200 MiB per task. The client transfers them in chunks and the phone imports them into the conversation workspace before starting the task. Answers and steering messages accept text.

```bash
mika task run --goal "Check the list and export the result" --attach list.csv --attach photo.png --json
mika task status TASK_ID --json
mika task download TASK_ID FILE_ID --output checked.csv
```

Use the file ID, name, size and export digest in the task’s `files` field. The CLI stages the download in the destination directory and creates the requested file only after verification. An existing file is preserved. On macOS and Linux volumes without hard links, such as exFAT, it copies the verified file into an exclusively created destination. Check that file if the final local write is interrupted. Files can be downloaded while the phone retains the remote task ID. The original export remains in the phone’s Downloads after the task receipt expires. If a submission with attachments loses its receipt, look up the original request ID. The desk retries with the same upload IDs in their original order. Running the CLI again with local paths creates new upload IDs. If the original request was accepted, the phone returns 409 and you can retrieve the task by its original request ID.

## 亮屏解锁、通话与小应用

这些命令走 HTTP 接口上的手机工具（`PhoneTools`）。手机发现响应里有对应能力（`device_control`、`calls`、`miniapps`、`miniapp_import`）时才可用；手机不支持的项不会出现，CLI 会报缺哪项能力。亮屏和解锁还要手机 设置 › 手机操作 里的「亮屏和解锁」开着（默认开），关着时返回 `disabled`。

```bash
mika device state --json                       # 只读设备状态
mika device wake --json                        # 点亮屏幕
mika device unlock --json                      # 用手机上保存的解锁凭据解锁
mika call state --json
mika call dial 10086 --sim-id 1 --task-file call-task.json --json
mika call answer CALL_ID --json
mika call hangup CALL_ID --json
mika call takeover --json
mika miniapp list --json
mika miniapp authoring --json
mika miniapp open APP_ID [--file PATH] --json
mika miniapp query APP_ID --action ACTION [--params '{"k":"v"}'] --json
mika miniapp query APP_ID --sql "SELECT ..." --json
mika miniapp run APP_ID ACTION [--params '{"k":"v"}'] --json
mika miniapp save request.json --json          # 正文同 mika_miniapp_save 的参数
mika miniapp import app.mikaapp --json
```

手机工具返回 `"ok": false` 时退出码为 1，结果里的 `message` 说明原因。

## Browser task desk

```bash
mika ui                      # open the task desk in a local browser
mika ui --device SERIAL --no-open
```

`mika ui` serves a page for this computer only on a random `127.0.0.1` port. It uses the same task commands to start tasks, follow progress, answer questions, add instructions and cancel, and shows Simplified Chinese or English depending on the browser's language. The part of the link after `#` is the session secret for this run; browsers do not send it anywhere. The server also checks Host and Origin and accepts only a fixed set of actions. It is an interactive page for people and does not support `--json`. See [Use Claire from a computer](computer.md#task-desk-mika-ui).

## HTTP contract

All paths below are relative to `/api/v1` and use the same Bearer authentication. POST bodies are application/json objects. Errors use HTTP status plus a structured code/message, without MCP envelopes. Unknown fields are rejected.

| Method and path | Input / response |
| --- | --- |
| GET root | API version, server version, capabilities and input limits. |
| GET /device | Read-only device state; 503 if unavailable. |
| POST /device/wake、/device/unlock | 空对象；亮屏 / 用手机上保存的凭据解锁。 |
| GET /calls | 当前通话状态。 |
| POST /calls/dial | `number`，可选 `sim_id`、`task`（通话任务说明）。 |
| POST /calls/answer、/calls/hangup | `call_id`。 |
| POST /calls/takeover | 空对象；机主接管当前通话。 |
| GET /miniapps、/miniapps/authoring | 小应用列表 / 编写说明。 |
| POST /miniapps/open、/query、/run、/save、/import | 小应用的查看、查询、动作、保存和导入。 |
| POST /uploads | Send `name` and byte count `size` to obtain a single-use `upload_id`. |
| POST /uploads/ID | Send the next `offset` and Base64 `data` (up to 128 KiB raw). The phone acknowledges `next_offset`. |
| POST /uploads/ID/discard | An empty object discards a pending upload. Unused IDs expire after 30 idle minutes. |
| POST /tasks | A goal, optional conversation, request_id and an ordered attachments array of upload IDs. With a request ID, the returned task_id equals that ID. |
| GET /tasks/ID/files/FILE_ID?offset=N | 返回本轮输出文件自该字节偏移起的一块数据，响应含 `offset`、Base64 的 `data`、文件总字节数 `size` 和下一块的 `next_offset`（读完为 null）。 |
| GET /tasks?limit=10 | 最近远程任务;limit 范围 1–50。还有更早的任务时返回 `next_before`，作为下一页的 `before` 参数。 |
| GET /tasks/ID | Current task state. |
| GET /tasks/ID/export | 这一轮的脱敏运行记录，一个 JSON 对象。加 `?events=jsonl` 并在 Accept 里带 `application/x-ndjson` 时改为 NDJSON。只接受 `events` 和 `offset`。带 `offset=N` 时改为分块：返回该字节偏移起最多 512 KiB 的 Base64 `data`、整份字节数 `size`、`next_offset`（读完为 null）和整份的 `sha256`，按 `next_offset` 拉完拼接；`sha256` 前后不一致说明记录变了，从 0 重来。发现响应含 `run_export_chunks` 时可用。 |
| POST /tasks/ID/wait | timeout_s 范围 1–50,默认 20;返回状态与 changed。 |
| POST /tasks/ID/answer | text; returns task_id and accepted. |
| POST /tasks/ID/steer | text; 202 with task_id, message_id and accepted. Only accepts running tasks. |
| POST /tasks/ID/cancel | Empty object; 202 when accepted, 200 for an already-terminal task; returns accepted. |

业务校验失败为 400,任务不存在为 404,当前状态不能回答为 409,任务服务拒绝启动为 503。认证、来源和限流策略与 `/mcp` 共用。任务控制接口只认电脑交来的任务。状态中有运行记录时额外返回 `"run_id"`，任务 ID 与运行 ID 各自保留。

支持历史查询的手机在发现响应中报告 `history` 能力及 `"history_enabled"` 字段（新版手机始终为 `true`，留给旧版电脑端识别）。连上的电脑都可以用以下 GET 接口读取本机对话与运行记录，手机上不用另开。旧版手机关着「查看历史记录」时会返回 `403 history_disabled`；缺失的对话、运行或请求返回 404。

| Path | Response |
| --- | --- |
| /history/conversations | `conversations` with IDs, titles and update times; `next_offset` identifies the next page. |
| /history/conversations/C | `turns` with requests, replies, `"run_id"` and `turn_index`, in conversation order within each page. `offset` counts back from the latest turn; `total` is the current turn count. |
| /history/conversations/C/runs/R | Saved `events` and Trace `rows` belonging to this conversation, with archive availability and recording state. |
| /history/conversations/C/runs/R/bodies/S | One page of a span’s redacted request and reply in `text`; `next_offset` is the next character position. |

A saved turn includes `verified` only when a review actually ran. Older records without a verdict omit the field. A turn started from a computer can include `"source_task_id"` even when cancelled in the queue before a run ID was assigned.

Only `offset` and `limit` query parameters are accepted. Pages default to 20 items, up to 50; body pages default to and allow at most 3,000 characters. A null `next_offset` ends pagination. Long conversation text and event excerpts report `text_truncated` or `truncated`. History reads do not register phone tasks in the remote control index or allow answering, steering or cancelling them.

## Development checks

```bash
./gradlew :core:test :core:cliTest :app:testDebugUnitTest :app:assembleDebug
# Python tests alone; use -PmikaPython=/path/to/python3 to select an interpreter
python3 -m unittest discover -s companions/mika/tests -v
```

Pure JVM tests cover the shared service, API/MCP interoperability, authentication, states and existing protocol regressions. `cliTest` (needs Python 3.10+; not part of `check`, run it explicitly) runs the real CLI against the Kotlin HTTP server, checking it only requests `/api/v1`, plus fake-ADB, lost-response, token-rotation, forwarding-cleanup and standalone-Skill tests. No phone or model key is required. Actual wireless disconnects, phone reboot and real agent execution need separate device acceptance; isolated tests do not establish those results.
