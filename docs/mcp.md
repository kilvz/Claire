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

- There is a permanent message "Computer connection is open" in the notification bar; Mika remains open even after retreating to the background. On the mobile phone, Settings › Advanced › Connect to Computer will first display "Waiting for computer connection" at the top, and only after receiving the request will display "Computer request received" and the time.
- After **unplugging and unplugging the data cable** (or restarting adb on the computer), run `adb forward tcp:8765 tcp:8765` again. The token remains unchanged.
- If you run the command in step 1 when it is already enabled, the token will remain unchanged and the configured client can still be used.
- **Automatically shut down after restarting the phone**, you need to run the command in step 1 again; at this time, the token will be replaced with a new one, and the token in the client configuration must also be replaced.

To turn it off (any of these; the old token stops working at once and the connection info file is deleted; the next time you turn it on you get a new token):

```
adb shell sh /sdcard/Android/data/com.kilv.claire/files/connect-computer.sh off
```

Or turn off "Connect via USB" in your phone's Settings › Advanced › Connect to computer › Advanced settings, or click "Turn off" on the notification (if Wi-Fi is on, turn it off as well).

What the script does can also be done with plain commands (after turning it on, the connection info file takes a second or two to appear):

```
adb shell am start-foreground-service -n com.kilv.claire/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_ON
adb shell cat /sdcard/Android/data/com.kilv.claire/files/mcp-usb.json
adb shell am start-foreground-service -n com.kilv.claire/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_OFF
```

## Connecting over Wi-Fi or a private network

### Turning it on

1. Open Mika's Settings › Advanced › Connect to the computer, select "MCP" › "Wi-Fi/VPN", and click "Turn on network access". Network access is turned off by default, and switching boot will not be turned on automatically.
2. After opening, a message "Computer connection is open" will appear in the notification bar, indicating that Mika is monitoring in the background; "Close" on the notification can be turned off directly.
3. Select an address that the computer can access, and then click "Copy Configuration" to add it to the MCP client. The configuration includes the address and token; "View Configuration" is collapsed by default, and when expanded, only the token placeholder is displayed.
4. After the client connects or refreshes the tool, confirm that "Computer request received" and the request time appear at the top of the confirmation page.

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

Turn on "Allow remote screen lighting and unlocking" in the phone's Settings › Advanced › Connect to Computer › Advanced Settings. It is turned off by default. Clients connected through the self-hosted gateway must also turn on "Allow wake-up and unlocking via gateway" on the remote page (off by default), otherwise these three tools will not be visible. A lock screen without a password does not require filling in credentials; the PIN or password must be entered twice and saved in the "Lock Screen Credentials" on this page, and the computer cannot set or read it.

| Tool | Arguments | Purpose |
| --- | --- | --- |
| `mika_device_state` | None | Read screen, keyguard, helper and local permission state. |
| `mika_wake_device` | None | Wake the main screen without authenticating. |
| `mika_unlock_device` | None | Wake and dismiss a swipe lock, or authenticate with the credential saved on the phone. |

Call `mika_unlock_device` before starting a task. Proceed when `status` is `unlocked` and `device.ready` is true. Existing tasks waiting for unlock resume automatically after Android confirms it. An `awake` result only means the screen is on.

PINs must have 4–16 digits. Passwords support 4–64 printable ASCII characters. Pattern locks, SIM PINs and unrecognized vendor credential screens are not entered (`unsupported_keyguard`). Entering a PIN or password requires Android 13 or later: keys are delivered only to the system lock screen, and Android rejects them if another window (an app shown over the lock screen, an incoming call) has focus, so the credential cannot reach another app. On Android 12 only swipe/no-credential locks can be dismissed. Phone control and accessibility must be available; some phones also need a separate developer option that allows input injection over USB debugging.

## Mini application

Small applications on mobile phones (small programs with their own databases, such as accounting books and pick-up code pads) can also read, write and modify from the computer.

| Tools | Parameters | What to do |
| --- | --- | --- |
| `mika_miniapp_list` | None | List the small applications on the mobile phone: number, name, purpose, number of rows in each table, and last use time. `imported=true` means it was written by someone else. |
| `mika_miniapp_query` | Choose one of `id`, `action` or `sql`, `params` (optional) | Read the data of the small application: execute the query action it declares, or run a read-only SELECT on its table. |
| `mika_miniapp_run` | `id`, `action`, `params` (optional) | Execute an action declared by the mini application, such as keeping an account. The write is recorded as coming from a computer, returns a revocation number, and can be undone on a mobile phone. Actions intended for Mika will be rejected here and `mika_run_task` will be used instead. |
| `mika_miniapp_authoring` | None | How to write small applications: lists, tables and actions, interface components, incremental modifications and complete examples. Read before creating or modifying. |
| `mika_miniapp_open` | `id`, `file` (optional) | Without `file`, return the overview of the applet (current version, table, action, file); with `file`, return the full text of that file. |
| `mika_miniapp_save` | `note` (required), `id`, `baseVersion`, `manifest` / `manifestPatch`, `files`, `confirmDestructive` | Create a new small application, or save a new version of the existing one (can be rolled back on the phone). The check is the same as when saving on the mobile phone. If it fails, nothing will be saved, and the areas to be changed will be listed. The entire request does not exceed 256 KB. |
| `mika_miniapp_import` | `package` | Install the `.mikaapp` installation package (base64 encoding) on the computer into a new small application, and follow the same path as the import on the mobile phone; the data source is closed after installation. The entire request does not exceed 256 KB. |

## Phone

These tools will be listed when connected via USB or Wi-Fi/private network; when connected via a self-hosted gateway, you need to open the "Allow wake and unlock via gateway" on the remote page to be listed. Both making and receiving calls use the "AI call answering" on the mobile phone. Whether it can be used depends on the settings on the mobile phone. The computer cannot turn on this function and cannot set its credentials.

| Tools | Parameters | What to do |
| --- | --- | --- |
| `mika_call_state` | None | Read call status, `"call_id"` currently calling, available SIM cards, and AI call readiness. API Key is not returned. |
| `mika_call_dial` | `number` (required), `"sim_id"`, `task` (optional) | Use AI call to call a number; `task` Write what to accomplish with this call. Carrier and Volcano Engine charges may apply. Emergency numbers and USSD/MMI codes are not dialed. Successful submission does not mean that the call has been connected. Use `mika_call_state` to follow up. |
| `mika_call_answer` | `"call_id"` | Use the AI assistant on your phone to answer the ringing call. |
| `mika_call_hangup` | `"call_id"` | Hang up this call. |
| `mika_call_takeover` | None | Stop the AI sound and return the ongoing call to the person on the phone without hanging up. |

## Security

- **Close by default**, monitor only after turning it on; stop immediately after turning it off.
- **USB mode only monitors on this machine (127.0.0.1)**. Wi-Fi and other networks cannot be connected. The computer forwards it through the adb port. Other apps on the phone can also connect to the local port, so a token is still required, and the USB token only recognizes connections from the local computer.
- **Only the computer can open the USB mode and get its token**: Mika's service only accepts callers with `INTERACT_ACROSS_USERS_FULL` permissions, which are available in adb shell and cannot be obtained by ordinary apps (this permission cannot be granted to other apps using adb). The token is written in Mika's external file directory (`/sdcard/Android/data/com.wangzan101.mika/files/mcp-usb.json`). Since Android 11, other apps cannot read this directory, only Mika and adb shell can read it.
- **Every request comes with a token**. The token is a 32-byte random number that is compared in constant time; if the same address is incorrect five times within a minute, it will be blocked for one minute.
- **Do not accept requests from browsers**: Request headers with `Origin` will be rejected. Web pages cannot access this port through your browser.
- **Only accept private networks**: Both ends must be LAN, private VPN network or the address of this machine. The connection from the public network address will be disconnected on the spot.
- **Can actually make phone calls and install things**: `mika_call_dial` will actually make calls, which may incur charges; `mika_miniapp_import` will package the installation from the computer to the mobile phone, `mika_miniapp_save` and `mika_miniapp_run` will modify the small application and its data.
- **Spending money and confirmation can only be done on the mobile phone**: Among the tasks assigned by the computer, payment and operations that require your consent will never be executed, regardless of whether the "autonomous mode" is turned on or not; the step that is left to you to handle can only be processed on the mobile phone. `mika_answer` can only answer questions, not these.
- **Only touch tasks passed over by the computer**: The computer cannot stop the tasks you initiated on your mobile phone; the conversation numbers opened by the computer have a fixed prefix and cannot connect to the conversations on your mobile phone. running records saved on the phone (not provided by MCP tools and self-hosted gateways).
- The record of each run indicates that it was initiated by the computer (MCP).
- The transmission is plain text HTTP, which is only suitable for use in networks you trust. Do not send the token to others. If you suspect it is leaked, just "change it".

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
