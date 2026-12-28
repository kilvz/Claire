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

## 2. 选 Skill、CLI 还是 MCP

- 你是 MCP 客户端（能加 MCP 服务器）：**默认用 MCP**，跳过第 1、3、4 步，按下面「5. 用 MCP 连接」。经 MCP 你像用户一样跟 Mika 说话，和用户在手机上用 Mika 是同一段对话、同样的能力。
- 加不了 MCP、但支持 Skill：装 Skill，它自带 CLI 脚本。
- 两样都不行、但能执行命令：装 CLI：`pipx install 'git+https://github.com/wangzan101/Mika.git@<tag>#subdirectory=companions/mika'`。

## 3. Install the Skill

`<skills-directory>` is your agent's skills directory, as given in that agent's own documentation; the Skill goes into a `mika` folder inside it.

POSIX:

```sh
curl -L -o claire.zip https://github.com/kilvz/Claire/archive/refs/tags/<tag>.zip
unzip -q claire.zip -d claire-src
mkdir -p <skills-directory> && cp -R claire-src/Claire-<ver>/companions/mika <skills-directory>/mika
python3 <skills-directory>/mika/scripts/mika_cli.py --version
```

Windows PowerShell:

```powershell
Invoke-WebRequest https://github.com/wangzan101/Mika/archive/refs/tags/<tag>.zip -OutFile mika.zip
Expand-Archive mika.zip -DestinationPath mika-src
New-Item -ItemType Directory -Force "<Skill Directory>" | Out-Null
Copy-Item -Recurse mika-src\Mika-<ver>\companions\mika "<skill directory>\mika"
py -3 "<skill directory>\mika\scripts\mika_cli.py" --version
```

Interpreter: `py -3` on Windows, `python3` elsewhere. With only the Skill, `mika` below means `python3 <skills-directory>/mika/scripts/mika_cli.py` (`py -3 ...` on Windows).

## 4. Connect

用户发来的连接说明里写了远程地址和访问令牌时，就用它连那台手机，不走 USB（电脑上插着的可能是另一台）：令牌存成私有令牌文件，CLI 用远程地址加 `--token-file`，MCP 用远程地址加 `/mcp`。没有远程地址时：手机用数据线连着这台电脑（`adb devices` 里有它）就走 USB；没插线时走 Wi-Fi / 私有 VPN。Agent 看不到手机：拿不准时问用户一次，不要猜。

1. USB: use authorized ADB.
   ```sh
   mika devices --json
   mika connect --device SERIAL --json
   ```
   With more than one phone online, ask the user which one and keep using it.
2. Wi-Fi / 私有 VPN：用用户给的 HTTP 地址；连接说明里带了令牌就先存成私有令牌文件，再用这个文件（令牌只从文件读，不显示内容）：
   ```sh
   mika --url http://PHONE:8765 --token-file /path/to/token doctor --json
   ```

State `unauthorized`: ask the user to allow USB debugging on the phone. `offline`: ask them to replug the cable. Connection information unreadable (`connection_info`): ask them to unlock the phone and open Claire once, then run `connect` again.

## 5. 用 MCP 连接

把 Mika 加成你的 MCP 服务器（Streamable HTTP，也叫「HTTP」类型）。完整说明见[电脑连接（MCP）](mcp.md)。

1. USB（能执行命令时）：
   ```sh
   adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/connect-computer.sh
   adb forward tcp:8765 tcp:8765
   ```
   第一条打印的 JSON 里有 `url`（`http://127.0.0.1:8765/mcp`）和令牌；以手机上显示的端口为准。
2. Wi-Fi / 私有 VPN：请用户在手机 设置 › 让 AI 用 Mika › 其他连接方式 打开「经 Wi-Fi 连接」，复制下面列出的地址，再在 让 AI 用 Mika 页「接一个新的 AI」的「填地址和令牌」里复制「请求头的值」（`Bearer ` 后面是令牌），自己按 [MCP 说明](mcp.md) 填进 MCP 设置（地址加 `/mcp`，请求头 `Authorization: Bearer <令牌>`）。用户发来的连接说明里已经带了令牌和地址时，直接用它填，不用再找用户要。
3. 配置写法：
   ```json
   { "mcpServers": { "mika": { "type": "http", "url": "<url>", "headers": { "Authorization": "Bearer <令牌>" } } } }
   ```
   令牌写进配置文件即可，不要在对话里显示。加好后列出工具，看到 `mika_send`、`mika_read`、`mika_file` 就算连上。
4. 用法：用户要 Mika 做事时，用 `mika_send` 把用户的原话交给 Mika，把 Mika 的回话原样给用户看；在办的事用 `mika_read` 带上返回的 `cursor` 跟着，直到做完。连上这一步本身不用发消息。

## Export a run record

If a task is stuck or the result looks wrong, pull the redacted record (the same events as the phone's process view, without screenshot files) and line it up with `task status`:

```sh
mika task export TASK_OR_RUN_ID --json
```

The header states `task_id`, `conversation_id` and run_id. `partial: true` means it is still in progress. An unknown id is an explicit error, not an empty record.

## Notes

- Do not submit phone tasks; never print or echo the token.
- A successful `connect` / `doctor` only proves connectivity, not that a task will succeed.
