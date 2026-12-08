# Setting up phone control, step by step

This guide walks you through "Set up phone control" in Claire. No technical knowledge needed; just follow along. It takes about 3 to 5 minutes.

## Before you start

- **What you need**: an Android phone running Android 12 or later (Claire installs on Android 11 but can't use apps there; Android 14 or later recommended), connected to any Wi-Fi network (internet access not required, just being connected is enough).
- **Why this is needed**: Claire uses apps for you on an invisible "background screen", so you can keep using your own screen. To do that, Claire borrows Android's built-in "Wireless debugging" to start a small built-in helper.
- **Everything happens on the phone**: no computer, no cable.
- **You do it once**: after pairing once, Claire connects by itself. Even if the system later turns wireless debugging off, Claire turns it back on, with your permission.
- **Optional**: web, files and chat work without it. You only need it for tasks that use apps on your phone.

- **要什么**：一台安卓 12 及以上的手机（安卓 10、11 能装 Mika，但不能操作 App；推荐安卓 14 及以上），连着任意一个 Wi-Fi（不用能上网，连上就行）。
- **为什么要这一步**：Mika 在一块看不见的「后台屏」上替你点 App，你照常用自己的屏幕。要做到这一点，Mika 需要借用安卓自带的「无线调试」启动一个内置的小助手。
- **全在手机上完成**：不需要电脑，也不需要数据线。
- **只做一次**：配对一次之后，Mika 会自己连接；以后就算系统把无线调试关了，Mika 也会在你允许的前提下把它重新打开。
- **不设置也能用**：上网查资料、处理文件、聊天都不受影响；只有要操作手机 App 时才需要它。

## Where to find the wizard

- The first time you open Claire, "Set up phone control" is the last step after setting up a model.
- If you tapped "Not now" back then, that's fine: open Claire's Settings and tap the notice in the status card at the top, or go to Settings › Phone control › Pair again.
- If a task needs your phone before you've set it up, a line appears in the chat; tap "Open Settings".

The wizard is a numbered checklist of six steps. **Each step ticks itself off when it's done**: Claire checks the system switches by itself, so you usually don't need to press "Next". The current step is highlighted and has a button that takes you straight to the right system settings page; when you're done there, press Back to return to Claire.

向导是一张有编号的清单，一共六步。Mika 认得这台手机的系统设置时，大部分步骤由 Mika 替你点，见下面的「[先开无障碍，后面 Mika 帮你点](#先开无障碍后面-mika-帮你点)」；认不出时，按第 1 到第 6 步自己做。**做完一步会自动打勾**，Mika 会自己检查系统开关，一般不需要点「下一步」。当前这一步会亮起并带一个按钮，点它会直接跳到系统里对应的设置页；做完后按返回键回到 Mika 就行。

有的手机读不到、或读不准这些开关：明明打开了，Mika 还停在这一步。这时点这一步下面的「已打开，下一步」继续就行，向导不会把你卡住。最后以配对、连接成功为准：连上了就算设置好了。已经打勾的步骤可以点一下，回去重做。

<!-- 截图：「设置手机操作」向导的六步清单 -->

## 先开无障碍，后面 Mika 帮你点

Mika 认得这台手机的系统设置时（安卓原版，以及已经单独适配过的厂商系统），清单的顺序会变：**「打开无障碍」排到第一步**，打开后，后面几步由 Mika 替你点。

1. 在「打开无障碍」这一步点「去打开」，在系统的无障碍设置里找到 Mika，打开开关并确认。开关是灰的、或提示「受限制的设置」时，按第 3 步里「如果你一定要现在手动打开」的办法处理。
2. 回到 Mika，看到「Mika 的无障碍已打开。」，点「已打开，下一步」。
3. Mika 接着自己打开开发者选项、USB 调试和无线调试，再打开「使用配对码配对设备」的配对窗口，读出配对码完成配对。屏幕下方会显示「Mika 正在操作…」，这时不要去点屏幕。
4. 系统弹出的确认要你亲手点，比如验证锁屏密码、「允许 USB 调试吗？」、是否允许在此网络上使用无线调试（记得勾上「始终允许使用此网络」）。屏幕下方显示「请确认系统提示」时，就是在等你点。
5. 配对好后 Mika 会自己连上，看到「手机操作已就绪」就完成了。

这时清单里几步的按钮也会变：开发者选项一步是「自动打开」（旁边有「我自己来」），无线调试和配对两步是「打开配对窗口」，点了都由 Mika 去做。

Mika 中途点不下去时（比如设置页和它认得的不一样），会回到 Mika，显示「没能自动完成，请手动操作。」，清单停在没做完的那一步，按下面对应那一步的说明自己做就行。

不想让 Mika 代点：在「打开无障碍」这一步点「跳过，自己设置」，再按下面第 1 到第 6 步自己做。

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

- 找不到「版本号」：有的手机放在「关于手机」里面的「软件信息」或「版本信息」里。也可以在设置里搜「版本号」。
- 点了没反应：要连续点，中间不要停太久。
- 提示「已处于开发者模式」：说明之前开过了，直接回 Mika。
- 明明开了，Mika 还停在这一步：点「已打开，下一步」继续。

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

- 找不到「开发者选项」：安卓原版在 设置 › 系统 里面；有的手机放在「更多设置」「其他设置」里。在设置里搜「开发者选项」最快。
- 以后请**一直开着** USB 调试，关掉后手机操作会停下。
- 明明开了，Mika 还停在这一步：点「已打开，下一步」继续。

## Step 3: Turn on Claire's accessibility (we suggest skipping this)

> 这一步说的是 Mika 认不出这台手机的系统设置、无障碍排在第 3 步的时候。无障碍排在第一步时，见上面的「先开无障碍，后面 Mika 帮你点」。

**建议：直接点「跳过」**，它就是这一步最上面那个按钮。

Why we suggest skipping:

- 配对完成后，Mika 会**自己**把它的无障碍服务打开（设置 › 高级 › 恢复与修复 里的「替我打开无障碍」默认就是开着的），你不用去系统里找。
- 自己打开反而容易卡住：如果 Mika 不是从应用商店装的（比如从网页下载的安装包），安卓会把无障碍标成「受限制的设置」，不让直接打开。由 Mika 配对后自己打开，就不会遇到这个限制。

The only cost of skipping: in the next steps you type the 6-digit pairing code yourself once (it's easy, see step 5).

<!-- 截图：无障碍一步的「跳过」按钮 -->

**If accessibility is already on**: this step ticks itself off and Claire reads the pairing code by itself, which is even easier.

**如果你一定要现在手动打开**：点「去打开」，在列表里找到 Mika，打开开关并确认。如果开关是灰的、或提示「受限制的设置」：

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

- 开关打开后自己又关了：多半是没连 Wi-Fi，或者在弹框里没点「允许」。连上 Wi-Fi 再开一次。
- 开关明明开着，Mika 还停在这一步：有的手机读不到这个开关，点「已打开，下一步」继续。
- 开发者选项里根本没有「无线调试」：点这一步里的「找不到无线调试？」，改用电脑启动（见下文[另一种办法](#另一种办法用电脑启动usb-数据线)）。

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

Mika 的向导会显示提示「看到配对码后稍等几秒，Mika 会自己读出来。」停在配对窗口上**等几秒**，Mika 会自己读出配对码并完成配对，窗口会自己关掉。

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

- 先允许 Mika 发通知。没允许的话，向导里会有提示和「允许通知」按钮。
- 向导里如果出现一条橙色提示，说「需要你处理」和「任务结果」的通知不会弹出：这说的是以后任务里的通知，和配对无关。可以点「去打开」，也可以先不管。
- 填的不是 6 位数字：通知马上提示「要填 6 位数字，再填一次」，输入框还在，不会拿去试。
- 码不对或过期了：通知提示「配对码不对或已失效：在配对窗口重新点「使用配对码配对设备」拿新的码，再填一次」，输入框还在，拿到新码直接填。配对窗口已经关了也一样：回到「无线调试」再点一次「使用配对码配对设备」，会出现**新的**配对码，填新的。
- 实在找不到通知：Mika 向导里有「手动输入配对码」。不过回 Mika 会让配对窗口关掉，所以要用**分屏**：一边显示配对窗口，一边在 Mika 里填。万一 Mika 还没找到配对窗口，它会多要一个数字——配对窗口里「IP 地址和端口」冒号后面的那串数字。

**How to tell it worked**: back in Claire, step 5 shows "Paired".

这一步没有「下一步」：配对要真的做成。通知和自动读码都不行时，用上面说的「手动输入配对码」。

## Step 6: Connect automatically

这一步不用你做任何事。配对好之后，Mika 会自己连上并准备好，一般几秒钟。看到「手机操作已就绪」就完成了。

<!-- 截图：向导显示「手机操作已就绪」 -->

If you skipped step 3, Claire now turns on its own accessibility service. You can see Claire switched on in the system's Accessibility settings.

To find the Wireless debugging port, Claire first tries the one it used last time, the one the system reports and the one announced on the local network. If none of these works (some routers block those announcements), it searches this phone itself; the wizard shows "Looking for the Wireless debugging port on this phone…" for up to about ten seconds. It only looks at this phone, never at other devices on the same Wi-Fi.

If it still can't find it, the "Connect automatically" step shows "Enter the Wireless debugging port": open the system's "Wireless debugging" page, look at the "IP address & port" line, enter **the number after the colon** (for example `41235` in `192.168.1.5:41235`) and tap "Connect". Claire remembers it once connected. The number changes when you turn Wireless debugging off and on; Claire can usually find the new one by itself, otherwise just enter it again.

While connecting and after a failed connection, "Not now" is always at the bottom, so you can leave at any time and continue later from Settings.

If pairing or connecting fails, Claire uses what it could read to say which earlier step is the most likely cause (for example "“Wireless debugging” seems to be off" or "This phone doesn’t let Claire read the “Wireless debugging” switch"), with a button such as "Back to “Turn on Wireless debugging”" that takes you back to redo that step.

## Another way: start it from a computer (USB cable)

If wireless pairing doesn't work (some vendor ROMs have no working "Wireless debugging" at all), or you'd like an AI agent on your computer to set things up, you can start the same built-in helper from a computer with adb over a USB cable. Both wireless pairing and USB startup provide the adb shell identity that the helper needs. USB debugging already provides that identity, so if the system has removed the "Wireless debugging" entry, there is no need to keep looking for a pairing page or code.

1. 在手机上打开 Mika 一次（Mika 会准备好启动用的文件）。
2. 做完第 1、2 步（开发者选项、USB 调试），用数据线连上电脑；手机上问要不要允许 USB 调试时点「允许」。系统安全确认要由你亲手点，不要让工具模拟点击。
3. 在电脑上运行（连了多台设备时，在每个 `adb` 后面加上 `-s <序列号>`）：

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/usb-start.sh
```

4. 看到 `Mika helper starting...` 后，手机上会再弹一次「允许 USB 调试吗？」：**勾上「始终允许」再点「允许」**。这是 Mika 在手机本机请求以后自己启动助手的许可。
5. 回到 Mika，「手机操作」显示已就绪即可。

命令前半段的 `adb tcpip 5555` 让手机在本机打开一个 adb 端口，到下次重启前一直开着；第 4 步允许之后，**到手机重启前，助手停了或 Mika 更新后，Mika 都会经这个端口自己把它重新启动，不用再插线**。这个端口只给 Mika 在手机本机用，不需要电脑经网络连手机。真正要紧的是这条命令以 adb 的 shell 身份运行，不一定非得是电脑：手机上已经有别的能以 shell 身份跑 adb 命令的通道时，用它运行同一个脚本也行。

向导不会一直显示这条路：需要时，当前这一步里会出现「这台手机打不开无线调试？改用电脑启动」，里面有同一条命令和「复制」按钮。需要的情况是：手机没有无线调试、你在第 4 步点了「找不到无线调试？」、配对或连接没成功，或者在第 4 步、第 5 步（还没找到配对窗口时）、「自动连接」停了 45 秒左右没有进展。

Good to know:

- **手机重启后要再运行一次。** 重启后本机端口关了，助手也没了；没配对过无线调试时 Mika 自己起不来，会显示「手机助手已停止」，并在「设置手机操作」里直接给出这条命令和「复制」按钮，不会再让你去找无线调试。重启后先打开一次 Mika（它会重新准备启动用的文件），再插线运行同一条命令。
- 手机有能用的「无线调试」时，配对一次（第 4、5 步）之后，重启后 Mika 就能自己连回去，不用再接电脑。没有的手机只能每次重启后再运行命令。
- 用这条路启动后，向导里第 4、5 步会标成「已跳过」；助手连着时不会提示去打开无线调试。
- 提示 `Mika helper did not start` 或 `is not running` 时，先打开一次 Mika，再运行同一条命令。
- 第 4 步没点「允许」、或命令里的 `adb tcpip` 没成功时，助手照样能启动，只是没有上面说的自己重启：它停了就插线再运行一次命令。
- 启动用的文件只在助手没连着时带一次性的口令，用过一次就作废；助手连着时文件里只有一句「已经在运行」。

## Rooted phone: start it with root

手机已经 root（能找到 `su`）时，可以不配对、不用电脑，直接用 root 启动同一个内置助手。Mika 检测到 `su` 才会在 设置 › 高级 中显示 Root 入口：

1. 到 设置 › 高级 › Root，点「用 root 启动手机助手」那一行，明确允许 Mika 使用 root。
2. 系统弹出 root 授权请求时，允许 Mika。
3. 「手机操作」显示已就绪即可。授权后 Root 启动没有开关，会自动优先使用。

Good to know:

- **重启后会自己恢复。** 手机重启、助手停了，Mika 会自己再用 root 把它启动，不用配对、不用电脑。
- **助手的权限不变。** 用 root 启动的助手仍以和无线调试、电脑启动时相同的受限身份运行，Mika 能做的事和其他两种办法一样。
- **不会在打开 App 时突然请求授权。** 首次需要你亲手确认；拒绝或没人回应时，Mika 不会反复弹框，Root 设置里会说明，点那一行再问一次。
- **授权被撤销或 root 不可用时回退。** 已配对无线调试或曾用 USB 启动时，仍按原来的方式启动和恢复；否则 Root 设置会说明需要重新授权或换一种启动方式。
- 有的 root 管理器默认不让普通 App 看到 `su`：看不到这个入口时，先在 root 管理器里允许 Mika。
- **Root 命令（可选，默认关闭）**：同一页面里还有「允许 Mika 执行 root 命令」。打开并确认风险后，你要它做的事确实需要 root 时（比如读其他 App 的数据、整理系统文件），Mika 可以用 root 跑命令。Root 命令能修改或删除手机上的任何东西。打开这一项就算你授权了：Mika 跑 root 命令时不再逐条问你；只有定时任务这类你不在场的任务，不会跑会修改或删除东西的 root 命令，只读的命令（列目录、看文件、查数据库）照常跑。不需要就别打开。

## 已装 Shizuku 的手机：用 Shizuku 启动

手机上已经装好并运行着 Shizuku 时，可以用它启动同一个内置助手，不用配对、不用电脑。在 设置 › 手机操作 里：

1. 「Shell 传输」选「Shizuku」或「自动」。「自动」在 Shizuku 就绪时优先用它，否则回退到无线调试；选「Shizuku」时不会用无线调试。
2. 在「Shizuku」一组里点「给 Shizuku 授权」，在 Shizuku 的弹框里允许 Mika。状态显示「运行中 · 已授权」就好了。还没装或没运行时，点「打开 Shizuku」或「如何启动 Shizuku」。

要知道的几点：

- 用 Shizuku 启动后，Wi-Fi 或移动数据下都能用，不需要无线调试。
- **Mika 不会自己启动 Shizuku。** 手机重启后请先打开 Shizuku 把它启动，Mika 会自己重新连上。如果你的手机启动 Shizuku 只能用无线调试，只在启动 Shizuku 时开一下无线调试就行。
- 提示「未安装 Shizuku」「Shizuku 未运行」「需要 Shizuku 授权」时，按提示处理，或者把「Shell 传输」改回「无线调试」。

---

## After setup

- **USB 调试请一直开着**。关掉后手机操作会停下。
- **无线调试可能会被系统关掉**：安卓在断开 Wi-Fi、换 Wi-Fi、重启手机后会把它关掉。这很正常，Mika 平时用不着它，只有重新启动内置助手（比如重启手机、Mika 更新之后）时才要它开着。设置 › 高级 › 恢复与修复 里的「自动打开无线调试」「重启后自动恢复」默认开着，Mika 会在连着 Wi-Fi 时替你重新打开，不用再输配对码。
- **第一次到一个新的 Wi-Fi**：系统还没允许在这个网络上无线调试，Mika 打不开它。这时请亲手打开一次「无线调试」，在弹框里**勾选「始终允许使用此网络」**再点「允许」。以后在这个 Wi-Fi 上就不用管了。
- **想重来一遍**：设置 › 手机操作 › 重新配对。
- **不想用了**：设置 › 手机操作 › 解除配对。也可以到系统的 无线调试 › 已配对的设备 里把 Mika 删掉。

## Troubleshooting

| Symptom | What to do |
|---|---|
| 找不到「开发者选项」 | 先做第 1 步（在「关于手机」里连点「版本号」7 次）。打开后，安卓原版在 设置 › 系统 › 开发者选项；别的手机可能在「更多设置」等地方，在设置里搜「开发者选项」。 |
| 找不到「版本号」 | 在「关于手机」里往下滑；有的手机在「软件信息」「版本信息」里面。或者在设置里搜「版本号」。 |
| 无线调试的开关打开后自己关掉 | 确认连着 Wi-Fi；打开时弹出的询问框要点「允许」，并勾选「始终允许使用此网络」。换了 Wi-Fi 后要在新网络上再允许一次。 |
| 没看到 Mika 的配对通知 | 先确认允许了 Mika 发通知、「配对」通知没被关掉（向导会提示并给按钮）；从屏幕顶部往下拉通知栏找；还是没有，用向导里的「手动输入配对码」配合分屏。 |
| 配对通知只在通知栏里、不在屏幕顶部弹出 | 「配对」通知被调成了不弹出。点向导里的「去打开」，在系统设置里打开「在屏幕上弹出」；不打开也能下拉通知栏去填。 |
| 提示「配对码不对或已过期」 | 每次打开配对窗口码都会换。回到「无线调试」，重新点「使用配对码配对设备」，填新的 6 位数字。 |
| 提示「配对窗口关掉了」 | 填码时配对窗口要一直开着：不要切 App、不要按返回、不要锁屏。重新打开配对窗口再填。 |
| 配对成功了，但「自动连接」失败 | 确认「无线调试」还开着、手机连着 Wi-Fi，然后点「重试」。还不行就点「重新配对」。向导指出了可能有问题的一步时，点「回到「…」」回去重做。 |
| 一直停在「自动连接」/ 找不到无线调试的端口 | 关掉再打开「无线调试」后点「重试」；换用手机热点或家里的 Wi-Fi（有的路由器拦着设备互相发现）；或者在「填无线调试的端口」里填「无线调试」页面上「IP 地址和端口」冒号后面的数字，点「连接」。 |
| 开关明明打开了，向导还停在那一步 | 有的手机读不准开关，点「已打开，下一步」继续；最后以配对、连接成功为准。 |
| 提示「这个 Wi-Fi 还没允许无线调试」 | 亲手打开一次「无线调试」，弹框里勾选「始终允许使用此网络」再点「允许」。 |
| 提示「没有连上 Wi-Fi」 | 连上任意一个 Wi-Fi（不用能上网），Mika 会自己恢复。 |
| 提示「配对失效了」 | 重新配对一次。在开发者选项里打开「停用 adb 授权超时功能」，以后就不会再失效。 |
| 提示「手机助手已停止」 | 助手是用 USB 启动命令启动的，手机重启后不会自己回来。先打开一次 Mika，再插线运行一次[启动命令](#另一种办法用电脑启动usb-数据线)（「设置手机操作」里可以复制），手机弹「允许 USB 调试吗？」时勾上「始终允许」再点「允许」。手机有能用的「无线调试」时，也可以配对一次，以后重启会自动恢复。 |
| 提示「root 授权被拒绝了」或「root 没有回应」 | 到 设置 › 高级 › Root，点「用 root 启动手机助手」那一行再请求一次，在系统弹出的授权请求里允许 Mika。Root 启动不可用时，已配对的无线调试仍会继续使用。 |
| 提示「root 不可用了」 | 手机上找不到 `su` 了。改用无线调试配对或电脑启动；已经配对时 Mika 会自己回退到无线调试。 |
| 无障碍里 Mika 的开关是灰的 / 提示「受限制的设置」 | 推荐的做法：跳过这一步，配对后 Mika 会自己打开。要手动打开的话：先试着打开一次被拦下，再去 设置 › 应用 › Mika，右上角 ⋮ › 允许受限制的设置，然后回无障碍设置打开 Mika。 |
| 配对后无障碍还是没打开 | 确认 设置 › 高级 › 恢复与修复 里「替我打开无障碍」是开着的，等几秒；还不行就按上一行手动打开。 |
| 打开无障碍时提示「应用遮挡了权限请求」 | 先关掉其他 App 的悬浮窗或气泡（聊天气泡、悬浮球等），再回无障碍设置打开 Mika。 |
| 卡住了，上面都对不上 | 点向导底部的「复制诊断信息」（失败时出错的那一步里也有；也可以在 关于 Mika › 反馈问题 里找到），看一眼内容再点「复制」或「分享」，发给作者（微信或 GitHub 问题）。里面有版本、机型、每一步的状态和最近一次出错的原因，不包含 API Key、聊天内容和屏幕内容。 |

## Set up but not working well: run the compatibility self-check

配对、连接都成功了，任务却打不开 App、点不动、过一会儿就卡住？打开 设置 › 高级 › 恢复与修复 › **兼容性自检**，点「开始自检」。大约 1 分钟，Mika 在自己的虚拟屏上打开它自己的测试页和系统设置（只看不点），试一遍读屏、点按、打字、滚动和返回，再查内置浏览器和沙箱；不会操作你的其他 App，不改设置，不联网。检查时请停留在这一页。

Each check shows pass, partial, failed or skipped, and the ones that didn't pass say why and what to do next. When it finishes, tap "Report on GitHub": the report is copied and the "Device compatibility report" issue page opens; paste the report into "Self-check report" and submit. The report only has the phone model, system version and the result of each check, with no accounts, app lists or your content. You can read it before posting.
