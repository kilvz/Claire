# Computer access (MCP): letting AI on your computer and on the web talk to Claire

> Using Claire from a computer? Start with [Use Claire from a computer](computer.md): how to choose between CLI + Skill and MCP, and how to connect. For terminal or Skill-based use, see [CLI and Skill](cli.md).

With "Computer access" on, Claire is an MCP server: an AI tool on your computer that speaks MCP (an MCP client) can hand Claire a job, and Claire does it on the phone its own way (operating apps, using the built-in browser, working with files), then hands back the result. The computer says what to get done; Claire on the phone decides how.

After you turn on Computer access in "Let AI use Claire", Claire is an MCP server: an AI on your computer or on the web (an MCP client) can talk to Claire like you do and hand it your exact words; Claire does the work on the phone in its own way (operating apps, using the built-in browser, handling files), and the AI can see the process and the result, reported back to you verbatim. How it's done is decided by Claire on the phone.

All of this is on the "Let AI use Claire" page on the phone: the top row of the sidebar, and the same row is also in Settings.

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

- A persistent "Claire is running" notification stays in the notification bar; it stays on even when Claire goes to the background. When remote connection is off, the card at the top of Settings › Let AI use Claire on the phone says "Only reachable nearby".
- After **unplugging and unplugging the data cable** (or restarting adb on the computer), run `adb forward tcp:8765 tcp:8765` again. The token remains unchanged.
- If you run the command in step 1 when it is already enabled, the token will remain unchanged and the configured client can still be used.
- **Automatically shut down after restarting the phone**, you need to run the command in step 1 again; at this time, the token will be replaced with a new one, and the token in the client configuration must also be replaced.

To turn it off (any of these; the old token stops working at once and the connection info file is deleted; the next time you turn it on you get a new token):

```
adb shell sh /sdcard/Android/data/com.kilv.claire/files/connect-computer.sh off
```

Or turn off "Connect over USB" on the phone under Settings › Let AI use Claire › Other connection methods.

What the script does can also be done with plain commands (after turning it on, the connection info file takes a second or two to appear):

```
adb shell am start-foreground-service -n com.kilv.claire/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_ON
adb shell cat /sdcard/Android/data/com.kilv.claire/files/mcp-usb.json
adb shell am start-foreground-service -n com.kilv.claire/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_OFF
```

## Connecting over Wi-Fi or a private network

### Turning it on

1. Open Claire's Settings › Let AI use Claire › Other connection methods, and under "Computer nearby" turn on "Connect over Wi-Fi". Network access is off by default.
2. Once it's on, a persistent "Claire is running" notification appears in the notification bar, meaning Claire is listening in the background; to turn it off, go back to the switch in the previous step and turn it off.
3. Once it's on, "Connect over Wi-Fi" lists the phone's addresses below (such as `http://192.168.1.5:8765`); tap the one the computer can reach to copy it. Then go back to the Let AI use Claire page and, under "Connect a new AI" › "Enter address and token", copy the "header value" (or copy the whole "MCP configuration" block directly). Add it in the MCP client: append `/mcp` to the address, with the header `Authorization: Bearer <token>`, for example

   ```json
   {"mcpServers": {"claire": {"url": "http://192.168.1.5:8765/mcp", "headers": {"Authorization": "Bearer <token>"}}}}
   ```
4. Connect or refresh tools in the client; if Claire's tools are listed, you're connected.

Connecting other AIs is all under "Connect a new AI" on the Let AI use Claire page. A paragraph at the top of the page lists the AIs you can connect, and below it you choose one of three ways to connect (the blocks are separated by "or", not three steps); choose according to what that AI asks you to fill in, and each item has a "Copy" button on its right: **Enter address and token** — for an AI whose MCP settings can take a URL and headers, or can paste a JSON block (WorkBuddy, Doubao Work, Cursor, and the config files for Claude Code and Codex): copy the server URL, the header name `Authorization`, and the header value `Bearer <token>` respectively; choose HTTP as the transport type; if it wants a whole block pasted, copy the "MCP configuration (JSON)" below the divider line; **Enter only the URL, enter the authorization code on the authorization page** — for web AIs that have only a URL field and can't take headers (claude.ai, Claude Desktop, Today): copy the URL and enter the authorization code on the authorization page, see "Web AI" below; **Send a message and let it connect itself** — for Agents that configure things themselves (Manus, Claude Code, Codex): copy the connection instructions and send them to it, and it chooses Skill, CLI or MCP itself and connects. The instructions carry the access token (when remote is ready they also state the public address for connecting to this phone, without a data cable), so you don't need to give the token separately; only send it to your own AI. The authorization-code option requires turning on remote connection first (when it's off, that block only has "Go turn it on"); entering address and token works once remote connection or "Connect over Wi-Fi" is on. Every time you copy the connection instructions, the header value, the MCP configuration or the command-line access token, what comes out is a new token, one per AI; a copied token that nobody uses expires after 7 days. Once remote is ready, the top of the Let AI use Claire page has only one row, "Remote connection · Ready", followed by "Connect a new AI" and "Conversations with Claire", and below that "Connected AIs" lists all connected AIs together (connected by authorization code, by token, or over a data cable), with a small tag after the name saying whether it's via remote, Wi-Fi or USB, and below it when it was last used. Tap one to see how it connected and the conversations it handed over; at the bottom is "Remove": its token or authorization is invalidated on the spot, and the conversations it handed over are kept. A data-cable connection drops when you unplug the cable and isn't removed here. The shared access token from earlier versions still works, and AIs connected with it are listed too; removing one of them replaces this shared token and disconnects all of those using it together (the page says so first). "Other connection methods" contains the switches for USB and Wi-Fi, plus "Self-hosted gateway" and "Command line and Skill"; the "Command line and Skill" page has the access token and "Installation and command docs" (opens the [command line instructions](cli.md)). When using the CLI, the network method uses the HTTP root address and a token file (`mika connect --url http://address:8765 --token-file …`), and no MCP configuration is needed. If you don't want to see the persistent notification, long-press it and turn off this category of notifications in the system; computer access keeps working as usual.

The token is stored encrypted on the phone, just like a provider's API Key. Turn the switch off and the port closes (if the USB one is still on, only the local listener remains). When the default port 8765 is taken by another service on the phone, the page says "Failed to start: …"; tap "Change port" to pick another one (1024–65535), which takes effect immediately; `connect` and `adb forward` on the computer both use the port shown on the phone.

### Connecting from a computer

- **Same Wi-Fi**: use the Wi-Fi address from the list (usually `192.168.*.*` or `10.*.*.*`).
- **Private VPN network**: once the phone and the computer are in the same network, use that network's address from the list (these networks often use the `100.64.*.*` to `100.127.*.*` range).
- When the phone is on mobile data, or the other side has a public address, Claire refuses the connection.

In your MCP client, add a server of type "HTTP" (also called Streamable HTTP), enter the address, and add the header `Authorization: Bearer <token>`. Each client words its config file a little differently; most look like this:

```json
{
  "mcpServers": {
    "claire": {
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

## Remote connection

Remote connection is turned on from the card at the top of Settings › Let AI use Claire, and the card shows its current status. By default it **uses Tailscale** (no server needed); to switch to a **self-hosted gateway**, go to "Other connection methods › Self-hosted gateway" and tap "Use your own server (self-hosted gateway)" (if Tailscale is on, you must exit Tailscale first before you can tap it); before the gateway is paired, tap "Switch to Tailscale" to switch back. Both are authenticated by the phone: every request needs an access token or a web AI's authorization, and they share one access token with the Wi-Fi connection.

### Using Tailscale (no server needed)

Claire runs a Tailscale node inside the phone and uses your own free Tailscale account to get a public https address (`https://mika.<your-tailnet-name>.ts.net`), which claude.ai, ChatGPT and computers anywhere can connect to. It doesn't turn on automatically; it starts only when you tap:

1. On the top card, tap "Log in to Tailscale", then tap "Go to login", and log in or sign up for Tailscale in the browser (you can use a GitHub, Google, or Microsoft account).
2. When the card says "One more step", tap "Go enable", and on the page that opens tap "Enable Funnel" (this turns on both the HTTPS certificate and public access at once, only once).
3. When the card changes to "Ready · connect from anywhere", below it is the MCP address (`https://….ts.net/mcp`); tap "Copy". Connecting an AI is all under "Connect a new AI": if it accepts request headers or configuration, use "Enter address and token"; for claude.ai, Claude Desktop, and Today use "Enter URL only, enter authorization code on the authorization page", see "Web AI" below; Manus, Claude Code, and Codex can also use "Send a message and let it connect itself" — when remote is ready, the instructions already include the phone's public address.

Encryption is only terminated on the phone, so Tailscale's relay servers cannot see the content; before it is ready for the first time, the phone has to request a certificate, which takes about half a minute. This address is public (certificate records are visible), so there will be scanning requests; anything without a token or authorization is rejected. Tap the ready card to open the "Remote connection" page; "Exit Tailscale" there makes this phone leave your Tailscale network, turns off remote connection, and revokes authorization for web AIs. Only arm64 phones have this feature; other phones only have the self-hosted gateway.

### Self-hosted gateway

Public remote connection can also use a self-hosted gateway: under "Other connection methods › Self-hosted gateway", switch to the self-hosted gateway, pair it, then turn on "Allow remote access", and use "Copy MCP address" and "Copy MCP configuration" to give the HTTPS configuration to clients that support the Authorization request header. The phone connects outbound, so the same Wi-Fi or VPN is not required. CLI / Skill connects with `mika connect --url <gateway address> --token-file <token file>`, sharing the phone's LAN access token and authenticated by the phone; the gateway does not manage access tokens. The first version is single-user, single-device; see [Self-hosted remote CLI / MCP](dev/remote-mcp.md) for deployment. The gateway terminates HTTPS and can read forwarded content, so use a trusted gateway.

### Web AI (claude.ai, Claude Desktop, Today, etc.)

These AIs run on someone else's servers, cannot have request headers set in their configuration, and only support authorization login (OAuth). Once remote access is ready (Tailscale has an address, or the gateway is configured and "Allow remote access" is turned on):

1. On the phone, under Settings › Let AI use Claire › Connect a new AI, in "Enter URL only, enter authorization code on the authorization page", copy the URL (`https://….ts.net/mcp` or `https://your-domain/mcp`); the authorization code is below it.
2. In the AI's "Add connector" (the name varies by product), paste this address and tap connect.
3. The authorization page that pops up is served by Claire on the phone (forwarded via Tailscale or the gateway). Check the site it will redirect back to after authorization, enter the 6-digit authorization code shown on the phone, and tap "Allow".

The authorization code changes after one use, and you can also tap "Change one"; 5 wrong attempts globally lock it for one minute first. Authorized AIs are listed together with other AIs under "Connected AIs"; tap in to "Remove" one individually, and they are also revoked when you unpair the gateway or exit Tailscale. The token obtained has the same permissions as the access token (the same conversations, and the same access to the phone's "Screen on and unlock" switch), except it changes every hour and can be revoked separately. Requires both the phone and the gateway to be this version or newer; older gateways still forward MCP as usual, but web AIs cannot connect.

## Tools

Once connected, the computer or web AI has only three tools. They talk to Claire just like you do: your exact words are handed to Claire, and Claire itself decides whether to answer directly, start doing something on the phone, or continue handling something already in progress. Other AIs and you typing in Claire go through the same path and see the same conversation.

| Tools | Parameters | What to do |
| --- | --- | --- |
| `mika_send` | `text` (required, your exact words), `conversation`, `new`, `attachments` (optional) | Hand one message to Claire and wait until Claire finishes replying to it before returning (usually a few seconds; if it takes long, it first returns `replying: true`). Returns the new content in this conversation and the cursor `cursor`. Answering Claire's question, adding a requirement, or telling it to stop are all done by sending another message. Without `conversation`, it continues this AI's most recent conversation; if you said to start a new conversation, it passes `new: true`. `attachments` are the upload IDs returned after `mika_file` finishes uploading; a message with attachments starts work directly just like in Claire. |
| `mika_read` | `conversation`, `cursor` (optional) | See new content after `cursor`: what Claire said, every step of the work in progress, questions waiting for your answer, results, and files. Returns immediately when Claire speaks, needs you to answer or handle something, or finishes; ordinary progress is not returned separately but delivered with the next call, without missing a step. Without `conversation`, it lists recent conversations, including ones you started on the phone. |
| `mika_file` | Upload: first `name`, `size`, then `upload_id`, `offset`, `data` (Base64, at most 128 KiB per chunk); to discard use `upload_id`, `discard: true`; fetch: `conversation`, `file_id`, `offset` | Send files from the computer to Claire (at most 9 files per call, 200 MiB total), or fetch files from the conversation. Images are returned directly as images, so the AI can see them and show them to you; other files are read in Base64 chunks. |

The returned text is what this conversation looks like right now, one item per line: who said what (things said via another AI are marked "via …"), what Claire said, dispatched tasks, attached files (each with a `file_id`), and finally the work in progress under "In progress": status, every step taken, and what it is waiting for (the original question and options). Long results are in the document Claire hands you; the reply contains the conclusions and key points.

- **How long to wait**: determined by the phone; the AI does not fill it in. The phone waits at most 20 seconds per call; each AI has a different limit for how long it waits on a call, so the phone records how long each AI actually waits before giving up, and afterwards waits only three quarters of that. When `mika_send` has not finished replying by the deadline, it returns `replying: true`; use `mika_read` to keep fetching, with nothing lost or duplicated. Even if a call is cut off on the AI side, Claire keeps working as usual, and the next read continues from the cursor.
- **Which conversation to continue**: if `conversation` is given, continue that one; if not, continue the one this AI most recently spoke in, no matter how long ago. If that conversation was deleted on the phone, a new one is started, and the `note` in the return explains this.
- **Continue on the phone**: a conversation started by another AI is just an ordinary conversation; open it on the phone and keep talking — it is the same conversation and the same task; its next `mika_read` will see what you said on the phone.
- **What it can do is the same as on the phone**: an authorized AI is you; tasks handed to Claire are the same as typing on the phone, including creating scheduled tasks, reading folders you authorized, generating images and audio/video, and operating apps on the phone. Payments, confirmations, and steps handed to you to do yourself can still only be done on the phone.
- **Notifications**: while the AI is following along with `mika_read`, it tells you when the work is done and no separate notification is sent on the phone; when it is not following, notifications are sent as usual. Anything that needs you to confirm or take over on the phone is always notified.
- **On error**: returns a sentence that can be passed to you verbatim, such as "Claire hasn't set up a model yet; please open Claire settings on the phone".

When connected, Claire tells the other side what it can do on the phone (the same capability list Claire itself sees), and asks it to show Claire's words to you verbatim, especially questions, options, and the step that needs you to do something on the phone.

Screen on and unlock, making calls, mini apps, and so on are also done by talking directly to Claire, for example "unlock the phone", "call 138… and ask about business hours", or "add a 30 yuan lunch entry in the ledger". Screen on and unlock follows the "Screen on and unlock" switch in the phone's Settings › Phone actions (on by default), and Claire's own tasks, scheduled tasks, and chat apps share this one switch.

## Security

- **Close by default**, monitor only after turning it on; stop immediately after turning it off.
- **USB mode only monitors on this machine (127.0.0.1)**. Wi-Fi and other networks cannot be connected. The computer forwards it through the adb port. Other apps on the phone can also connect to the local port, so a token is still required, and the USB token only recognizes connections from the local computer.
- **Only the computer can open the USB mode and get its token**: Claire's service only accepts callers with `INTERACT_ACROSS_USERS_FULL` permissions, which are available in adb shell and cannot be obtained by ordinary apps (this permission cannot be granted to other apps using adb). The token is written in Claire's external file directory (`/sdcard/Android/data/com.wangzan101.mika/files/mcp-usb.json`). Since Android 11, other apps cannot read this directory, only Claire and adb shell can read it.
- **Every request comes with a token**. The token is a 32-byte random number that is compared in constant time; if the same address is incorrect five times within a minute, it will be blocked for one minute.
- **Do not accept requests from browsers**: Request headers with `Origin` will be rejected. Web pages cannot access this port through your browser.
- **Only accept private networks**: Both ends must be LAN, private VPN network or the address of this machine. The connection from the public network address will be disconnected on the spot.
- **Whoever is connected is you**: an AI holding the token or authorized can do the same things as you on the phone and can see and continue conversations you started on the phone, so do not give the token to anyone else, and only tap "Allow" on the authorization page for your own AI.
- **Spending money and confirmations only on the phone**: payments, operations that need your consent, and steps handed to you to handle yourself can only be done on the phone; another AI cannot answer for you.
- Things said via another AI are marked in the conversation with where they came from ("via Claude").
- Transport is plain HTTP, suitable only for networks you trust; do not send the token to others, and if you suspect a leak, remove the AI using it under "Connected AIs" and copy a new one for it.

## Security

- **No address in the list**: the phone is not connected to Wi-Fi or a private VPN network.
- **Status says "Failed to start"**: the port may be occupied by another app; turn it off and on again.
- **The USB mode script says the file does not exist**: open Claire once first, wait a few seconds, and try again; if it is still missing, the version of Claire on the phone does not include this feature yet.
- **Cannot connect over USB** (`curl` reports connection refused or disconnected): run `adb forward tcp:8765 tcp:8765` again; if the phone has restarted, first run the enable command again.
- **Port 8765 on the computer is occupied by another program** (forwarding reports `cannot bind`, or after connecting the response is not Claire's content): use a free port on the computer, for example `adb forward tcp:18765 tcp:8765`, then change the address in the configuration to `http://127.0.0.1:18765/mcp`. Nothing needs to change on the phone.
- **Returns 429**: the same address tried a wrong token too many times; wait a minute and try again. Over USB, everything on the phone connecting to the local port counts as the same address.
- **The computer cannot connect**: make sure both sides are on the same network; some Wi-Fi networks (such as guest networks) do not allow devices to access each other.
- **The task did not start** (Claire says it started, then a while later says it failed): open Claire on the phone once and try again. Android sometimes does not let background apps start working on their own; after Claire has been opened, it works.
- **Stuck waiting for unlock**: most likely the phone is locked. Unlock it on the phone, or, when "Screen on and unlock" is on in Settings › Phone actions, tell Claire "unlock the phone".
