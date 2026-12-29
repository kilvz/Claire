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

Ask the GitHub API for the latest release, pick the asset named like `Claire-2.9.0.apk` (the all-architecture build) or `Claire-2.9.0-arm64.apk` (the smaller arm64 build for arm64-v8a phones), and download its `browser_download_url`:

```
URL=$(curl -fsSL https://api.github.com/repos/kilvz/Claire/releases/latest \
  | grep -o '"browser_download_url": *"[^"]*/Claire-[0-9][0-9.]*\.apk"' \
  | sed 's/.*"\(https[^"]*\)"/\1/' | head -n 1)
echo "$URL"
curl -fL -o Claire.apk "$URL"
```

Success: `$URL` looks like `https://github.com/kilvz/Claire/releases/download/v2.9.0/Claire-2.9.0.apk`, `curl` reports no error, and `Claire.apk` is in the current folder.

If jq is available, parsing the JSON with it is more robust; the idea is the same: take the entry in `assets` whose name matches `Claire-<version>-arm64.apk` on arm64-v8a phones, otherwise `Claire-<version>.apk`.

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

- **A. Pairing wireless debugging (recommended, one-time setting)**: Pair on the mobile phone; retain relevant authorization, wireless debugging and when network conditions are met, it can automatically resume after restarting without a computer.
- **B. Start with USB**: Plug it in and run it once, no pairing is required; before the next restart, if the assistant stops or Claire is updated, Claire will restart it by itself; each time the phone restarts, it needs to be connected to the computer to run (unless A can automatically restore).

When Shizuku is already installed and running on the phone, there is one more path: ask the user to tap the "Shizuku" row under "Connection method" in Settings › Mobile Operation to grant Claire authorization (once installed and authorized, Claire will use it whenever Shizuku is ready). This requires no pairing and no computer, and works over Wi-Fi or mobile data; Claire will not start Shizuku by itself, so after the phone restarts the user needs to start Shizuku again. If the user has not mentioned Shizuku, there is no need to recommend it proactively.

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

2. Tell the user: in Claire, open Settings › Mobile Operation and enter the "Set up mobile operation" wizard (when opening Claire for the first time, you also enter it after setting up a model; if the wizard does not appear, tap the prompt in the status card at the top of the settings page, or tap "Wireless debugging" under "Connection method" in Settings › Mobile Operation). The wizard checks developer options, USB debugging and wireless debugging by itself, and automatically ticks the ones already enabled.

3. Pairing needs to be completed by the user on the mobile phone. You cannot pair for the user. You must wait until the user says the pairing is complete before continuing. For Android 11 and above, when Claire recognizes the settings page of this phone (including original Android), and accessibility has been turned on in step 5, the button in this step of the wizard is "Open Pairing Window": after the user clicks it, Claire opens the wireless debugging and pairing window by itself, reads out the pairing code to complete pairing, and the system pops up to confirm is still clicked by the user. In other cases, the user clicks "Use Pairing Code to Pair Device" on the system's "Wireless Debugging" page and fills in the 6-digit pairing code on the screen into Claire's notification.

4. For where to tap at each step and what to do when stuck, point the user to the [phone control setup guide](setup-guide.md).

### B. Start over USB

Claire must have been opened at least once, so it can write its start script to the phone. First check the files and read the script to confirm that it is Claire's generated start script; do not modify it:

```
adb shell ls /sdcard/Android/data/com.kilv.claire/files/
adb shell cat /sdcard/Android/data/com.kilv.claire/files/usb-start.sh
```

There should be `usb-start.sh` in the file list. Run with the cable plugged in (the same one "copied" in the Claire wizard):

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/usb-start.sh
```

`adb tcpip 5555` allows the phone to open the adb port on the local machine and keep it open until the next restart. After the assistant starts, Claire asks the port to remember it through the phone's own `127.0.0.1:5555`. The phone will ask "Allow USB debugging?" once, and the user is asked to check "Always allow" and then click "Allow" (clicked by the user personally). From then on, before the next restart, if the assistant is stopped or Claire is updated, Claire will restart it by itself without having to connect it to the computer. `adb tcpip`'s failure does not affect the startup assistant, but it does not have automatic recovery.

- Prompt that the file does not exist: first open Claire with the above command, wait a few seconds and try again. If it still doesn't, the Claire version on the phone may not have this function, so use A instead.
- Tip for `Claire was updated or reinstalled`, `Claire helper did not start` or `is not running`: Open Claire once, let it regenerate the script according to the current APK, and then run the same command.
- After unplugging, refer to the assistant status in the phone; if the phone operation becomes not ready and does not recover by itself, reconnect to the computer and run this command, or use the paired A to recover.
- The local port will be closed after restarting the phone: If A does not successfully restore the assistant, you need to connect to the computer and run this command again; open Claire first after restarting.
- Do not run `connect-computer.sh` in order to pair or launch the mobile assistant. It is used for computer access in step 10. It will start the local service and generate a token. It will only run when the user explicitly requests computer access.
- The `adb tcpip 5555` in the command is for Claire to use on the mobile phone itself (`127.0.0.1`), not for the computer to connect to the mobile phone through the network. Don't run `adb connect <mobile phone IP>:5555` anymore, and don't use PC-to-phone network ADB as a replacement for the cost process: it can be affected by Wi-Fi AP isolation. Claire's own pairing and connection are all done through the phone's native `127.0.0.1`, which is not affected by AP isolation. There is no need to change the router settings for this.

### Check that it is running

You can use the process list as a supplementary check:

```
adb shell ps -A -o USER,PID,NAME | grep -i claire
```

You'll usually see `shell ... com.wangzan101.mika:helper`, as well as `u0_aXXX ... com.wangzan101.mika`. The existence of the process does not mean that the handover has been completed; finally, the user is asked to open Claire's settings and see that the "Mobile Operation" line shows "Available"; when the model is configured and there are no other problems, the top status card shows "Everything is ready." If the status card prompts a problem with mobile phone operation (such as "Mobile phone operation has not been set up" or "There is a problem with mobile phone operation"), follow the instructions on the card or redo the steps above, or see the "FAQ" below.

## Step 8: Add a model

Tell the user: in Claire, open Settings › Models, add a provider and enter their own API Key, then tap "Test and save"; or tap "Sign in with account" above the add-provider list → ChatGPT → "Continue with ChatGPT" to sign in with a ChatGPT account (requires Go, Plus, Pro or Business; for Business, an admin must allow using the plan in other apps).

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
       "claire": {
         "type": "http",
         "url": "http://127.0.0.1:8765/mcp",
         "headers": { "Authorization": "Bearer <token>" }
       }
     }
   }
   ```

   Add Claire to the user's selected client and configuration scope, preserving other entries. Use your own MCP configuration only when the user chose the current assistant. If a restart or reload is needed, tell the user, then confirm that the client discovers Claire's tools. If this cannot be checked, report "Client loading unverified." Don't show the token in the chat unless the user asks for it.

Tell the user:

- After unplugging and plugging the data cable (or restarting adb), run `adb forward tcp:8765 tcp:8765` again. The token remains unchanged.
- After restarting the phone, the USB mode will be turned off, and the first command must be run again; at this time, the token will be replaced with a new one, and the token in the MCP configuration must also be replaced.
- To turn it off: `adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/connect-computer.sh off`, or turn off "Connect via USB" in Claire's Settings › Let AI use Claire › Other connection methods. Once turned off, the old token is immediately invalidated.

## Troubleshooting

| Problem | What to do |
|---|---|
| There is no mobile phone in `adb devices` | Change a cable that can transmit data; confirm that "USB debugging" is turned on on the mobile phone; select the USB purpose as "File Transfer"; unplug and plug it once. |
| The status is `unauthorized` | Please click "Allow" in the "Allow USB debugging?" pop-up box on your phone. Didn't see the pop-up box: Unplug it once, or click "Revoke USB Debugging Authorization" in the developer options and plug it in again. |
| Installation blocked | Please check if there is a confirmation box on the phone; turn on a switch such as "Install via USB" in the developer options (if there is one). For errors with different signatures, see step 3. Uninstallation is decided by the user. |
| Accessibility turns off again after a while | Do step 5 again. If wireless debugging has been paired, Claire will turn it back on by itself. |
| After a restart, the phone assistant is not running | If you did A: connect to Wi-Fi and wait a while, Claire will recover by itself; if that doesn't work, tap "Wireless debugging" in Settings › Phone operations › "Connection method" to pair again. If you only did B: connect to the computer and run the command from step 7 B again, or switch to A. |
| Unable to connect to GitHub | Please open [Releases](https://github.com/kilvz/Claire/releases/latest) in the browser and manually download the APK, then `adb install -r <APK file path>`. |
| Wireless debugging cannot be turned on | The mobile phone must be connected to Wi-Fi; allow wireless debugging on this network in the pop-up box. If that doesn't work, use B. |
| MCP client cannot connect to Claire via USB (step 10) | Run `adb forward tcp:8765 tcp:8765` again (every time after unplugging and plugging in the data cable). If the phone has been restarted, run the command opened in step 10 again and replace it with a new token. |
| MCP manually forwards the report `cannot bind`, or returns content that is not Claire (step 10) | Port 8765 on the computer is occupied by another program. Change to an idle port forwarding, such as `adb forward tcp:18765 tcp:8765`, and change the address in the configuration to `http://127.0.0.1:18765/mcp`; there is no need to change it on the mobile phone. |

## Finally: a short summary for the user

When everything is done, tell the user in their language:

- **What was done**: the current APK version; the chosen computer access method and components actually installed; CLI/Skill version tag and location, or the target MCP client. Report installation, connectivity, Skill/MCP tool discovery and real task execution separately. Report notifications, accessibility, battery settings and the helper according to the required scope, identifying skipped or unverified steps.
- **What the user still needs to do**: configure a model on the phone if needed; complete pairing if phone control and option A were chosen; with B only, restart the helper after a phone reboot. For task verification, have the user send a simple task or test within their existing authorization. If step 10 was performed, link the CLI/Skill [maintenance guide](computer-install.md) and explain that ADB access needs `connect` after reboot. For MCP, report whether the client loaded the tools and explain USB forwarding after replugging and token renewal after reboot.
