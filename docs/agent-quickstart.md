# Agent quick path

For AI agents on a computer: follow these fixed steps to install Claire and connect the phone, without weighing options. Full details: [Install](computer-install.md) and [CLI](cli.md).

## 1. Resolve the latest release tag

```sh
curl -s https://api.github.com/repos/kilvz/Claire/releases/latest   # read tag_name
```

```powershell
(Invoke-RestMethod https://api.github.com/repos/kilvz/Claire/releases/latest).tag_name
```

Below, `<tag>` is that value (e.g. `v2.9.0`) and `<ver>` is the version without the `v` (e.g. `2.9.0`).

## 2. Choose Skill, CLI, or MCP

- You are an MCP client (can add MCP servers): **use MCP by default**; skip steps 1, 3 and 4 and follow "5. Connect via MCP" below. Through MCP you talk to Claire the way a user does, in the same conversation and with the same capabilities as the user using Claire on the phone.
- Cannot add MCP but supports Skill: install the Skill; it ships with the CLI script.
- Neither works but you can run commands: install the CLI: `pipx install 'git+https://github.com/kilvz/Claire.git@<tag>#subdirectory=companions/mika'`.

## 3. Install the Skill

`<skills-directory>` is your agent's skills directory, as given in that agent's own documentation; the Skill goes into a `claire` folder inside it.

POSIX:

```sh
curl -L -o claire.zip https://github.com/kilvz/Claire/archive/refs/tags/<tag>.zip
unzip -q claire.zip -d claire-src
mkdir -p <skills-directory> && cp -R claire-src/Claire-<ver>/companions/mika <skills-directory>/claire
python3 <skills-directory>/claire/scripts/mika_cli.py --version
```

Windows PowerShell:

```powershell
Invoke-WebRequest https://github.com/kilvz/Claire/archive/refs/tags/<tag>.zip -OutFile claire.zip
Expand-Archive claire.zip -DestinationPath claire-src
New-Item -ItemType Directory -Force "<Skill Directory>" | Out-Null
Copy-Item -Recurse claire-src\Claire-<ver>\companions\mika "<skill directory>\claire"
py -3 "<skill directory>\claire\scripts\mika_cli.py" --version
```

Interpreter: `py -3` on Windows, `python3` elsewhere. With only the Skill, `claire` below means `python3 <skills-directory>/claire/scripts/mika_cli.py` (`py -3 ...` on Windows).

## 4. Connect

When the connection instructions the user sent include a remote address and an access token, use them to connect to that phone instead of USB (the phone plugged into the computer may be a different one): save the token to a private token file; the CLI uses the remote address plus `--token-file`, and MCP uses the remote address plus `/mcp`. When there is no remote address: if the phone is connected to this computer with a data cable (it shows up in `adb devices`), use USB; if no cable is plugged in, use Wi-Fi / private VPN. The agent cannot see the phone: when unsure, ask the user once instead of guessing.

1. USB: use authorized ADB.
   ```sh
   claire devices --json
   claire connect --device SERIAL --json
   ```
   With more than one phone online, ask the user which one and keep using it.
2. Wi-Fi / private VPN: use the HTTP address the user gave; if the connection instructions include a token, first save it to a private token file and then use that file (the token is only read from the file and its contents are never displayed):
   ```sh
   claire --url http://PHONE:8765 --token-file /path/to/token doctor --json
   ```

State `unauthorized`: ask the user to allow USB debugging on the phone. `offline`: ask them to replug the cable. Connection information unreadable (`connection_info`): ask them to unlock the phone and open Claire once, then run `connect` again.

## 5. Connect via MCP

Add Claire as your MCP server (Streamable HTTP, also called the "HTTP" type). For full instructions see [Computer connection (MCP)](mcp.md).

1. USB (when you can run commands):
   ```sh
   adb shell sh /sdcard/Android/data/com.kilv.claire/files/connect-computer.sh
   adb forward tcp:8765 tcp:8765
   ```
   The JSON printed by the first command contains `url` (`http://127.0.0.1:8765/mcp`) and the token; use the port shown on the phone as the authoritative one.
2. Wi-Fi / private VPN: ask the user to turn on "Connect over Wi-Fi" in the phone's Settings › Let AI use Claire › Other connection methods, copy the address listed below, then copy the "Header value" (`Bearer ` followed by the token) from "Enter address and token" under "Connect a new AI" on the Let AI use Claire page, and fill it into the MCP settings themselves following the [MCP instructions](mcp.md) (address plus `/mcp`, header `Authorization: Bearer <token>`). If the connection instructions the user sent already include the token and address, use them directly without asking the user again.
3. Config format:
   ```json
   { "mcpServers": { "claire": { "type": "http", "url": "<url>", "headers": { "Authorization": "Bearer <token>" } } } }
   ```
   Just write the token into the config file; do not display it in the conversation. Once added, list the tools; if you see `mika_send`, `mika_read` and `mika_file`, you are connected.
4. Usage: when the user wants Claire to do something, use `mika_send` to hand the user's exact words to Claire, and show Claire's reply to the user verbatim; follow work in progress with `mika_read` using the returned `cursor` until it is done. The connection step itself does not require sending a message.

## Export a run record

If a task is stuck or the result looks wrong, pull the redacted record (the same events as the phone's process view, without screenshot files) and line it up with `task status`:

```sh
claire task export TASK_OR_RUN_ID --json
```

The header states `task_id`, `conversation_id` and run_id. `partial: true` means it is still in progress. An unknown id is an explicit error, not an empty record.

## Notes

- Do not submit phone tasks; never print or echo the token.
- A successful `connect` / `doctor` only proves connectivity, not that a task will succeed.
