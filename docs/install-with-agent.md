# Installing Claire with an AI agent on your computer

This document is written for **an AI agent on your computer that can run commands**. With the phone connected over USB, the agent follows the steps below and uses adb to install and set up Claire. People can follow it too: every command can be copied as is.

This guide starts with the phone APK. If the phone is already set up and you only need computer access, use the [CLI / Skill installation guide](computer-install.md) or [MCP guide](mcp.md) for your chosen entry point; do not repeat phone installation and permission setup. Step 10 below is also only for users who request computer access.

If you are the user: connect the phone to the computer with a USB cable, turn on USB debugging on the phone (in Developer options, don't change switches this document doesn't mention: some can erase the phone), and send this to the AI agent on your computer:

```
Follow https://github.com/kilvz/Claire/blob/main/docs/install-with-agent.md to install Claire on the Android phone connected over USB.
```

If you are the AI agent: read the "Rules" first. Start at step 1 when phone installation and setup are needed; for computer access only, use the entry points above.

## Rules

1. **Only install and set up Claire.** Do what this document describes and nothing else.
2. **Leave unrelated system settings alone.** Do not change the lock screen, screen timeout, display, sound, network, other developer options, or any setting this document does not mention.
3. **Never uninstall a phone app or clear its data**, including Claire itself. If uninstalling is needed, explain why and let the user decide and do it.
4. **Never handle the user's model API key.** Do not ask for it, type it, or send it over adb. The user enters it in Claire.
5. **Stop and tell the user whenever a step needs a tap on the phone.** Say what will appear on screen and which button to tap, and wait until the user says it's done. Do not use adb to simulate taps or input to confirm system security prompts for the user, including allowing USB debugging or wireless debugging on a network.
6. **Before each step, briefly tell the user what you are doing and why, in the user's language.** When a command fails, show the user the exact error, then the likely causes.
7. The commands below are written for a Unix-style shell (macOS, Linux, or WSL / Git Bash on Windows). In Windows PowerShell, rewrite them to do the same thing.

The package name is `com.kilv.claire`.

## Step 1: Check the prerequisites

### 1.1 adb

```
adb version
```

Success: it prints `Android Debug Bridge version ...`.

If adb is missing, tell the user to download "SDK Platform-Tools" from the Android developer site (there are builds for Windows, macOS and Linux), unzip it and add the folder to PATH, or install platform-tools with their system's package manager. Check again afterwards.

### 1.2 The phone is connected and authorized

```
adb devices
```

Success: **exactly one** device is listed, with state `device`.

- State is `unauthorized`: ask the user to look at the phone and tap "Allow" on the "Allow USB debugging?" prompt (ticking "Always allow from this computer" is fine), then run `adb devices` again.
- The list is empty: ask the user to check that the cable carries data (some cables only charge), that Developer options and USB debugging are on, and to set the USB mode to "File transfer", then try again. Steps 1 and 2 of the [phone control setup guide](setup-guide.md) show how to turn on USB debugging.
- More than one device: ask the user to unplug the others or tell you which one to use, then write every command as `adb -s <serial> ...`.

### 1.3 Android version

```
adb shell getprop ro.build.version.sdk
```

- On API 28 or lower (Android 9 or earlier), tell the user their system is too old to install Claire, which requires Android 10 or later. Stop the installation.
- On API 29 or 30 (Android 10 or 11), Claire can be installed for web browsing, files and chat. Tell the user that phone control requires Android 12 (API 31) or later and ask whether to continue installing.
- 31 to 33 (Android 12 and 13): tasks work, but background work may briefly take input focus away from the main screen. 34 or higher (Android 14+) is best.

### 1.4 CPU architecture

```
adb shell getprop ro.product.cpu.abi
```

- `arm64-v8a`: the Linux sandbox works.
- Anything else: Claire installs and works normally, just without the Linux sandbox (Settings shows "not supported on this device"). Let the user know and carry on.

## Step 2: Download the latest APK

Ask the GitHub API for the latest release, pick the asset named like `Claire-2.9.0.apk` (the all-architecture build), and download its `browser_download_url`:

```
URL=$(curl -fsSL https://api.github.com/repos/kilvz/Claire/releases/latest \
  | grep -o '"browser_download_url": *"[^"]*/Claire-[0-9][0-9.]*\.apk"' \
  | sed 's/.*"\(https[^"]*\)"/\1/' | head -n 1)
echo "$URL"
curl -fL -o Claire.apk "$URL"
```

Success: `$URL` looks like `https://github.com/kilvz/Claire/releases/download/v2.9.0/Claire-2.9.0.apk`, `curl` reports no error, and `Claire.apk` is in the current folder.

If jq is available, parsing the JSON with it is more robust; the idea is the same: take the entry in `assets` whose name matches `Claire-<version>.apk`.

If GitHub cannot be reached: ask the user to open [Releases](https://github.com/kilvz/Claire/releases/latest) in a browser, download the APK by hand and tell you where it was saved, then continue from step 3.

## Step 3: Install

```
adb install -r Claire.apk
```

Success: the last line is `Success`.

- Some phones show a confirmation on the phone for installs over USB. Ask the user to watch the phone and tap "Allow" or "Install" when it appears. The command waits until they do.
- On failure, show the user the exact error. Common ones:
  - `INSTALL_FAILED_UPDATE_INCOMPATIBLE`: a copy of Claire signed with a different key (for example a self-built one) is already installed. The only way to install this one is to uninstall the old one first, and **its chats and settings will be lost**. Explain this and ask whether the user wants to uninstall it themselves. Do not uninstall it for them. Once they have, run the install again.
  - `INSTALL_FAILED_VERSION_DOWNGRADE`: the Claire on the phone is newer than this APK. No install needed; go to step 4.
  - `INSTALL_FAILED_USER_RESTRICTED` or `INSTALL_FAILED_ABORTED`: the user declined on the phone, or the system blocks installs over USB. Ask the user to look in Developer options for a switch like "Install via USB" and turn it on (only some phones have it), then retry.
  - `INSTALL_FAILED_INSUFFICIENT_STORAGE`: the phone is out of space; ask the user to free some up.

## Step 4: Notification permission (Android 13 and later)

Claire uses notifications to show task progress and to ask the user to take over. Skip this step if the SDK level is below 33.

```
adb shell pm grant com.kilv.claire android.permission.POST_NOTIFICATIONS
```

Success: no output.

## Step 5: Turn on Claire's accessibility service

Only do this for phone app control on Android 12+. Skip this step if the phone runs Android 10 or 11, or if the user only needs chat, web and files. In those cases, installation can succeed with accessibility turned off.

Claire uses its accessibility service to read the screen and tap. Turn it on by writing the system setting over adb. The reason: for apps installed from outside an app store, Android often blocks turning accessibility on by hand ("Restricted setting"); writing the setting over adb does not hit that block.

Claire's accessibility service component (from `MikaAccessibilityService` in `app/src/main/AndroidManifest.xml`):

```
com.kilv.claire/com.wangzan101.mika.a11y.MikaAccessibilityService
```

Use the full form `com.kilv.claire/com.wangzan101.mika.a11y.MikaAccessibilityService`; Android does not accept the short `com.kilv.claire/.a11y.MikaAccessibilityService` form here, because the class lives in the code package `com.wangzan101.mika`.

**Do not remove other accessibility services the user already has on.** Read the current list, append Claire only if it is missing (entries are separated by colons), and write it back:

```
ME=com.kilv.claire/com.wangzan101.mika.a11y.MikaAccessibilityService
CUR=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
echo "current: $CUR"
case ":$CUR:" in
  *":$ME:"*|*":com.kilv.claire/com.wangzan101.mika.a11y.MikaAccessibilityService:"*)
    NEW="$CUR" ;;
  *)
    if [ -z "$CUR" ] || [ "$CUR" = "null" ]; then NEW="$ME"; else NEW="$CUR:$ME"; fi ;;
esac
adb shell settings put secure enabled_accessibility_services "'$NEW'"
adb shell settings put secure accessibility_enabled 1
adb shell settings get secure enabled_accessibility_services
```

Success: the last output contains Claire's component, and every service that was there before is still there.

Notes: `settings get` prints `null` for a setting that was never written; treat it as an empty list. The value is wrapped in single quotes when written back because some service names contain a `$`.

## Step 6: Battery allowlist

Add Claire to the system's battery-optimization allowlist so background and scheduled tasks are not cut off:

```
adb shell cmd deviceidle whitelist +com.kilv.claire
```

Success: it prints `Added: com.kilv.claire` (also when it was already there).
If the phone does not accept `cmd`, use `adb shell dumpsys deviceidle whitelist +com.kilv.claire` instead; it does the same.

Check:

```
adb shell cmd deviceidle whitelist | grep com.kilv.claire
```

## Step 7: Start Claire's phone helper

First, open Claire once (needed for all uses, to initialize the app and connection scripts):

```
adb shell am start -n com.kilv.claire/com.wangzan101.mika.ui.MainActivity
```

`adb shell monkey -p com.kilv.claire 1` also works. On first launch Claire walks the user through adding a model; they can skip that for now ("Not now" or similar) and do it in step 8.

After opening the app, go straight to step 8 if the phone runs Android 10 or 11, or if the user only needs chat, web and files. Only phone app control requires the helper to be ready.

For phone app control, the goal is to give Claire's built-in helper the adb shell identity (uid 2000). Both wireless debugging pairing and USB debugging can provide that identity: pair when the system has a working Wireless debugging page; if the system has removed that page, start over USB directly without a pairing code.

### Check whether the Wireless debugging page exists

Before pairing, run these read-only checks:

```
adb shell cmd package resolve-activity --brief -a android.settings.WIRELESS_DEBUGGING_SETTINGS
adb shell dumpsys package com.android.settings | grep -iE 'wireless.?debug|AdbWireless|AdbPairing'
```

- If the first command returns `No activity found` and the second prints nothing, the system no longer has this page. Tell the user there is no need to keep looking in Settings, and do not repeatedly turn on Wireless debugging and wait for a pairing code. Go directly to option B below.
- If an activity or related component is found, the page may exist; continue with option A. If the user still cannot open the pairing page, or no pairing code appears after turning on the switch, use B instead of repeatedly toggling the switch.
- If a command fails or its output is inconclusive, show the user the exact error. This does not prove that the page was removed. With USB already connected and authorized, use B directly rather than probing private system implementation details.

If the user has not chosen a startup method, explain the difference:

- **A. 配对无线调试（推荐，一次设置）**：在手机上配对；保留相关授权、无线调试和网络条件满足时，可以在重启后自动恢复，不需要电脑。
- **B. 用 USB 启动**：插线运行一次，不用配对；到下次重启前，助手停了或 Mika 更新后，Mika 会自己把它重新启动；每次手机重启后需要再连电脑运行（除非 A 已能自动恢复）。

手机上已经装好并运行着 Shizuku 时，还有一条路：请用户在 设置 › 手机操作 的「Shell 传输」里选「Shizuku」（或保持「自动」，Shizuku 就绪时优先用它），并在同一页的「Shizuku」里给 Mika 授权。这样不用配对、不用电脑，Wi-Fi 或移动数据下都能用；Mika 不会自己启动 Shizuku，手机重启后要用户再启动 Shizuku。用户没提 Shizuku 时不用主动推荐。

You can use B first, then configure A for recovery. This pairing starts Claire's phone helper; it does not pair the computer for wireless ADB or enable computer access. Computer access is covered in step 10.

### Optional: allow Claire to modify system settings

This permission lets Claire turn on Wireless debugging for automatic recovery when that capability is available. **It is not required to start the helper over USB, and it cannot restore a pairing page removed by the system.** Explain that it changes the phone's permission state and get the user's consent before running these commands. If the user declines, skip this step; B still works:

```
adb shell pm grant com.kilv.claire android.permission.WRITE_SECURE_SETTINGS
adb shell dumpsys package com.kilv.claire | grep 'WRITE_SECURE_SETTINGS: granted'
```

Success: the second command prints `granted=true`.

### A. Pair wireless debugging

1. After confirming that the checks above did not show the page to be removed, turn on Wireless debugging:

   ```
   adb shell settings put global adb_wifi_enabled 1
   adb shell settings get global adb_wifi_enabled
   ```

   Success: the second command prints `1`. The phone must be on Wi-Fi (internet access not required). If the phone asks "Allow wireless debugging on this network?", ask the user to tap "Allow" and tick "Always allow on this network". If it reads back `0`, the phone is probably not on Wi-Fi, or the user did not allow it in that prompt. If the switch turns on but no pairing code dialog appears, do not keep writing this setting; use B instead.

2. Tell the user: in Claire, open Settings › Phone control to reach the "Set up phone control" wizard. (It also opens on first launch after the model setup. If it does not show up, tap the notice in the status card at the top of Settings, or tap Settings › Phone control › Pair again.) The wizard checks Developer options, USB debugging and Wireless debugging by itself and ticks the steps that are already done.

3. 配对要用户在手机上完成，你没法替用户配对，等用户说配好了再继续。安卓 11 及以上、Mika 认得这台手机的设置页（包括原版安卓），并且第 5 步已经打开了无障碍时，向导里这一步的按钮是「打开配对窗口」：用户点了之后，Mika 自己打开无线调试和配对窗口，读出配对码完成配对，系统弹出的确认仍由用户点。其他情况下，用户在系统的「无线调试」页里点「使用配对码配对设备」，把屏幕上的 6 位配对码填进 Mika 的通知里。

4. For where to tap at each step and what to do when stuck, point the user to the [phone control setup guide](setup-guide.md).

### B. Start over USB

Claire must have been opened at least once, so it can write its start script to the phone. First check the files and read the script to confirm that it is Claire's generated start script; do not modify it:

```
adb shell ls /sdcard/Android/data/com.kilv.claire/files/
adb shell cat /sdcard/Android/data/com.kilv.claire/files/usb-start.sh
```

文件列表里应有 `usb-start.sh`。插着线时运行（和 Mika 向导里「复制」出来的是同一条）：

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/usb-start.sh
```

`adb tcpip 5555` 让手机在本机打开 adb 端口，到下次重启前一直开着；助手起来后，Mika 经手机自己的 `127.0.0.1:5555` 让这个端口记住它，手机会弹一次「允许 USB 调试吗？」，请用户勾上「始终允许」再点「允许」（由用户亲手点）。之后到下次重启前，助手停了或 Mika 更新了，Mika 都会自己把它重新启动，不用再接电脑。`adb tcpip` 没成功也不影响启动助手，只是没有这份自动恢复。

- 提示文件不存在：先用上面的命令打开一次 Mika，等几秒再试。还是没有的话，手机上的 Mika 版本可能还不带这个功能，改用 A。
- 提示 `Mika was updated or reinstalled`、`Mika helper did not start` 或 `is not running`：先打开一次 Mika，让它按当前 APK 重新生成脚本，再运行同一条命令。
- 拔线后以手机里的助手状态为准；如果手机操作变为未就绪又没有自己恢复，重连电脑运行本命令，或用已配对的 A 恢复。
- 重启手机后本机端口就关了：若 A 没有成功恢复助手，就需要再连电脑运行一次这条命令；重启后先打开一次 Mika。
- 不要为了配对或启动手机助手运行 `connect-computer.sh`。它用于第 10 步的电脑访问，会开启本地服务并生成令牌，只有用户明确要求电脑访问时才运行。
- 命令里的 `adb tcpip 5555` 是给 Mika 自己在手机本机（`127.0.0.1`）用的，不是让电脑走网络连手机。不要再运行 `adb connect <手机IP>:5555`，也不要把电脑到手机的网络 ADB 当成本流程的替代：它可能受 Wi-Fi AP 隔离影响。Mika 自己的配对和连接都走手机本机的 `127.0.0.1`，不受 AP 隔离影响，不需要为此改路由器设置。

### Check that it is running

You can use the process list as a supplementary check:

```
adb shell ps -A -o USER,PID,NAME | grep -i claire
```

通常会看到 `shell ... com.wangzan101.mika:helper`，以及 `u0_aXXX ... com.wangzan101.mika`。进程存在不等于交接已经完成；最后请用户打开 Mika 的设置，看「手机操作」那一行显示「可用」；模型也配好、没有别的问题时，顶上的状态卡片显示「一切就绪」。如果状态卡片提示手机操作的问题（比如「手机操作还没设置」「手机操作出了问题」），按卡片上的说明处理或按上面的步骤重做，或者看下面的「常见问题」。

## Step 8: Add a model

Tell the user: in Claire, open Settings › Model, add a provider, enter their own API key and tap "Test and save"; or, when adding a provider, tap "Continue with ChatGPT" and sign in with a ChatGPT account (Plus or Pro required).

**The user does this step entirely on the phone.** Do not ask for the key, and do not type or send it over adb.

## Step 9: Check the result

```
adb shell dumpsys package com.kilv.claire | grep versionName
adb shell settings get secure enabled_accessibility_services
```

Success: the first shows the currently installed version. If step 5 was performed, the second should contain Claire's component; it is not required when phone control setup was skipped.

If task execution needs to be verified, suggest a simple task for the user to send in Claire themselves. With phone control configured, they can try:

```
Open Settings and tell me the Android version
```

For chat, web and files only, start with an ordinary question. If no task was run, report "Installation and setup checked; task execution unverified."

## Step 10 (optional): Use Claire from the computer (CLI + Skill or MCP)

Do this only when the user requests computer access. **Normally choose CLI + Skill or MCP; do not set up both by default.** Keep the entry point and Skill location the user already specified; otherwise use the table in [Use Claire from a computer](computer.md) to establish the choice.

- **CLI + Skill**: use the Skill installation section; no prior pipx or global CLI installation is needed. Complete its connection checks, then skip the MCP steps below. For terminal/script use alone, install just the CLI.
- **MCP**: continue with the USB steps below; no CLI or Skill installation is needed. Access uses ADB forwarding; other connection methods are in the [MCP guide](mcp.md).

Keep the phone selected in step 1 for all ADB operations: pass the same `--device SERIAL` to CLI / Skill commands and use `adb -s <serial> ...` below. Submit test tasks only when the user requested task verification.

1. Turn it on. This also attempts to start the phone helper from step 7 when needed:

   ```
   adb shell sh /sdcard/Android/data/com.kilv.claire/files/connect-computer.sh
   ```

   Success: it ends with "Computer access over USB is on" and prints a JSON object with `url`, `headers` and `token`. If it says the file doesn't exist, open Claire once (step 7), wait a few seconds and try again.

2. Forward the port:

   ```
   adb forward tcp:8765 tcp:8765
   ```

3. Read the token again whenever you need it (it is the `token` field):

   ```
   adb shell cat /sdcard/Android/data/com.kilv.claire/files/mcp-usb.json
   ```

4. Check that it answers (put the token in):

   ```
   curl -s http://127.0.0.1:8765/mcp \
     -H "Authorization: Bearer <token>" \
     -H "Content-Type: application/json" \
     -H "Accept: application/json, text/event-stream" \
     -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'
   ```

   Success: a JSON reply whose `result` has `serverInfo`. This verifies service reachability, authentication and the MCP handshake, not client configuration loading or model task success.

5. The MCP client config: a Streamable HTTP (often called "http") server with URL `http://127.0.0.1:8765/mcp` and the header `Authorization: Bearer <token>`. This is a common JSON example; use the format required by the selected client:

   ```json
   {
     "mcpServers": {
       "mika": {
         "type": "http",
         "url": "http://127.0.0.1:8765/mcp",
         "headers": { "Authorization": "Bearer <token>" }
       }
     }
   }
   ```

   Add Claire to the user's selected client and configuration scope, preserving other entries. Use your own MCP configuration only when the user chose the current assistant. If a restart or reload is needed, tell the user, then confirm that the client discovers Claire's tools. If this cannot be checked, report "Client loading unverified." Don't show the token in the chat unless the user asks for it.

Tell the user:

- 拔插数据线之后（或者 adb 重启过），要再运行一次 `adb forward tcp:8765 tcp:8765`。令牌不变。
- 重启手机后 USB 方式会关掉，要再运行一次第 1 条命令；这时令牌会换新的，MCP 配置里的令牌也要换上。
- 关掉：`adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/connect-computer.sh off`，或者在 Mika 的 设置 › 高级 › 连接电脑 › 高级设置 里关，或者点通知上的「关闭」。关掉后旧令牌立即作废。

## Troubleshooting

| Problem | What to do |
|---|---|
| `adb devices` 里没有手机 | 换一根能传数据的线；手机上确认开了「USB 调试」；把 USB 用途选成「文件传输」；拔插一次。 |
| 状态是 `unauthorized` | 请用户在手机上的「允许 USB 调试吗？」弹框里点「允许」。没看到弹框：拔插一次，或者在开发者选项里点「撤销 USB 调试授权」后再插上。 |
| 安装被拦下 | 请用户看手机上有没有确认框；在开发者选项里打开「通过 USB 安装」之类的开关（如果有）。签名不同的报错见第 3 步，卸载由用户决定。 |
| 无障碍过一会儿又关了 | 再做一次第 5 步。配对过无线调试的话，Mika 会自己把它重新打开（设置 › 高级 › 恢复与修复 里默认开着）。 |
| 重启后手机助手没在运行 | 做过 A：连上 Wi-Fi 等一会儿，Mika 会自己恢复；不行就在 设置 › 手机操作 里点「重新配对」。只做过 B：再连电脑运行一次第 7 步 B 的命令，或者改做 A。 |
| 连不上 GitHub | 请用户在浏览器里打开 [Releases](https://github.com/wangzan101/Mika/releases/latest) 手动下载 APK，然后 `adb install -r <APK 文件路径>`。 |
| 无线调试打不开 | 手机要连着 Wi-Fi；在弹框里允许在此网络上使用无线调试。实在不行就用 B。 |
| MCP 客户端经 USB 连不上 Mika（第 10 步） | 再运行一次 `adb forward tcp:8765 tcp:8765`（每次拔插数据线后都要）。手机重启过的话，再运行一次第 10 步打开的那条命令，并换上新令牌。 |
| MCP 手工转发报 `cannot bind`，或返回的不是 Mika 的内容（第 10 步） | 电脑上 8765 端口被别的程序占了。换一个空闲端口转发，比如 `adb forward tcp:18765 tcp:8765`，配置里的地址改成 `http://127.0.0.1:18765/mcp`；手机那边不用改。 |

## Finally: a short summary for the user

When everything is done, tell the user in their language:

- **What was done**: the current APK version; the chosen computer access method and components actually installed; CLI/Skill version tag and location, or the target MCP client. Report installation, connectivity, Skill/MCP tool discovery and real task execution separately. Report notifications, accessibility, battery settings and the helper according to the required scope, identifying skipped or unverified steps.
- **What the user still needs to do**: configure a model on the phone if needed; complete pairing if phone control and option A were chosen; with B only, restart the helper after a phone reboot. For task verification, have the user send a simple task or test within their existing authorization. If step 10 was performed, link the CLI/Skill [maintenance guide](computer-install.md) and explain that ADB access needs `connect` after reboot. For MCP, report whether the client loaded the tools and explain USB forwarding after replugging and token renewal after reboot.
