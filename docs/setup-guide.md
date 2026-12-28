# Setting up phone control, step by step

This guide walks you through "Set up phone control" in Claire. No technical knowledge needed; just follow along. It takes about 3 to 5 minutes.

## Before you start

- **What you need**: an Android phone running Android 12 or later (Claire installs on Android 11 but can't use apps there; Android 14 or later recommended), connected to any Wi-Fi network (internet access not required, just being connected is enough).
- **Why this is needed**: Claire uses apps for you on an invisible "background screen", so you can keep using your own screen. To do that, Claire borrows Android's built-in "Wireless debugging" to start a small built-in helper.
- **Everything happens on the phone**: no computer, no cable.
- **You do it once**: after pairing once, Claire connects by itself. Even if the system later turns wireless debugging off, Claire turns it back on, with your permission.
- **Optional**: web, files and chat work without it. You only need it for tasks that use apps on your phone.

- **What you need**: A mobile phone running Android 12 or above (Android 10 and 11 can install Mika, but cannot operate the app; Android 14 and above are recommended), connected to any Wi-Fi (it doesn’t need to be able to access the Internet, just be connected).
- **Why this step**: Mika clicks the app for you on an invisible "background screen", and you still use your own screen. To do this, Mika needs to use Android's own "wireless debugging" to activate a built-in assistant.
- **All done on your mobile phone**: No computer or data cable required.
- **Only do it once**: After pairing once, Mika will connect by itself; even if the system turns off wireless debugging in the future, Mika will turn it back on with your permission.
- **Can be used without setting up**: Searching information on the Internet, processing files, and chatting will not be affected; you only need it when you want to operate the mobile app.

## Where to find the wizard

- The first time you open Claire, "Set up phone control" is the last step after setting up a model.
- If you tapped "Not now" back then, that's fine: open Claire's Settings and tap the notice in the status card at the top, or go to Settings › Phone control › Pair again.
- If a task needs your phone before you've set it up, a line appears in the chat; tap "Open Settings".

- 第一次打开 Mika 时，配好模型后的最后一步就是「设置手机操作」。
- 当时点了「稍后再说」也没关系：打开 Mika 的设置，点顶上状态卡片里的提示即可进入；或者进 设置 › 手机操作，在「连接方式」里点「无线调试」配对。
- 任务要用手机而还没设置时，对话里也会出现一行提示，点「去设置」即可。

Mika 认得这台手机的系统设置时，你只需要打开无障碍，其余由 Mika 替你点，见下面的「[先开无障碍，后面 Mika 帮你点](#先开无障碍后面-mika-帮你点)」。认不出时，或者你选了手动设置，向导是一张有编号的清单，按第 1 到第 6 步自己做。**做完一步会自动打勾**，Mika 会自己检查系统开关，一般不需要点「下一步」。当前这一步会亮起并带一个按钮，点它会直接跳到系统里对应的设置页；做完后按返回键回到 Mika 就行。

Some mobile phones cannot read these switches, or cannot read them accurately: Mika is still stuck at this step even though it is turned on. At this time, just click "Open, Next" below this step to continue. The wizard will not get you stuck. In the end, the pairing and connection are successful: if it is connected, it is set up. You can click on the steps that have been checked to go back and redo them.

<!-- Screenshot: Six-step checklist for the "Set up phone operations" wizard -->

## Open barrier-free first, and Mika will help you later.

Mika 认得这台手机的系统设置时（安卓原版，以及已经单独适配过的厂商系统），向导一开始不列清单，只有一屏「让 Mika 操作手机里的 App」和一个按钮「打开无障碍」：**你只需要打开无障碍，其余由 Mika 替你点**。

1. 点「打开无障碍」，在系统的无障碍设置里找到 Mika，打开开关并确认，再按返回键回到 Mika。开关是灰的、或提示「受限制的设置」时，点开始那一屏里的「打不开？先去应用信息里允许受限制的设置」，或按第 3 步里「如果你一定要现在手动打开」的办法处理。
2. 回到 Mika，看到「无障碍已打开」，点「开始自动设置」。
3. 页面变成「正在设置」，逐项打勾：开发者选项、USB 调试、无线调试、配对并连接。Mika 会自己打开这些开关，再打开「使用配对码配对设备」的配对窗口，读出配对码完成配对。屏幕下方会显示「Mika 正在操作…」，这时不要去点屏幕。
4. The confirmation that pops up from the system requires you to click on it yourself, such as verifying the lock screen password, "Allow USB debugging?", and whether to allow wireless debugging on this network (remember to check "Always allow use of this network"). When "Please confirm the system prompt" is displayed at the bottom of the screen, it is waiting for you to click.
5. After pairing, Mika will connect by itself. When you see "Mobile phone operation is ready", it is complete.

接下来会是三种结果之一：

- **设置好了**：看到「手机操作已就绪」，点「开始使用」（从设置进来的是「完成」）。
- **没能自动完成**：Mika 中途点不下去时（比如设置页和它认得的不一样），会回到 Mika，显示「没能自动完成，剩下的自己点一下。」和手动设置的清单，做完的已经打勾，按下面对应那一步的说明做完剩下的就行。底部的「再试一次自动设置」可以让 Mika 再试。
- **这台手机没有「无线调试」**：Mika 打开开发者选项和 USB 调试后就停下，回到 Mika 显示「用电脑启动一次」：用数据线连上电脑，复制页面上的命令在电脑上运行一次，手机问「允许 USB 调试吗？」时勾上「始终允许」。运行完页面会自己变成已就绪。详见下文「[另一种办法：用电脑启动](#另一种办法用电脑启动usb-数据线)」。

自动设置途中回到了 Mika，页面会停在「开始自动设置」，点一下就接着做，做过的几步会跳过。正在设置时点「停下，自己设置」，或者在右上角「⋯」里点「手动设置」，就改成下面第 1 到第 6 步自己做。

---

## Step 1: Turn on Developer options

**In Claire**: tap "Open About phone".

**In system settings**:

1. Go to Settings › About phone.
2. Scroll all the way down to "Build number".
3. **Tap "Build number" 7 times quickly in a row.** Along the way you'll see "You are now X steps away from being a developer". If your phone has a screen lock, you'll be asked for your PIN or password once.
4. When you see "You are now a developer!" (or similar), you're done.

<!-- Screenshot: "Build number" on the About phone page -->

**How to tell it worked**: back in Claire, step 1 shows "On" with a tick.

**Common snags**:

- The "version number" cannot be found: Some mobile phones put it in "Software Information" or "Version Information" in "About Phone". You can also search for "version number" in settings.
- No response after clicking: Click continuously and don’t pause for too long.
- Prompt "already in developer mode": it means it has been opened before, go back to Mika directly.
- It is clearly open, but Mika is still stuck at this step: click "Opened, Next" to continue.

## Step 2: Turn on USB debugging

> Note: in Developer options, don't change any switch this guide doesn't mention. Setup only needs "USB debugging" here and "Wireless debugging" in step 4. Some switches can erase the phone: "Boot with 16 KB page size", for example, asks to erase all data on some phones. If you see a prompt to erase data, reformat or factory reset the phone, tap "Cancel", not "Erase all data".

**In Claire**: tap "Open Developer options".

**In system settings**:

1. Go to Settings › System › Developer options (Claire takes you there).
2. Scroll to "USB debugging" and turn it on.
3. When asked "Allow USB debugging?", tap "OK".

<!-- Screenshot: the "USB debugging" switch in Developer options -->

**No cable needed.** With it on, Claire can keep working even when Wi-Fi is off, once pairing is done.

**How to tell it worked**: back in Claire, step 2 is ticked.

**Common snags**:

- "Developer Options" cannot be found: the original version of Android is in Settings › System; some phones are in "More Settings" and "Other Settings". Searching for "Developer Options" in settings is the fastest.
- Please **always turn on** USB debugging in the future. After turning it off, the phone operation will stop.
- It is clearly open, but Mika is still stuck at this step: click "Opened, Next" to continue.

## Step 3: Turn on Claire's accessibility (we suggest skipping this)

> This step refers to when Mika cannot recognize the system settings of this phone and the accessibility is in step 3. When accessibility is in the first step, see "Enable accessibility first, then Mika will help you".

**Suggestion: Just click "Skip"**, it is the button at the top of this step.

Why we suggest skipping:

- 配对完成后，Mika 会**自己**把它的无障碍服务打开，你不用去系统里找。
- It is easy to get stuck if you open it by yourself: If Mika is not installed from the app store (such as the installation package downloaded from the web), Android will mark accessibility as "restricted settings" and will not allow you to open it directly. If you open it yourself after pairing with Mika, you will not encounter this limitation.

The only cost of skipping: in the next steps you type the 6-digit pairing code yourself once (it's easy, see step 5).

<!-- Screenshot: Accessible one-step "skip" button -->

**If accessibility is already on**: this step ticks itself off and Claire reads the pairing code by itself, which is even easier.

**If you must open it manually now**: Click "Open", find Mika in the list, turn on the switch and confirm. If the switch is grayed out or prompts "Restricted Settings":

1. Go back to Claire and tap "Can't turn it on? Allow restricted settings in App info first" (or go to Settings › Apps › Claire yourself).
2. On the "App info" page, tap ⋮ (three dots) at the top right and choose "Allow restricted settings", then confirm.
3. Go back to Accessibility settings and turn Claire on.

<!-- Screenshot: "Allow restricted settings" in the ⋮ menu on App info -->

> Note: "Allow restricted settings" only appears in the ⋮ menu **after you've tried once** to turn on accessibility and the system blocked it.

If the system says "An app is obscuring a permission request" when you turn it on: close other apps' floating windows or bubbles (chat bubbles, floating buttons), then try again.

## Step 4: Turn on Wireless debugging

**First make sure the phone is on Wi-Fi** (internet access not required).

**In Claire**: tap "Open Developer options".

**In system settings**:

1. In Developer options, scroll to "Wireless debugging" and turn on the **switch** on its right.
2. When the system asks "Allow wireless debugging on this network?": **tick "Always allow on this network"**, then tap "Allow". With that ticked, Claire can turn wireless debugging on by itself on this Wi-Fi in future.

<!-- Screenshot: "Wireless debugging" in Developer options -->
<!-- Screenshot: the "Allow wireless debugging" dialog with the "Always allow on this network" checkbox -->

**How to tell it worked**: back in Claire, step 4 is ticked.

**Common snags**:

- The switch turns off after being turned on: It is probably not connected to Wi-Fi, or you did not click "Allow" in the pop-up box. Connect to Wi-Fi and turn it on again.
- The switch is clearly on, but Mika is still stuck at this step: some mobile phones cannot read the switch, so click "Turn on, next step" to continue.
- There is no "Wireless Debugging" in the developer options at all: click "Can't find wireless debugging?" in this step, and start using the computer instead (see [Another way](# Another way to start usb-data cable with computer) below).

## Step 5: Pair with a code

**The one thing that trips people up**: the pairing code only works while the system's pairing dialog is open. **As soon as the dialog closes (switching apps, pressing Back, locking the screen), the code is no longer valid.** So stay on the pairing dialog while you enter the code; don't switch apps.

**Before you start**: at this step Claire asks for permission to send notifications. Please tap "Allow": without accessibility, the pairing code is entered in Claire's notification. If notifications are off, the main button on this step is to turn them on first:

- Claire isn't allowed to send notifications: the wizard says "The pairing code goes into a notification, so allow Claire’s notifications first." Tap "Allow notifications".
- Allowed, but Claire's "Pairing" notifications are turned off: tap "Turn on “Pairing” notifications" and turn them on in the system notification settings.
- "Pairing" notifications are set not to pop up: the wizard mentions it; tap "Turn on" and turn on "Pop on screen". You can also skip that and enter the code from the notification shade.

**In Claire**: tap "Open Wireless debugging".

**In system settings**:

1. Claire takes you to Developer options with the "Wireless debugging" row highlighted. **Tap the words "Wireless debugging"** (not the switch) to open its page.
2. Tap "Pair device with pairing code".
3. A dialog appears with a **6-digit pairing code** and an "IP address & port".

<!-- Screenshot: "Pair device with pairing code" on the Wireless debugging page -->
<!-- Screenshot: the pairing dialog showing the 6-digit code -->

Then one of two things happens:

### Case A: accessibility is already on — nothing to do

Mika's wizard will display a prompt "Wait a few seconds after seeing the pairing code, Mika will read it out by itself." Stop on the pairing window **wait a few seconds**, Mika will read out the pairing code by itself and complete the pairing, and the window will close by itself.

Some phones pause Claire's accessibility as soon as you open system Settings, and then Claire can't read the code. If nothing happens after a few seconds, **swipe down from the top of the screen** and type the 6 digits into Claire's "Enter pairing code" notification in the shade (same as in case B below). The pairing dialog stays open.

### Case B: accessibility is off (you skipped step 3) — enter the code in the notification

The wizard shows this as three small steps: ① Tap “Pair device with pairing code” ② Claire’s notification pops up at the top of the screen; if not, swipe down to open the notification shade ③ Tap “Enter code” and type the 6 digits. In detail:

1. **Don't leave the pairing dialog.** Note the 6 digits.
2. As soon as the pairing dialog opens, Claire's notification "Enter pairing code" pops up at the top of the screen, saying "Type the 6 digits shown on screen here — no need to leave the pairing window". If nobody answers it, it pops up again a little later, at most three more times.
   - If it doesn't pop up, or disappears quickly: **swipe down from the top of the screen** to open the notification shade, and you'll find it there. Pulling down the shade doesn't close the pairing dialog.
3. Tap "Enter code" on the notification. An input box labelled "6 digits" appears.
4. Type the 6 digits and tap send (the arrow next to the box). Spaces, dashes or full-width digits are fine.
5. The notification changes to "Pairing…", then a few seconds later to "Paired", and goes away by itself.

<!-- Screenshot: Claire's "Enter pairing code" notification with the input box in the notification shade -->

**Tips**:

- Allow Mika to send notifications first. If not allowed, there will be a prompt and a "Allow Notification" button in the wizard.
- If an orange prompt appears in the wizard, the notifications saying "You need to handle" and "Task Result" will not pop up: this refers to notifications in future tasks and has nothing to do with pairing. You can click "Open", or you can leave it alone.
- The number you filled in is not a 6-digit number: the notification immediately prompts "You need to fill in a 6-digit number, fill it in again." The input box is still there and will not be used for testing.
- The code is incorrect or expired: The notification prompts "The pairing code is incorrect or expired: Click "Pair device with pairing code" again in the pairing window to get a new code and fill it in again." The input box is still there, fill it in directly after getting the new code. The same applies if the pairing window has been closed: Go back to "Wireless Debugging" and click "Pair Device Using Pairing Code" again, a **new** pairing code will appear, fill in the new one.
- I really can't find the notification: There is "Manually enter the pairing code" in the Mika wizard. However, returning to Mika will close the pairing window, so you need to use **split screen**: display the pairing window while filling in Mika. In case Mika hasn't found the pairing window yet, it will ask for one more number - the string of numbers after the colon in the "IP address and port" in the pairing window.

**How to tell it worked**: back in Claire, step 5 shows "Paired".

There is no "next step" to this step: the match must actually be made. When neither notification nor automatic code reading works, use the "manually enter the pairing code" mentioned above.

## Step 6: Connect automatically

This step doesn't require you to do anything. Once paired, Mika will connect and be ready on its own, usually within seconds. When you see "Mobile phone operation is ready", you are done.

<!-- Screenshot: The wizard displays "Mobile phone operation is ready" -->

If you skipped step 3, Claire now turns on its own accessibility service. You can see Claire switched on in the system's Accessibility settings.

To find the Wireless debugging port, Claire first tries the one it used last time, the one the system reports and the one announced on the local network. If none of these works (some routers block those announcements), it searches this phone itself; the wizard shows "Looking for the Wireless debugging port on this phone…" for up to about ten seconds. It only looks at this phone, never at other devices on the same Wi-Fi.

If it still can't find it, the "Connect automatically" step shows "Enter the Wireless debugging port": open the system's "Wireless debugging" page, look at the "IP address & port" line, enter **the number after the colon** (for example `41235` in `192.168.1.5:41235`) and tap "Connect". Claire remembers it once connected. The number changes when you turn Wireless debugging off and on; Claire can usually find the new one by itself, otherwise just enter it again.

While connecting and after a failed connection, "Not now" is always at the bottom, so you can leave at any time and continue later from Settings.

If pairing or connecting fails, Claire uses what it could read to say which earlier step is the most likely cause (for example "“Wireless debugging” seems to be off" or "This phone doesn’t let Claire read the “Wireless debugging” switch"), with a button such as "Back to “Turn on Wireless debugging”" that takes you back to redo that step.

## Another way: start it from a computer (USB cable)

If wireless pairing doesn't work (some vendor ROMs have no working "Wireless debugging" at all), or you'd like an AI agent on your computer to set things up, you can start the same built-in helper from a computer with adb over a USB cable. Both wireless pairing and USB startup provide the adb shell identity that the helper needs. USB debugging already provides that identity, so if the system has removed the "Wireless debugging" entry, there is no need to keep looking for a pairing page or code.

1. Open Mika once on your phone (Mika will prepare the startup files).
2. After completing steps 1 and 2 (developer options, USB debugging), connect to the computer with a data cable; click "Allow" when asked on the phone whether to allow USB debugging. System security confirmation needs to be clicked by yourself, not by tools simulating clicks.
3. Run on the computer (when connecting multiple devices, add `-s <serial number>` after each `adb`):

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/usb-start.sh
```

4. After seeing `Mika helper starting...`, the phone will ask "Allow USB debugging?" again: **Check "Always Allow" and click "Allow"**. This is Mika's permission to launch the assistant herself after being requested natively on the phone.
5. Return to Mika, and "Mobile Operation" shows that it is ready.

The `adb tcpip 5555` in the first half of the command allows the phone to open an adb port on the local machine and keep it open until the next restart; after step 4 is allowed, ** until the phone restarts, if the assistant stops or Mika is updated, Mika will restart it by itself through this port, without plugging in any more**. This port is only for Mika to use on the mobile phone itself, and does not require a computer to connect to the mobile phone through the network. What really matters is that this command is run as an adb shell, not necessarily a computer: if there is already another channel on the phone that can run adb commands as a shell, you can use it to run the same script.

The wizard will not always show this path: when needed, "Wireless debugging cannot be turned on on this phone? Use a computer to start it instead" will appear in the current step, with the same command and "Copy" button. The necessary situation is: the phone does not have wireless debugging, you clicked "Can't find wireless debugging?" in step 4, pairing or connection failed, or in steps 4 and 5 (when the pairing window has not been found), "automatic connection" stopped for about 45 seconds and there was no progress.

Good to know:

- **Run it again after restarting the phone. ** After restarting, the local port is closed and the assistant is gone. When wireless debugging is not paired, Mika cannot get up by itself. It will display "Mobile Assistant has stopped", and directly give this command and "Copy" button in "Set Mobile Operation", and will not let you go to wireless debugging again. After restarting, open Mika first (it will prepare the startup files again), then plug in the cable and run the same command.
- When the mobile phone has "wireless debugging" available, after pairing once (steps 4 and 5), Mika can connect back by itself after restarting, without having to connect to the computer. If the phone does not have it, you can only run the command after restarting each time.
- After starting with this path, steps 4 and 5 in the wizard will be marked as "skipped"; when the assistant is connected, it will not prompt you to turn on wireless debugging.
- When prompted with `Mika helper did not start` or `is not running`, open Mika once and then run the same command.
- When "Allow" is not clicked in step 4, or the `adb tcpip` in the command fails, the assistant can still be started, but there is no self-restart as mentioned above: when it stops, just plug in and run the command again.
- The file used for startup only contains a one-time password when the assistant is not connected, and it is invalid after being used once; when the assistant is connected, the file only has the sentence "already running".

## Rooted phone: start it with root

When the phone has been rooted (`su` can be found), you can directly use root to start the same built-in assistant without pairing or using a computer. The Root entry will be displayed in Settings › Advanced only after Mika detects `su`:

1. Go to Settings › Advanced › Root, click on the line "Start Phone Assistant with root" to explicitly allow Mika to use root.
2. When the system pops up a root authorization request, allow Mika.
3. "Mobile operation" shows that it is ready. After authorization, there is no switch for root startup, and it will automatically be used first.

Good to know:

- **It will recover by itself after restarting. ** After the phone is restarted and the assistant is stopped, Mika will start it by itself using root without pairing or computer.
- **The assistant's permissions remain unchanged. ** The assistant launched as root still runs in the same restricted identity as wireless debugging and computer startup, and Mika can do the same things as the other two methods.
- **No sudden request for authorization when opening the app. ** You need to confirm personally for the first time; when you refuse or no one responds, Mika will not pop up the box repeatedly. The Root settings will explain, click on that line and ask again.
- ** Fallback when authorization is revoked or root is unavailable. ** When paired for wireless debugging or USB booting, still start and restore in the original way; otherwise the Root settings will indicate that re-authorization or a different boot method is required.
- Some root managers do not allow ordinary apps to see `su` by default: If you cannot see this entry, first allow Mika in the root manager.
- **Root command (optional, turned off by default)**: There is also "Allow Mika to execute root commands" on the same page. After opening and confirming the risk, if what you want it to do really requires root (such as reading data from other apps, organizing system files), Mika can use root to run commands. Root commands can modify or delete anything on your phone. Turning on this item will count as your authorization: Mika will no longer ask you one by one when running root commands; only scheduled tasks such as tasks where you are not present will not run root commands that modify or delete things, and read-only commands (listing directories, viewing files, and checking databases) will run as usual. Don't open it if you don't need it.

## Phones with Shizuku installed: Launch with Shizuku

手机上已经装好并运行着 Shizuku 时，可以用它启动同一个内置助手，不用配对、不用电脑。在 设置 › 手机操作 的「连接方式」里：

1. 点「Shizuku」一行，在 Shizuku 的弹框里允许 Mika，显示「运行中 · 已授权」就好了。还没运行时点它会打开 Shizuku，还没装时点它会打开安装和启动教程。
2. 不用再选启动方式：Shizuku 就绪时 Mika 自动优先用它，用不了才退回无线调试。

Things to know:

- After starting with Shizuku, it can be used under Wi-Fi or mobile data, and no wireless debugging is required.
- **Mika won't activate Shizuku on her own. ** After restarting the phone, please open Shizuku to start it, and Mika will reconnect by itself. If your mobile phone can only use wireless debugging when starting Shizuku, just turn on wireless debugging when starting Shizuku.
- 提示「未安装 Shizuku」「Shizuku 未运行」「需要 Shizuku 授权」时，按提示处理；Shizuku 用不了时 Mika 自己改走无线调试。

---

## After setup

- **Please keep USB debugging on**. Mobile phone operation will stop after turning it off.
- **无线调试可能会被系统关掉**：安卓在断开 Wi-Fi、换 Wi-Fi、重启手机后会把它关掉。这很正常，Mika 平时用不着它，只有重新启动内置助手（比如重启手机、Mika 更新之后）时才要它开着。Mika 会在连着 Wi-Fi 时自己把它重新打开，不用再输配对码。
- **First time on a new Wi-Fi**: The system has not yet allowed wireless debugging on this network and Mika cannot open it. At this time, please open "Wireless Debugging" by yourself, check "Always allow use of this network" in the pop-up box, and click "Allow". Don’t worry about it on this Wi-Fi in the future.
- **想重来一遍**：设置 › 手机操作，在「连接方式」里点「无线调试」重新配对。
- **不想用了**：到系统的 无线调试 › 已配对的设备 里把 Mika 删掉。

## Troubleshooting

| Symptom | What to do |
|---|---|
| Cannot find "Developer Options" | Do step 1 first (click "Build Number" 7 times in "About Phone"). After opening, the original version of Android is in Settings › System › Developer Options; other phones may be in "More Settings" and other places, search for "Developer Options" in the settings. |
| Cannot find "Version Number" | Scroll down in "About Phone"; some phones are in "Software Information" and "Version Information". Or search for "version number" in settings. |
| Turn the wireless debugging switch on and then turn it off | Confirm that you are connected to Wi-Fi; click "Allow" in the inquiry box that pops up when you turn it on, and check "Always allow this network to be used." After changing Wi-Fi, allow it again on the new network. |
| I don’t see Mika’s pairing notification | First make sure that Mika is allowed to send notifications and that the “pairing” notification is not turned off (the wizard will prompt and give a button); pull down the notification bar from the top of the screen to find it; if it still doesn’t exist, use “Manually enter the pairing code” in the wizard to coordinate with split screen. |
| The pairing notification only appears in the notification bar and does not pop up at the top of the screen | The "pairing" notification has been adjusted not to pop up. Click "Open" in the wizard and turn on "Pop up on screen" in the system settings; you can also pull down the notification bar to fill it in without turning it on. |
| Prompt "The pairing code is incorrect or expired" | The code will be changed every time the pairing window is opened. Return to "Wireless Debugging", click "Pair Device Using Pairing Code" again, and fill in the new 6-digit number. |
| Prompt "The pairing window is closed" | The pairing window should always be open when filling in the code: do not switch to the app, do not press return, and do not lock the screen. Reopen the pairing window and fill it out again. |
| Pairing was successful, but "Automatic Connection" failed | Make sure "Wireless Debugging" is still on, the phone is connected to Wi-Fi, and then click "Retry". If it still doesn't work, click "Repair". When the wizard points out a potentially problematic step, click "Back to "..." to go back and redo it. |
| Always stuck at "Automatic Connection"/Cannot find the port for wireless debugging | Turn off and on "Wireless Debugging" and click "Retry"; switch to a mobile hotspot or home Wi-Fi (some routers prevent devices from discovering each other); or fill in the number after the colon of "IP address and port" on the "Wireless Debugging" page in "Fill in the port for wireless debugging" and click "Connect". |
| The switch is clearly turned on, but the wizard still stops at that step | Some mobile phones cannot read the switch accurately, so click "Turn on, next step" to continue; in the end, the pairing and connection will be successful. |
| Prompt "This Wi-Fi does not allow wireless debugging yet" | Open "Wireless Debugging" personally, check "Always allow use of this network" in the pop-up box and click "Allow". |
| Prompt "Not connected to Wi-Fi" | Connect to any Wi-Fi (does not need to be able to access the Internet), Mika will restore itself. |
| Prompt "Pairing failed" | Pair again. Turn on "Disable adb authorization timeout function" in the developer options, and it will no longer fail in the future. |
| Prompt "Mobile Assistant has stopped" | The assistant is started using the USB boot command and will not come back after the phone is restarted. First open Mika, then plug it in and run [start command](# Another way to start usb-data cable with computer) (you can copy it in "Set Phone Operation"). When the phone pops up "Allow USB debugging?", check "Always Allow" and click "Allow". When the mobile phone has "wireless debugging" available, it can also be paired once, and it will automatically resume after restarting. |
| Prompt "Root authorization denied" or "Root did not respond" | Go to Settings › Advanced › Root, click the line "Start Mobile Assistant with root" and request again, and allow Mika in the authorization request that pops up in the system. When root boot is unavailable, paired wireless debugging continues to be used. |
| Prompt "root is no longer available" | `su` cannot be found on the phone. Use wireless debugging pairing or computer startup instead; Mika will fall back to wireless debugging on its own when paired. |
| Mika's switch in Accessibility is grayed out / prompts "restricted settings" | Recommended approach: Skip this step, Mika will turn on by itself after pairing. If you want to open it manually: first try to open it once but it is blocked, then go to Settings › Applications › Mika, upper right corner ⋮ › Allow restricted settings, then go back to accessibility settings to open Mika. |
| 配对后无障碍还是没打开 | 等几秒，Mika 会自己打开；还不行就按上一行手动打开。 |
| When turning on accessibility, it prompts "The application blocks the permission request" | First close the floating windows or bubbles (chat bubbles, floating balls, etc.) of other apps, and then return to the accessibility settings to open Mika. |
| Stuck, none of the above can match | Click "Copy Diagnostic Information" at the bottom of the wizard (it's also in the step where the error occurred when it failed; it can also be found in About Mika › Feedback), take a look at the content and click "Copy" or "Share" to send it to the author (WeChat or GitHub issue). It contains the version, model, status of each step and the cause of the latest error. It does not include API Key, chat content and screen content. |

## Set up but not working well: run the compatibility self-check

配对、连接都成功了，任务却打不开 App、点不动、过一会儿就卡住？打开 设置 › 手机操作 › **兼容性自检**，点「开始自检」。大约 1 分钟，Mika 在自己的虚拟屏上打开它自己的测试页和系统设置（只看不点），试一遍读屏、点按、打字、滚动和返回，再查内置浏览器和沙箱；不会操作你的其他 App，不改设置，不联网。检查时请停留在这一页。

Each check shows pass, partial, failed or skipped, and the ones that didn't pass say why and what to do next. When it finishes, tap "Report on GitHub": the report is copied and the "Device compatibility report" issue page opens; paste the report into "Self-check report" and submit. The report only has the phone model, system version and the result of each check, with no accounts, app lists or your content. You can read it before posting.
