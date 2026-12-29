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

Open the gateway HTTPS address in a browser, enter the admin key, and tap Create pairing code. The pairing code is valid for five minutes and can be used only once. On the phone, go to "Settings → Let AI use Claire → Other connection methods → Self-hosted gateway" and tap "Use your own server (self-hosted gateway)" (if remote is currently using Tailscale, exit it first), then enter the address and pairing code; after pairing, you still need to explicitly turn on "Allow remote access". Revoke the old pairing before switching phones.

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

- MCP: on the phone's "Let AI use Claire › Other connection methods › Self-hosted gateway" page, tap "Copy MCP address" or "Copy MCP configuration" and give it to a client that supports a custom Authorization request header; the address is `https://your-domain/mcp`.
- CLI: in "Let AI use Claire › Other connection methods › Command line and Skill", copy the access token (each copy is a new token) to a private file on your computer, then run the connect command below (when remote connection is ready, the connection instructions under "Connect a new AI › Send a message" also include the gateway address). The command does not carry the token in plain text.

```sh
chmod 600 /path/to/token
claire connect --url https://mika.example.com --token-file /path/to/token
claire --url https://mika.example.com --token-file /path/to/token doctor
claire --url https://mika.example.com --token-file /path/to/token task list --limit 5
```

Every remote call must pass `--url` and `--token-file`; `claire connect` only verifies the connection and does not save remote configuration. The HTTP API through the gateway and LAN access use the same task service and behave identically; MCP through the gateway, like on the LAN, has only the three tools `mika_send`, `mika_read`, and `mika_file`, and hands messages to the conversation's front desk.

### Wake and unlock through the gateway

Remote wake and unlock let a token holder enter the lock-screen PIN/password on the phone. Requests through the gateway or Tailscale can wake the screen and unlock just like LAN and USB requests (on MCP, tell Claire "unlock the phone"; over HTTP it is `/api/v1/device`); whether the screen can actually be woken and unlocked depends only on "Wake screen and unlock" under Settings › Phone actions on the phone (on by default; Claire's own tasks, scheduled tasks, chat apps, and tasks submitted from the computer all share this one switch), and the lock-screen credentials are stored in the same row. The remote page no longer has a separate wake/unlock switch per connection method; when "Wake screen and unlock" is turned off, the call returns `disabled`.

After the access token is changed on the phone, old LAN and remote tokens become invalid immediately, with no need to sync the gateway; clients must update their configuration. Task ownership is keyed by token slot (`RemoteOwnership.NETWORK`) rather than token value, so after changing the token, the new token can still query, download, and export the original tasks; USB token changes on every boot are handled the same way (`RemoteOwnership.USB`). Unpairing only revokes the device channel and does not change the access token; after re-pairing, clients holding that token can still access. To invalidate those clients, change the token on the phone.

Web-based AIs that cannot fill in request headers (claude.ai, ChatGPT, etc.) use OAuth, with the authorization service on the phone (`RemoteOAuth`): the gateway only forwards `/.well-known/oauth-protected-resource[/mcp]`, `/.well-known/oauth-authorization-server`, and `/oauth/*`, and stores no OAuth state. Authorization code + PKCE S256 + dynamic registration; the authorization page requires the 6-digit authorization code from the "Enter only the URL, enter the authorization code on the authorization page" section under "Let AI use Claire › Connect a new AI" on the phone; it is replaced after one successful match, and 5 consecutive wrong attempts globally lock it for one minute. Access tokens last one hour, refresh tokens last 90 days and are rotated on every renewal, only digests are stored, and ownership is the same as the access token (`RemoteOwnership.NETWORK`); all are revoked when unpairing or exiting Tailscale; the authorization service address (issuer) follows whichever is currently in use: the Tailscale address or the gateway address. These paths require channel protocol `mika-relay.v3`: the gateway accepts both v3 and v2 phones, forwards authorization paths and `Accept-Language` only to v3, v2 phones continue to use MCP/CLI as usual, and the authorization page prompts to upgrade. The gateway only relaxes the CSP for the authorization page (inline styles, redirect back to the client callback after form submission). Requests with a browser Origin on `/mcp` and `/api/v1` are still rejected by the phone; the existing MCP uses stateless JSON and does not add SSE.

## Architecture and credential responsibilities

| Credential | Purpose | Where it is kept |
| --- | --- | --- |
| Phone access token | Unified CLI / MCP request authentication | Phone encrypted storage, user-configured clients |
| Device channel credential | A paired phone establishing WSS, unpairing | Phone encrypted storage, gateway digest |
| Admin key | Creating pairing codes, managing unpairing | Gateway private file, in-process digest |

`RemoteAccess.handle` handles authentication and protocol errors uniformly, then enters `RemoteEndpoints`; the local listener and the remote channel share the task service. The LAN private-address check is kept. Remote requests use a non-loopback source and do not gain USB privileges. Failure cooldown is counted separately per caller: the gateway passes the caller address it sees (an IPv4 address, or the /64 prefix of an IPv6) along with the request to the phone, and the phone counts by "gateway + caller", separately from the local listener's address. A caller that repeatedly guesses wrong only cools down itself; during cooldown even the correct token is not let through, so "guessed right" is not revealed to it. When the gateway is behind a reverse proxy all connections come from the proxy, so `-trust-proxy` must be added, making the gateway take the caller from the last X-Forwarded-For appended by the proxy (read only when the immediate peer is a loopback or private address); both Compose files have it added, and the Nginx example overrides that header with `$remote_addr`. The gateway's own admin key, pairing and forwarding rate limits are also counted by the same caller. `McpRuntime` provides the phone's unified token for the remote channel and refuses access when remote is off; pairing itself does not enable remote.

`RelayGateway` validates the HTTPS address and the pairing response and does not follow redirects. `RelayClient` whitelists GET/POST/DELETE for `/mcp`, `/api/v1` and `/api/v1/…`, keeping the query and the Authorization, Origin, X-Claire-Client and protocol headers separately; methods, parameters and task permissions for each endpoint are still checked by the phone. The gateway does not proxy arbitrary URLs or TCP.

`RelaySettings` encrypts and atomically saves the device configuration with a separate Keystore key, and its state flow contains only non-secret fields. `RelayNetwork` detects network switches, and `McpService` reuses the foreground service and its persistent notification (the notification has no close action). The app onboarding uses existing components and English, Simplified Chinese, and Traditional Chinese resources; switching onboarding does not change permissions, and the token is read only when copying.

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

Cross-language tests start a real Go gateway and call the real Python CLI and MCP through the production Kotlin tunnel and phone authentication, verifying shared tasks, unified token rotation, USB token rejection, and unpairing. Regular JVM tests do not require Go. UI tests are `RelaySectionTest` and `ConnectAiScreenTest`; the development build is isolated from the release build via `devInstall`.

`/healthz` only proves the gateway process is up, not that the phone is online. The proxy must preserve Host, WebSocket and protocol headers, override X-Forwarded-For with the caller address, use a timeout greater than 65 seconds, and disable automatic request retries. By default it does not log bodies or credentials, and the reverse proxy must do the same. Backups contain the device identity, and restoring an old backup may restore revoked devices; rotating the admin key requires replacing the private file and restarting, without changing the phone token.

HTTPS terminates at the gateway/proxy, and the gateway can technically read request headers and task contents, so a trusted gateway is required; this scheme is transparent forwarding with phone-side authentication, not end-to-end encryption from client to phone. PIN/password are still handled only on the phone. Android background restrictions, force stop, network loss and reboots affect availability; certificates, standby, network switching and first-unlock restrictions must be verified separately.

## Using Tailscale (no server)

The default method on the "Remote connection" page (the other is the self-hosted gateway above); the code is in [companions/tailscale](../../companions/tailscale/README.md). At build time, `:app:tailscaleBinary` compiles it with Go into the arm64 `libmikats.so` and puts it in the APK; Claire (`TailscaleNode`) runs it as a subprocess from nativeLibraryDir:

- The subprocess joins the user's own tailnet with tsnet, `ListenFunnel(":443")` obtains public https (the certificate is requested from Let's Encrypt on the phone), and it forwards each request as-is to Claire's ingress, which listens only on a random port on 127.0.0.1, carrying the random key given at startup and the real caller address from the Funnel side; the ingress returns 403 for any request that does not present the key.
- The ingress hands requests to the same front door as the gateway: `RemoteOAuth` → `RemoteAccess` (LAN access token or OAuth token; USB tokens are not accepted) → `RemoteEndpoints`; history and screen capabilities are the same as on the LAN, and screen wake and unlock depend only on the "Wake screen and unlock" switch. The peer address is recorded as 0.0.0.0 and the source as `relay|caller`, and cooldowns and task records are separated by caller.
- Events go over stdout as JSON lines (login / funnel / ready / error / loggedOut), and network and logout go over stdin; when stdin is closed, the subprocess exits and does not outlive Claire. Since Android 11, the subprocess cannot read network interfaces or DNS, so `TailscaleNetwork` passes them to it from the default network's LinkProperties, passes them again on network changes, and the subprocess rebinds.
- If the subprocess exits unexpectedly, it is restarted starting at a 2-second interval, up to a maximum interval of one minute; login state is in `noBackupFilesDir/tailscale` and is not included in backups. "Exit Tailscale" first has the subprocess deregister this device, then deletes the directory.
- Settings are in `settings/remote-tailscale.json`: whether to use Tailscale or the self-hosted gateway, and the switch (turned on only after tapping "Log in to Tailscale" and turned off on exit; entering the remote page does not turn it on automatically).
- The third-party license texts are generated by `companions/tailscale/notices.py` from the compiled program into `assets/licenses/Tailscale.txt`; rerun it after changing `go.mod`.
