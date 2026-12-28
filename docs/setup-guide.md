# Setting up phone control, step by step

This guide walks you through "Set up phone control" in Claire. No technical knowledge needed; just follow along. It takes about 3 to 5 minutes.

## Before you start

- **What you need**: an Android phone running Android 12 or later (Claire installs on Android 11 but can't use apps there; Android 14 or later recommended), connected to any Wi-Fi network (internet access not required, just being connected is enough).
- **Why this is needed**: Claire uses apps for you on an invisible "background screen", so you can keep using your own screen. To do that, Claire borrows Android's built-in "Wireless debugging" to start a small built-in helper.
- **Everything happens on the phone**: no computer, no cable.
- **You do it once**: after pairing once, Claire connects by itself. Even if the system later turns wireless debugging off, Claire turns it back on, with your permission.
- **Optional**: web, files and chat work without it. You only need it for tasks that use apps on your phone.

- **What you need**: A mobile phone running Android 12 or above (Android 10 and 11 can install Claire, but cannot operate the app; Android 14 and above are recommended), connected to any Wi-Fi (it doesn’t need to be able to access the Internet, just be connected).
- **Why this step**: Claire clicks the app for you on an invisible "background screen", and you still use your own screen. To do this, Claire needs to use Android's own "wireless debugging" to activate a built-in assistant.
- **All done on your mobile phone**: No computer or data cable required.
- **Only do it once**: After pairing once, Claire will connect by itself; even if the system turns off wireless debugging in the future, Claire will turn it back on with your permission.
- **Can be used without setting up**: Searching information on the Internet, processing files, and chatting will not be affected; you only need it when you want to operate the mobile app.

## Where to find the wizard

- The first time you open Claire, "Set up phone control" is the last step after setting up a model.
- If you tapped "Not now" back then, that's fine: open Claire's Settings and tap the notice in the status card at the top, or go to Settings › Phone control › Pair again.
- If a task needs your phone before you've set it up, a line appears in the chat; tap "Open Settings".

- The first time you open Claire, the last step after setting up a model is "Set up phone control".
- If you tapped "Not now" back then, that's fine: open Claire's Settings and tap the notice in the status card at the top to get there; or go to Settings › Phone control and tap "Wireless debugging" under "Connection method" to pair.
- If a task needs your phone before you've set it up, a line also appears in the conversation; just tap "Go to settings".

When Claire recognizes this phone's system settings, you only need to turn on accessibility; Claire will tap the rest for you, see "[Enable accessibility first, then Claire will tap for you](#turn-on-accessibility-first-and-claire-will-tap-for-you)" below. When it doesn't recognize them, or you choose manual setup, the wizard is a numbered checklist; do steps 1 to 6 yourself. **Completing a step checks it automatically**; Claire checks the system switches itself, so you generally don't need to tap "Next". The current step is highlighted and has a button; tapping it jumps straight to the corresponding settings page in the system; when you're done, press Back to return to Claire.

Some mobile phones cannot read these switches, or cannot read them accurately: Claire is still stuck at this step even though it is turned on. At this time, just click "Open, Next" below this step to continue. The wizard will not get you stuck. In the end, the pairing and connection are successful: if it is connected, it is set up. You can click on the steps that have been checked to go back and redo them.

<!-- Screenshot: Six-step checklist for the "Set up phone operations" wizard -->

## Turn on accessibility first, and Claire will tap for you

When Claire recognizes this phone's system settings (stock Android, as well as vendor systems that have been individually adapted), the wizard does not show a checklist at first; it has only one screen, "Let Claire operate apps on the phone", and one button, "Turn on accessibility": **you only need to turn on accessibility; Claire will tap the rest for you**.

1. Tap "Turn on accessibility", find Claire in the system's accessibility settings, turn on the switch and confirm, then press Back to return to Claire. If the switch is greyed out or shows "Restricted settings", tap "Can't open it? First allow restricted settings in App info" on the start screen, or follow the "If you must turn it on manually now" method in step 3.
2. Return to Claire, see "Accessibility is on", and tap "Start automatic setup".
3. The page changes to "Setting up", checking off items one by one: Developer options, USB debugging, Wireless debugging, Pair and connect. Claire turns on these switches itself, then opens the "Pair device with pairing code" pairing window, reads the pairing code, and completes pairing. "Claire is operating…" appears at the bottom of the screen; don't tap the screen at this time.
4. The confirmation that pops up from the system requires you to click on it yourself, such as verifying the lock screen password, "Allow USB debugging?", and whether to allow wireless debugging on this network (remember to check "Always allow use of this network"). When "Please confirm the system prompt" is displayed at the bottom of the screen, it is waiting for you to click.
5. After pairing, Claire will connect by itself. When you see "Mobile phone operation is ready", it is complete.

Next, one of three outcomes will occur:

- **Set up**: when you see "Phone control is ready", tap "Get started" (or "Done" if you came from Settings).
- **Could not complete automatically**: when Claire gets stuck partway (for example, the settings page differs from what it recognizes), it returns to Claire and shows "Could not complete automatically; tap the rest yourself." along with the manual setup checklist; completed items are already checked, and you can finish the rest according to the instructions for the corresponding step below. "Try automatic setup again" at the bottom lets Claire try again.
- **This phone has no "Wireless debugging"**: Claire turns on Developer options and USB debugging and then stops, returning to Claire and showing "Start once with a computer": connect to a computer with a data cable, copy the command on the page and run it once on the computer, and when the phone asks "Allow USB debugging?", check "Always allow". After it runs, the page changes to ready by itself. See "[Another way: start with a computer](#another-way-start-it-from-a-computer-usb-cable)" below for details.

If you return to Claire during automatic setup, the page stays at "Start automatic setup"; tap it to continue, and steps already done are skipped. If you tap "Stop, set up manually" while setting up, or tap "Manual setup" in the "⋯" menu at the top right, it switches to doing steps 1 to 6 below yourself.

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
- Prompt "already in developer mode": it means it has been opened before, go back to Claire directly.
- It is clearly open, but Claire is still stuck at this step: click "Opened, Next" to continue.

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
- It is clearly open, but Claire is still stuck at this step: click "Opened, Next" to continue.

## Step 3: Turn on Claire's accessibility (we suggest skipping this)

> This step refers to when Claire cannot recognize the system settings of this phone and the accessibility is in step 3. When accessibility is in the first step, see "Enable accessibility first, then Claire will help you".

**Suggestion: Just click "Skip"**, it is the button at the top of this step.

Why we suggest skipping:

- After pairing is complete, Claire turns on its accessibility service **by itself**; you don't need to find it in the system.
- It is easy to get stuck if you open it by yourself: If Claire is not installed from the app store (such as the installation package downloaded from the web), Android will mark accessibility as "restricted settings" and will not allow you to open it directly. If you open it yourself after pairing with Claire, you will not encounter this limitation.

The only cost of skipping: in the next steps you type the 6-digit pairing code yourself once (it's easy, see step 5).

<!-- Screenshot: Accessible one-step "skip" button -->

**If accessibility is already on**: this step ticks itself off and Claire reads the pairing code by itself, which is even easier.

**If you must open it manually now**: Click "Open", find Claire in the list, turn on the switch and confirm. If the switch is grayed out or prompts "Restricted Settings":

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
- The switch is clearly on, but Claire is still stuck at this step: some mobile phones cannot read the switch, so click "Turn on, next step" to continue.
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

Claire's wizard will display a prompt "Wait a few seconds after seeing the pairing code, Claire will read it out by itself." Stop on the pairing window **wait a few seconds**, Claire will read out the pairing code by itself and complete the pairing, and the window will close by itself.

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

- Allow Claire to send notifications first. If not allowed, there will be a prompt and a "Allow Notification" button in the wizard.
- If an orange prompt appears in the wizard, the notifications saying "You need to handle" and "Task Result" will not pop up: this refers to notifications in future tasks and has nothing to do with pairing. You can click "Open", or you can leave it alone.
- The number you filled in is not a 6-digit number: the notification immediately prompts "You need to fill in a 6-digit number, fill it in again." The input box is still there and will not be used for testing.
- The code is incorrect or expired: The notification prompts "The pairing code is incorrect or expired: Click "Pair device with pairing code" again in the pairing window to get a new code and fill it in again." The input box is still there, fill it in directly after getting the new code. The same applies if the pairing window has been closed: Go back to "Wireless Debugging" and click "Pair Device Using Pairing Code" again, a **new** pairing code will appear, fill in the new one.
- I really can't find the notification: There is "Manually enter the pairing code" in the Claire wizard. However, returning to Claire will close the pairing window, so you need to use **split screen**: display the pairing window while filling in Claire. In case Claire hasn't found the pairing window yet, it will ask for one more number - the string of numbers after the colon in the "IP address and port" in the pairing window.

**How to tell it worked**: back in Claire, step 5 shows "Paired".

There is no "next step" to this step: the match must actually be made. When neither notification nor automatic code reading works, use the "manually enter the pairing code" mentioned above.

## Step 6: Connect automatically

This step doesn't require you to do anything. Once paired, Claire will connect and be ready on its own, usually within seconds. When you see "Mobile phone operation is ready", you are done.

<!-- Screenshot: The wizard displays "Mobile phone operation is ready" -->

If you skipped step 3, Claire now turns on its own accessibility service. You can see Claire switched on in the system's Accessibility settings.

To find the Wireless debugging port, Claire first tries the one it used last time, the one the system reports and the one announced on the local network. If none of these works (some routers block those announcements), it searches this phone itself; the wizard shows "Looking for the Wireless debugging port on this phone…" for up to about ten seconds. It only looks at this phone, never at other devices on the same Wi-Fi.

If it still can't find it, the "Connect automatically" step shows "Enter the Wireless debugging port": open the system's "Wireless debugging" page, look at the "IP address & port" line, enter **the number after the colon** (for example `41235` in `192.168.1.5:41235`) and tap "Connect". Claire remembers it once connected. The number changes when you turn Wireless debugging off and on; Claire can usually find the new one by itself, otherwise just enter it again.

While connecting and after a failed connection, "Not now" is always at the bottom, so you can leave at any time and continue later from Settings.

If pairing or connecting fails, Claire uses what it could read to say which earlier step is the most likely cause (for example "“Wireless debugging” seems to be off" or "This phone doesn’t let Claire read the “Wireless debugging” switch"), with a button such as "Back to “Turn on Wireless debugging”" that takes you back to redo that step.

## Another way: start it from a computer (USB cable)

If wireless pairing doesn't work (some vendor ROMs have no working "Wireless debugging" at all), or you'd like an AI agent on your computer to set things up, you can start the same built-in helper from a computer with adb over a USB cable. Both wireless pairing and USB startup provide the adb shell identity that the helper needs. USB debugging already provides that identity, so if the system has removed the "Wireless debugging" entry, there is no need to keep looking for a pairing page or code.

1. Open Claire once on your phone (Claire will prepare the startup files).
2. After completing steps 1 and 2 (developer options, USB debugging), connect to the computer with a data cable; click "Allow" when asked on the phone whether to allow USB debugging. System security confirmation needs to be clicked by yourself, not by tools simulating clicks.
3. Run on the computer (when connecting multiple devices, add `-s <serial number>` after each `adb`):

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/usb-start.sh
```

4. After seeing `Claire helper starting...`, the phone will ask "Allow USB debugging?" again: **Check "Always Allow" and click "Allow"**. This is Claire's permission to launch the assistant herself after being requested natively on the phone.
5. Return to Claire, and "Mobile Operation" shows that it is ready.

The `adb tcpip 5555` in the first half of the command allows the phone to open an adb port on the local machine and keep it open until the next restart; after step 4 is allowed, ** until the phone restarts, if the assistant stops or Claire is updated, Claire will restart it by itself through this port, without plugging in any more**. This port is only for Claire to use on the mobile phone itself, and does not require a computer to connect to the mobile phone through the network. What really matters is that this command is run as an adb shell, not necessarily a computer: if there is already another channel on the phone that can run adb commands as a shell, you can use it to run the same script.

The wizard will not always show this path: when needed, "Wireless debugging cannot be turned on on this phone? Use a computer to start it instead" will appear in the current step, with the same command and "Copy" button. The necessary situation is: the phone does not have wireless debugging, you clicked "Can't find wireless debugging?" in step 4, pairing or connection failed, or in steps 4 and 5 (when the pairing window has not been found), "automatic connection" stopped for about 45 seconds and there was no progress.

Good to know:

- **Run it again after restarting the phone. ** After restarting, the local port is closed and the assistant is gone. When wireless debugging is not paired, Claire cannot get up by itself. It will display "Mobile Assistant has stopped", and directly give this command and "Copy" button in "Set Mobile Operation", and will not let you go to wireless debugging again. After restarting, open Claire first (it will prepare the startup files again), then plug in the cable and run the same command.
- When the mobile phone has "wireless debugging" available, after pairing once (steps 4 and 5), Claire can connect back by itself after restarting, without having to connect to the computer. If the phone does not have it, you can only run the command after restarting each time.
- After starting with this path, steps 4 and 5 in the wizard will be marked as "skipped"; when the assistant is connected, it will not prompt you to turn on wireless debugging.
- When prompted with `Claire helper did not start` or `is not running`, open Claire once and then run the same command.
- When "Allow" is not clicked in step 4, or the `adb tcpip` in the command fails, the assistant can still be started, but there is no self-restart as mentioned above: when it stops, just plug in and run the command again.
- The file used for startup only contains a one-time password when the assistant is not connected, and it is invalid after being used once; when the assistant is connected, the file only has the sentence "already running".

## Rooted phone: start it with root

When the phone has been rooted (`su` can be found), you can directly use root to start the same built-in assistant without pairing or using a computer. The Root entry will be displayed in Settings › Advanced only after Claire detects `su`:

1. Go to Settings › Advanced › Root, click on the line "Start Phone Assistant with root" to explicitly allow Claire to use root.
2. When the system pops up a root authorization request, allow Claire.
3. "Mobile operation" shows that it is ready. After authorization, there is no switch for root startup, and it will automatically be used first.

Good to know:

- **It will recover by itself after restarting. ** After the phone is restarted and the assistant is stopped, Claire will start it by itself using root without pairing or computer.
- **The assistant's permissions remain unchanged. ** The assistant launched as root still runs in the same restricted identity as wireless debugging and computer startup, and Claire can do the same things as the other two methods.
- **No sudden request for authorization when opening the app. ** You need to confirm personally for the first time; when you refuse or no one responds, Claire will not pop up the box repeatedly. The Root settings will explain, click on that line and ask again.
- ** Fallback when authorization is revoked or root is unavailable. ** When paired for wireless debugging or USB booting, still start and restore in the original way; otherwise the Root settings will indicate that re-authorization or a different boot method is required.
- Some root managers do not allow ordinary apps to see `su` by default: If you cannot see this entry, first allow Claire in the root manager.
- **Root command (optional, turned off by default)**: There is also "Allow Claire to execute root commands" on the same page. After opening and confirming the risk, if what you want it to do really requires root (such as reading data from other apps, organizing system files), Claire can use root to run commands. Root commands can modify or delete anything on your phone. Turning on this item will count as your authorization: Claire will no longer ask you one by one when running root commands; only scheduled tasks such as tasks where you are not present will not run root commands that modify or delete things, and read-only commands (listing directories, viewing files, and checking databases) will run as usual. Don't open it if you don't need it.

## Phones with Shizuku installed: Launch with Shizuku

When Shizuku is already installed and running on your phone, you can use it to start the same built-in assistant, with no pairing and no computer. In Settings › Phone Operation, under "Connection method":

1. Tap the "Shizuku" row and allow Claire in Shizuku's pop-up; once it shows "Running · Authorized", you're set. If it isn't running yet, tapping it opens Shizuku; if it isn't installed yet, tapping it opens the installation and startup guide.
2. No need to choose a startup method: when Shizuku is ready, Claire automatically prefers it and only falls back to wireless debugging if it can't be used.

Things to know:

- After starting with Shizuku, it can be used under Wi-Fi or mobile data, and no wireless debugging is required.
- **Claire won't activate Shizuku on her own. ** After restarting the phone, please open Shizuku to start it, and Claire will reconnect by itself. If your mobile phone can only use wireless debugging when starting Shizuku, just turn on wireless debugging when starting Shizuku.
- If you see "Shizuku not installed", "Shizuku not running" or "Shizuku authorization required", follow the prompt; when Shizuku is unavailable, Claire switches to wireless debugging on its own.

---

## After setup

- **Please keep USB debugging on**. Mobile phone operation will stop after turning it off.
- **Wireless debugging may be turned off by the system**: Android turns it off after disconnecting from Wi-Fi, switching Wi-Fi, or restarting the phone. This is normal; Claire doesn't need it most of the time, and only needs it on when restarting the built-in assistant (for example after a phone restart or a Claire update). Claire will turn it back on by itself when connected to Wi-Fi, with no need to enter the pairing code again.
- **First time on a new Wi-Fi**: The system has not yet allowed wireless debugging on this network and Claire cannot open it. At this time, please open "Wireless Debugging" by yourself, check "Always allow use of this network" in the pop-up box, and click "Allow". Don’t worry about it on this Wi-Fi in the future.
- **Want to start over**: go to Settings › Phone Operation and tap "Wireless debugging" under "Connection method" to pair again.
- **Don't want to use it anymore**: go to the system's Wireless debugging › Paired devices and remove Claire.

## Troubleshooting

| Symptom | What to do |
|---|---|
| Cannot find "Developer Options" | Do step 1 first (click "Build Number" 7 times in "About Phone"). After opening, the original version of Android is in Settings › System › Developer Options; other phones may be in "More Settings" and other places, search for "Developer Options" in the settings. |
| Cannot find "Version Number" | Scroll down in "About Phone"; some phones are in "Software Information" and "Version Information". Or search for "version number" in settings. |
| Turn the wireless debugging switch on and then turn it off | Confirm that you are connected to Wi-Fi; click "Allow" in the inquiry box that pops up when you turn it on, and check "Always allow this network to be used." After changing Wi-Fi, allow it again on the new network. |
| I don’t see Claire’s pairing notification | First make sure that Claire is allowed to send notifications and that the “pairing” notification is not turned off (the wizard will prompt and give a button); pull down the notification bar from the top of the screen to find it; if it still doesn’t exist, use “Manually enter the pairing code” in the wizard to coordinate with split screen. |
| The pairing notification only appears in the notification bar and does not pop up at the top of the screen | The "pairing" notification has been adjusted not to pop up. Click "Open" in the wizard and turn on "Pop up on screen" in the system settings; you can also pull down the notification bar to fill it in without turning it on. |
| Prompt "The pairing code is incorrect or expired" | The code will be changed every time the pairing window is opened. Return to "Wireless Debugging", click "Pair Device Using Pairing Code" again, and fill in the new 6-digit number. |
| Prompt "The pairing window is closed" | The pairing window should always be open when filling in the code: do not switch to the app, do not press return, and do not lock the screen. Reopen the pairing window and fill it out again. |
| Pairing was successful, but "Automatic Connection" failed | Make sure "Wireless Debugging" is still on, the phone is connected to Wi-Fi, and then click "Retry". If it still doesn't work, click "Repair". When the wizard points out a potentially problematic step, click "Back to "..." to go back and redo it. |
| Always stuck at "Automatic Connection"/Cannot find the port for wireless debugging | Turn off and on "Wireless Debugging" and click "Retry"; switch to a mobile hotspot or home Wi-Fi (some routers prevent devices from discovering each other); or fill in the number after the colon of "IP address and port" on the "Wireless Debugging" page in "Fill in the port for wireless debugging" and click "Connect". |
| The switch is clearly turned on, but the wizard still stops at that step | Some mobile phones cannot read the switch accurately, so click "Turn on, next step" to continue; in the end, the pairing and connection will be successful. |
| Prompt "This Wi-Fi does not allow wireless debugging yet" | Open "Wireless Debugging" personally, check "Always allow use of this network" in the pop-up box and click "Allow". |
| Prompt "Not connected to Wi-Fi" | Connect to any Wi-Fi (does not need to be able to access the Internet), Claire will restore itself. |
| Prompt "Pairing failed" | Pair again. Turn on "Disable adb authorization timeout function" in the developer options, and it will no longer fail in the future. |
| Prompt "Mobile Assistant has stopped" | The assistant is started using the USB boot command and will not come back after the phone is restarted. First open Claire, then plug it in and run [start command](# Another way to start usb-data cable with computer) (you can copy it in "Set Phone Operation"). When the phone pops up "Allow USB debugging?", check "Always Allow" and click "Allow". When the mobile phone has "wireless debugging" available, it can also be paired once, and it will automatically resume after restarting. |
| Prompt "Root authorization denied" or "Root did not respond" | Go to Settings › Advanced › Root, click the line "Start Mobile Assistant with root" and request again, and allow Claire in the authorization request that pops up in the system. When root boot is unavailable, paired wireless debugging continues to be used. |
| Prompt "root is no longer available" | `su` cannot be found on the phone. Use wireless debugging pairing or computer startup instead; Claire will fall back to wireless debugging on its own when paired. |
| Claire's switch in Accessibility is grayed out / prompts "restricted settings" | Recommended approach: Skip this step, Claire will turn on by itself after pairing. If you want to open it manually: first try to open it once but it is blocked, then go to Settings › Applications › Claire, upper right corner ⋮ › Allow restricted settings, then go back to accessibility settings to open Claire. |
| Accessibility still isn't on after pairing | Wait a few seconds; Claire will turn it on by itself. If it still doesn't work, turn it on manually as described in the previous row. |
| When turning on accessibility, it prompts "The application blocks the permission request" | First close the floating windows or bubbles (chat bubbles, floating balls, etc.) of other apps, and then return to the accessibility settings to open Claire. |
| Stuck, none of the above can match | Click "Copy Diagnostic Information" at the bottom of the wizard (it's also in the step where the error occurred when it failed; it can also be found in About Claire › Feedback), take a look at the content and click "Copy" or "Share" to send it to the author (WeChat or GitHub issue). It contains the version, model, status of each step and the cause of the latest error. It does not include API Key, chat content and screen content. |

## Set up but not working well: run the compatibility self-check

Pairing and connection both succeeded, but tasks can't open apps, taps don't work, or it gets stuck after a while? Open Settings › Phone Operation › **Compatibility self-check** and tap "Start self-check". It takes about 1 minute: Claire opens its own test page and system settings on its own virtual screen (only looking, not tapping), tries screen reading, tapping, typing, scrolling and going back, then checks the built-in browser and sandbox; it won't touch your other apps, won't change settings, and won't use the network. Please stay on this page while the check runs.

Each check shows pass, partial, failed or skipped, and the ones that didn't pass say why and what to do next. When it finishes, tap "Report on GitHub": the report is copied and the "Device compatibility report" issue page opens; paste the report into "Self-check report" and submit. The report only has the phone model, system version and the result of each check, with no accounts, app lists or your content. You can read it before posting.
