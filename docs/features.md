# What Claire can do, in detail

Tell Claire what you want in one sentence, and it gets it done on your phone. This page has the details behind each item under "What it can do" in the [README](../README.md).

## Saved tasks

- Long-press one of your text messages and choose “Save as task”, then edit its title and instructions. You can also add, edit, or delete tasks using the star beside the composer or “Saved tasks” in Settings.
- Choosing a task on a new chat or through the star fills the current composer for editing before sending. Existing text requires confirmation before replacement.
- While editing, place the cursor where the text should vary and choose “Add a fill-in field”, then name it (for example, “Contact” or “Time range”). Selected text can also be replaced by a field. Choosing this task asks for those values before filling the composer. Repeated names share one value, with up to 12 distinct fields.
- You can still edit before sending. Cancelling the form or draft replacement leaves the original input untouched. Entered values do not change the saved task and are requested afresh next time.
- Tasks are stored locally, preserving the previous recommended-task list. Existing tasks remain literal until “Add a fill-in field” is used. Saving, filling and selecting tasks do not call a model or execute a task.

- 长按自己发过的文字消息，选择「存为常用任务」，编辑标题和任务内容后保存；也可以在「设置 › 数据 › 常用任务」手动添加、编辑和删除。
- 点输入框旁的「＋」，进「常用」，在「常用说法」里选一条，只把内容填入当前输入框，改好后再发送；已有文字草稿时会先询问是否替换。
- 编辑时，把光标放到每次要变化的位置，点「添加填写项」，输入「联系人」「时间范围」等名称；也可以先选中要替换的文字再添加。调用时先填写这些内容，再填入当前输入框。同名项只填一次，最多 12 个不同项。
- 填写后仍可修改再发送；取消填写或取消替换草稿，都不会覆盖原输入。具体填写值不写回常用任务，下次使用重新填写。
- 列表保存在本机，沿用原来的推荐任务数据。旧任务保持原样，使用「添加填写项」后才启用填写功能。保存、填写和调用不请求模型，也不会自动执行任务。

- Long-press a text reply from Claire and choose “Save to checklist”. Create a list or select an existing one, review the complete reply, and save it as a new version. Earlier versions remain available. “Saved checklists” is also accessible from the star beside the composer.
- Choose “Add information” to put the current list and your additions into a draft update request. Send it through the existing chat flow, then long-press the complete updated reply and save it to the original checklist. There is no background overwrite or separate model call.
- “Changes and history” keeps the latest 10 versions, showing added/rewritten and removed/replaced nonempty text lines plus the saved source reply. These are text differences, not judgments about which business facts are correct. Manual edits also create versions.
- “Use next” combines your next instruction with the latest checklist in the composer. Existing drafts can be kept or replaced. The latest content can also be copied. Failed writes retain edits, and stale editors cannot overwrite newer versions.
- Up to 30 lists are stored locally with encryption, independently of conversations; titles allow 100 characters and content allows 12000. Deleting a conversation does not delete its lists. Deleting a checklist removes its history as well.

- 长按 Mika 的文字回复，选择「存为清单」，可以新建清单，也可以选择已有清单，把这份完整回复编辑后存为新版本。原来的版本保留。「＋」›「常用」里可打开「已存清单」。
- 在清单里点「补充更新」，填写新信息，会把原清单和更新要求放入当前输入框。发送后由现有聊天流程生成完整更新稿；长按更新后的回复，再选择原清单保存。清单不会在后台自动改写，也不会额外调用一个模型。
- 「变化与历史」显示最近 10 个版本，可以查看新增或改写、移除或替换的非空文字行，以及保存时的来源回复。它记录文字变化，不推断哪项业务事实正确。手动修改也会保留版本。
- 「用于下一步」填写接下来要做的事，将最新清单一起放入输入框；有草稿时可以取消或替换。也可以复制最新内容。存储失败会保留编辑，过期编辑不能覆盖较新的版本。
- 最多保存 30 份清单，每份标题最多 100 字符、内容最多 12000 字符；清单和历史加密保存在本机，独立于对话。删除对话不删除清单；在清单中删除会一并删除其历史。

- Open the star beside the composer → “Multi-step tasks” to create a task with 2–8 named steps. Edit, reorder, duplicate, or delete templates and supply requirements for each run. A running task uses an immutable template snapshot.
- Steps use the existing phone task service in sequence, each in its own conversation. Each receives the run requirements and the previous step’s text result, with instructions to inspect the current screen before acting. Previous clicks are never replayed. Results should retain information needed downstream; attachments and workspace files are not automatically passed between steps in this first version.
- Progress includes each step’s result and conversation, where you can answer questions, take over, or stop. The star remains available during execution. “Pause after this step” finishes the current step before pausing; continuing retains completed work.
- Only a successful existing outcome judgment advances automatically. Failure, cancellation, an unknown judgment, or process interruption requires review. Inspect the conversation, supply an existing result, or explicitly retry that step. Retries keep prior attempts and use new execution IDs. Potentially completed messages are never automatically resent; model-based judgments cannot guarantee exactly-once actions in external apps.
- Final text results are saved in run history and can be copied or inserted into the composer, protecting existing drafts. Run again with different requirements. Templates and history are encrypted locally; deleting a template retains its run history.
- Limits: 30 templates, 50 runs, 10 attempts per step; titles 100 characters, step instructions 2000, run requirements 4000, and results 12000. At capacity, only the oldest completed run is pruned. Oversized results require editing before continuing. One multi-step task runs at a time, using existing queueing, phone permissions, and model settings.

- 「＋」›「常用」›「流程」，创建包含 2–8 个步骤的任务。每步有名称和要求，可以调整顺序、编辑、复制或删除模板。开始执行时可填写这一次的具体要求；修改模板不影响已经开始的执行。
- 步骤按顺序交给现有手机任务服务执行，每步使用独立对话。本次要求和上一步的文字结果一起交给下一步，提示模型先检查当前页面；不会重放之前的点击。前一步结果应包含后续所需信息，首版不自动传递附件或工作区文件。
- 进度页保存每步结果和执行对话，可进入对话回答问题、接管或停止。任务运行时仍可从「＋」›「常用」›「流程」回到进度页。「此步完成后暂停」让当前步骤正常结束，再暂停；继续时保留已完成结果。
- 只有现有完成判定认为步骤已完成，才自动开始下一步。失败、取消、判定不明或进程中断会停在「待处理」：查看执行对话后，可以填写已经取得的结果继续，也可以明确重试该步。重试使用新的执行编号并保留旧尝试；不会自动重发可能已经发送的消息。完成判定仍依赖模型，不能保证外部 App 的操作绝对只发生一次。
- 最终文字结果自动保存在执行记录中，可复制或填入当前输入框；已有草稿可以取消或替换。再执行一次可使用新的本次要求。模板与运行记录加密保存在本机，删除模板不删除运行历史。
- 最多 30 个模板、50 条执行记录；历史满时只淘汰最早的已完成记录。每步最多 10 次尝试，标题最多 100 字符、步骤要求 2000 字符、本次要求 4000 字符、结果 12000 字符。过长结果需要人工整理后继续。同一时间运行一项多步骤任务；各步骤沿用已有排队、手机权限与模型设置。

## 小应用

- 跟 Mika 说「帮我做一个记账的小应用」，它会做出一个能长期用的小工具：有自己的数据和界面。在「设置 › 能力 › 小应用」里打开、新建或导入。
- 在小应用里看、点、填都不调模型。Mika 也能在对话里往里记、从里查（比如「午饭 35」记进账本），它记的可以撤销。
- 可以加数据来源（定时、网页条件、通知），自动往里记。每次修改是一个新版本，可以回到旧版本；「变化记录」里看谁改了什么。
- 可以放到桌面、钉到悬浮胶囊；可以导出成文件分享，默认不带数据，别人导入后就能用。写成脚本的动作要用 Linux 沙箱，只在 arm64 手机上能用。

## 操作任何 App，不占你的屏幕

- Opens apps on a separate background screen and reads, taps, types and scrolls there while you keep using your phone. A small live view in the chat shows what it is doing; you can close it for the current task, leaving a small button at the bottom right that turns orange when Claire needs you.
- When several tasks run at once, “Background screens” next to “Running” in the side menu lists which app each task is using and how far it got; open one to watch its live screen, tap to enlarge it and pinch to zoom.
- When two tasks need the same app, the later one can wait until the other is done with it (up to a few minutes; it shows “Waiting for another task to finish with …”). Two tasks waiting on each other are caught at once instead of hanging.
- Reads long lists and chat histories screen by screen, e.g. "summarize what my group chat talked about today".
- Works even with apps whose UI cannot be read directly (custom-drawn UI, unlabeled controls): Claire reads on-screen text with the text recognition bundled in the APK, and with a vision-capable model it can also find buttons and input fields from screenshots.
- Can share a piece of text straight into an app (to send a message or save a note); Claire still picks the recipient and taps send on that page itself.
- Recognizes the system asking "open with which app", a dual-installed app asking "which one", and one app opening another (e.g. jumping to a payment page). It carries on when it can, and stops to let you act on screen when you need to choose or handle it yourself.
- Things only you should do (logging in, verification codes, payment) trigger a notification asking you to take over: the app moves to your main screen, you finish and hand it back, and Claire re-checks before continuing.
- When a task is done, the apps Claire opened stay in the background on the page where it finished: you find them in recent apps, and the next time Claire opens one it continues from there. They never jump in front of what you are doing. An app that is playing sound or video at that moment is closed; say "keep the music playing" or "close it when you're done" and Claire does that instead.

- 在一块单独的后台屏上打开 App、读界面、点击、输入、滚动，你照常用手机；对话页上的小画面实时显示它在做什么；不想看可以把这个任务的小画面关掉，只留右下角一个小按钮，要你处理时它会变橙色。
- 几个任务同时在跑时，侧栏「进行中」旁边的「后台屏」页列出每个任务正在用哪个 App、做到哪了，点开能看它的实时画面，再点放大到整屏、双指缩放。
- 两个任务要用同一个 App 时，后来的那个可以等前一个用完再接着做（最多等几分钟，界面上写「等另一个任务用完某 App」），两个任务互相等的情况会当场认出来，不会一直卡着。
- 能逐屏读长列表和聊天记录，比如「帮我总结一下某个群今天都聊了些啥」。
- 界面读不出来的 App（自己画界面、控件没有名字）也能用：Mika 用随 APK 自带的文字识别读屏上的字；配了能看图的模型时，还能看图找按钮和输入框。
- 能把一段文字直接分享进某个 App（发消息、记笔记），收件人和发送仍由 Mika 在那一页上点。
- 系统问「用哪个 App 打开」、装了两份的 App 问「打开哪一个」、一个 App 打开另一个 App（比如跳到付款页）时，Mika 认得出来：能处理的接着做，要你选或要你亲手处理的，会停下来请你在屏幕上操作。
- 需要你亲手处理的事（登录、验证码、付款）会发通知请你接管：App 挪到主屏，你处理完交还，Mika 重新核实再继续。
- 「帮我在这个页面……」：Mika 把你屏幕上正开着的 App 接到后台屏上，停在你看的那一页接着做，你的屏幕腾出来照常用。做完后它会问你要不要把 App 放回你的屏幕。接不过来时，就照常在后台屏上打开同一个 App。
- 你自己打开 App 碰到开屏广告时，Mika 自动点「跳过」。在「设置 › 偏好 › 自动跳过开屏广告」开关，默认打开，要用到 Mika 的无障碍。
- 做完以后，Mika 打开的 App 默认留在后台、停在它做完的那一页：在最近任务里能找到，下次 Mika 再打开它也接着这一页，不会跳到你眼前。做完时正在放声音或视频的 App 会关掉；你说「让音乐接着放」或「做完就关掉」，Mika 照你说的办。

## 直接读写手机数据

不用打开 App，Mika 直接读写短信（验证码也能读）、通话记录、联系人、日历、健康数据、照片和文件、通知栏、剪贴板、位置、使用时长和系统设置；能开关 Wi-Fi、蓝牙、移动数据、勿扰，管理 App（停止、清数据、停用、卸载），发短信，录手机正在放的声音。

- 「设置 › 手机操作 › 手机数据 › 一键全部授权」由内置助手一次授好权限。删除、卸载、清数据、发短信都会先问你。
- 授不上的权限不影响原来的用法：Mika 照旧打开对应的 App 去操作。详见[手机数据](dev/phone-data.md)。

## 内置浏览器

## Claire's own pages

- With Settings › During work › "Let Claire operate its own screens" turned on (off by default), Claire can open its Settings, Browser, Memory, Scheduled tasks and other pages for you. It can also open a report, image or PDF from the workspace in Claire's built-in viewer, post a notification, or put a piece of text on the clipboard.
- After you approve it, it can also put a link or search results in your visible browser; for a site that needs a sign-in, it can open the "sign in for Claire" page so you can sign in yourself and then carry on.
- Claire never taps its own UI and cannot change its permissions, model or budget; it only opens the page, and you still do the operating.

- 「设置 › 偏好 › 任务运行 › 允许 Mika 操作自己的界面」打开后（默认关），Mika 可以把设置、浏览器、记忆、定时任务等页面打开给你看；也可以把工作区里的报告、图片、PDF 用 App 内查看器打开，发一条通知，或把一段文字放进剪贴板。
- 它也可以在你点头后，把链接或搜索结果放到你眼前的浏览器里；需要登录的网站，它能先打开「给 Mika 登录」页让你自己登录，再继续办事。
- Mika 不会点自己的界面，也不会给自己改权限、模型或预算；它只能打开页面，操作仍由你来做。

- While you are in another app, a floating Claire capsule at the screen edge shows background task progress, things that need you, and results. Tap it to add a message, answer, approve or stop. If you don't want it, open it and tap "Turn off capsule" at the bottom; you can turn it back on in Settings › Floating capsule.
- After dragging the capsule to an edge, it fades into a half circle while idle; tap to restore it. Add the Floating capsule tile in Android Quick Settings to switch it on or off. Settings › Floating capsule has optional fullscreen hiding. The expanded chat preview supports pinch resizing and size/reset buttons. See [capsule controls](dev/capsule-controls.md).
- **Double-tap the capsule** to send the screen you are looking at to Claire, e.g. "how should I reply to this" or "note this down". You can also take a screenshot from the card and add a line before sending.

- 你在别的 App 里时，屏幕边上有一颗 Mika 悬浮胶囊，显示后台任务的进展、要你处理的事和结果。
- **点一下胶囊**，沿胶囊所在那一边展开一圈扇形入口，从上到下是：
  - 「看进度」「看结果」：有任务在跑或刚办完时才出现，点了打开那件事的卡片，可以插话、停止或看结果；后台网页在跑、有新提醒时换成「看后台网页」「看提醒」。
  - 「问这一屏」：点一下把你正在看的这一屏挂到卡片里，补一句「这个怎么回」「帮我记下来」再发。长按可以先框选一块区域，按需做马赛克、方框、圆圈、箭头和文字后再挂上，不自动发出。打字卡片里长按相机也是同样的区域截图。
  - 「说话」：点一下开始听，说完自动发出。没开语音输入时不显示。
  - 「打字」：打开卡片，直接打字。
  - 「常用任务」：列出你的常用任务，点一条直接发出；要先填空的，在卡片里填好再发。
  - 「隐藏」：关掉胶囊，之后可在「设置 › 悬浮胶囊」重新打开；打开了「允许添加到快捷设置」并放好磁贴时，也可以点快捷设置磁贴。打开的卡片底部也有「关闭悬浮胶囊」。
- 点扇形里的空白处，或再点胶囊那儿，扇形收起；这一下不会点到下面的 App。有任务在跑时，问这一屏、说话、打字、常用任务都另开一个新对话，不打断那件事。
- 有事要你处理（要确认、要回答、要你接管、要你在手机上动一下手）时，胶囊变成橙色的一行提醒，点它直接打开那件事的卡片，不经过扇形；把手机交给你时，胶囊是屏幕顶上那一条，也不出扇形。扇形开着时来了这几种事，扇形自己收起。
- 在「设置 › 悬浮胶囊 › 点开胶囊后的入口」可以拖动调整中间四个入口的顺序，也可以把任意一个换成新对话、语音通话、教 Mika、打开 Mika 或某一条常用任务；最上面的状态入口和最下面的隐藏标着「自动出现」，不能换也不能删。这一页还有「长按胶囊直接说话」开关。
- 拖动胶囊贴边后，静置会缩成半圆并变淡，点按恢复，再点展开扇形；可添加安卓快捷设置「悬浮胶囊」磁贴快速开关。在「设置 › 悬浮胶囊」可选全屏时自动隐藏，退出全屏后恢复。展开的对话页小画面支持双指缩放，也有大小和恢复按钮。详见[胶囊控制](dev/capsule-controls.md)。

## AI 接打电话

- 侧栏「AI 电话」打开电话页，分「接听」「拨打」「记录」三栏：来电时可以让 Mika 接听，也可以打开「自动接听来电」；在「拨打」里交代要办的事，Mika 用选好的 SIM 卡打出去替你说；「记录」里看每通电话的文字记录。
- 通话中对方问到只有你能答的事，Mika 会发通知「通话对方在等你回复」，你在通知里回一句，它转告对方。
- 右上角齿轮是「电话设置」：通话语音、准备清单、手机通话音频、默认拨号 SIM、通话摘要和录音，以及停用 AI 电话。
- 通话方式在「设置 › 模型 › 语音 › 通话方式」里选，应用内语音通话和 AI 电话共用；电话也可以在「电话设置 › 通话语音」里单独设：
  - **标准**（推荐）：听 → 想 → 说。先把对方的话识别成文字，用聊天模型想好回复，再合成成声音，每句要等几秒。电话里的「听」要选一个服务商的识别模型，手机自带识别听不到通话里的声音。
  - **实时（高级）**：一个实时语音模型直接听和说，反应快、能随时打断，只有少数服务商有。比如在「模型」里接了 OpenAI 的 API Key（要有 Realtime 权限），就能在「实时模型」里直接选 `gpt-realtime-2.1`，默认音色 `marin`。通话音频会发给服务商，可能产生 API 用量费用。
- 开启自动接听前，先手动接听或拨打一通测试电话，在「手机通话音频」里确认对方能听到 Mika、Mika 也能听到对方。

## Ask / Autonomous

- 在「电话设置」的「记录」一组打开「生成通话摘要、待办和消息草稿」后，AI 电话结束时会用当前主模型整理已有转写，并在同一次请求里起草一条微信跟进消息。没有转写时不生成；只有寒暄、拒绝联系或没有可跟进内容时可以没有草稿。
- 打开这通电话的记录，可查看摘要和「微信跟进草稿」，编辑保存后再复制到微信。草稿和通话记录一起加密保存在本机；不会查找联系人、打开微信或自动发送。
- 生成失败时可以在原通话记录里重试摘要。已有摘要但没有草稿时，可点「写跟进消息」手动补写；无需再次调用模型，也不会批量发送历史转写。草稿需要你核对，特别是日期、价格和双方的承诺。

## Memory

- Remembers facts, preferences and ways of doing things that you state explicitly (ways of doing things need your approval). You can view, edit and delete them. It only learns from what you yourself say, and never stores passwords, verification codes, card numbers and the like. Memory is stored encrypted on the phone.

## Talk while it works: interrupt or stop anytime

- 在对话页和语音通话里，直接跟 Mika 说就行。能马上答的，Mika 马上答；要动手的事（开 App、上网查、操作手机、发消息），Mika 说一声就去办，办着的时候可以接着聊别的。
- 在办的事看输入框上方的进度条：收起时一行，展开看每件事的每一步和用时，可以停止，也可以查看详细过程。
- 办着的时候直接说：补充或更正要求、问「办到哪了」、回答 Mika 问你的问题、说不办了，Mika 都照着做；问进度时照实情说，不编。Mika 办的是你说的那一整句原话，不改写；你没开口，它不会自己替你开始、回答或停掉一件事。
- 要你处理时，对话里出一张卡片，就在卡片上办：要你选的，点选项；要你同意一次的，点「允许这一次」或「拒绝」；要你接管的，点「我来处理」，在手机上办完点「处理好了」。
- 办好了，结果完整写在对话里；没办成，Mika 说清原因和下一步能怎么做。
- 一句话可以同时办几件。要操作手机 App 的任务各用一块后台屏，超过「设置 › 偏好 › 任务运行 › 同时操作手机的任务」上限的排队，前面的办完自动开始；只聊天、查网页的任务不占名额。
- 离开对话页时，办好的结果和没办成的原因照样写回这条对话；办完、没办成、要你处理都会发通知。
- Mika 回话用哪个模型，在「设置 › 模型 › 语音 › 通话方式」的「想」里选，聊天和通话都按这里来。「模型来源」可以选使用自定模型、使用主模型或使用轻量模型；没配轻量模型时用主模型。自定模型可以加「备援模型」，主用模型失败时按顺序接手；用主模型或轻量模型时，打开「同时使用其备援链」就沿用它在「模型」里设的备援。
- 在对话里点「＋」：「换模型」给这个对话单独选主模型，「思考程度」单独调思考强度（当前主模型有档位时才有）。只影响这个对话的下一次任务，正在跑的任务不变。
- 在一件事的详细过程里打字，是直接补给这件事：Mika 在下一步之前读到。
- 详细过程里的每一步都能点开，看这一步具体点了什么、输入了什么、结果怎样。
- 还在办也能进「运行过程」，每一步按时间往下长。
- 长按办事过程中已发送、模型还没处理的消息，可以撤回或取回编辑；编辑会保留原来的引用，输入框已有草稿时不提供编辑；带着屏幕或网页上选中文字的消息不提供编辑。
- 按停止后，Mika 会补几行交代：做了什么、看到了什么、发出了几次、哪些没做完。下次说「继续」它知道从哪接着做。

## Faster and steadier on familiar apps and websites

- 对话页输入框没在打字时，按住说话，松开后字填进输入框，改了再发，不会自动发出；任务在跑时发出去就是插话。想说完直接发，按着往上滑进「在听」卡片，变绿写「松开 发送」时松开，字接在输入框已有的字后面一起发出。再往上滑过卡片到「松开 取消」再松开，这段就不要了。
- 在别的 App 里，长按悬浮胶囊说话，松开直接发给 Mika（任务在跑时是插话，它在问你时是回答）；松在「改一改」上会打开卡片，字放在输入框里给你改。不想要长按说话，在「设置 › 悬浮胶囊 › 点开胶囊后的入口」关掉「长按胶囊直接说话」，之后长按胶囊什么都不做，扇形里的「说话」照常能用。
- 默认用手机自带的语音识别，边说边出字，不花钱。手机没有、或认不准时，在「设置 › 模型 › 语音 › 语音输入」选一个服务商的语音模型；也可以在同一页下载离线语音包，不联网也能转文字，声音不离开手机。见[模型与登录](models.md#语音转文字)。

## 朗读回答

- 在「设置 › 模型 › 语音 › 朗读回答」打开「允许 Mika 说话」，选朗读用的模型和音色；再打开「每条回答自动朗读」，Mika 每条回答写完就读出来。自动朗读默认关闭。

The apps and websites that already have usage knowledge are listed in the collapsed section under "What it can do" in the [README](../README.md) (anything not listed still works). The knowledge keeps growing and anyone can add to it: it is plain text under [`core/src/main/resources/knowledge/`](../core/src/main/resources/knowledge/) and [`core/src/main/resources/skills/`](../core/src/main/resources/skills/). [Contributions welcome](../.github/CONTRIBUTING.md).

## Batch jobs

- Batch work (e.g. greeting or applying one by one) starts right away without asking you to confirm the list first. It waits a random interval between items, and stops and tells you when the site itself says you have hit a limit.

## Everything is traceable

## 外观

- 「设置 › 偏好 › 语言与外观」里可以选跟随系统、一直浅色或一直深色，换强调色，从相册选一张背景图片；还能把 Logo 换成自己的图，悬浮胶囊和 App 里的 logo 跟着换，桌面图标不变。

## 暂停 Mika

- 想让 Mika 彻底停一阵时，在设置首页点「暂停 Mika」。暂停后，在跑和排队的任务都停下，到点的计划跳过不补，聊天、电脑和消息渠道发来的新任务一律不接；同时关掉 Mika 的无障碍和无线调试，停下手机助手。不卸载、不删除任何东西，无线调试的配对也留着，点「恢复 Mika」用它重连。

## 熟悉的 App 和网站，做得更快更稳

## Linux sandbox

- Each conversation gets a workspace that can run Python, Node and shell commands, process files you send, and save results to your phone's Download/Claire folder.
- To share PDFs, documents, audio clips, images or other files, select Claire in the Android share sheet. The files appear in a chat draft where you can add a message before sending. You can share up to 9 files at a time, up to 200 MiB each.
- Open **Files** in the sidebar to browse attachments and exported files. Combine name, conversation, source, and file type filters. File types are determined by extension and include images, PDFs, audio, video, and other files.
- Long-press a conversation and choose "Terminal", or open "Files & computing environment" in Settings and tap "Open terminal" on a workspace row, to run commands yourself in that conversation's workspace. It uses the same workspace and network setting as Claire's scripts; Claire cannot see what is in the terminal, and terminal commands do not go into the conversation or run records.
- Online by default; turn off "Allow scripts to go online" under "Files & computing environment" in Settings if you don't need it. arm64 devices only; on other devices the app installs normally and the sandbox shows "not supported on this device".
- When it is online these commands also use **Settings › Network proxy** (the same proxy Claire uses for model calls, updates and the in-app browser; see [Models and sign-in](models.md#network-proxy)).
- The same page shows how much space the sandbox uses and lets you clear a conversation's workspace files; conversations with a running task are skipped.

## AI tools on your computer can use it (CLI / MCP)

Computer AI tools can use **CLI + Skill or MCP** to hand Claire tasks, check progress and get results. Normally choose one; you don't need both, though you can use both to connect different clients. Both require the phone APK and use the same phone task service. For how to choose and connect, see [Use Claire from a computer](computer.md).

- **CLI + Skill** suits computer agents that support Skills and can run commands. The Skill includes its own CLI script, so you do not need a separate global CLI installation or MCP configuration. For terminal or script use alone, install just the CLI. See the [computer CLI / Skill guide](computer-install.md) for installation, updates and removal.
- **MCP** offers a quick USB connection (ADB forwarding with token authentication) and direct Wi-Fi / private-network access, which must be enabled separately on the phone; see the [computer access guide](mcp.md). Confirmations such as payments still have to be handled on the phone.

### Let an AI agent on your computer install Claire

## Linux 沙箱

- 每个对话一个工作区，可以跑 Python、Node 和 shell 命令，处理你发来的文件，把结果存到手机的「下载/Mika」。
- 在其他 App 里分享单个或多个文件时，选择 Mika 就能把 PDF、文档、音频或图片等附件放进对话草稿。你可以补充说明后发送。一次最多 9 个文件，每个文件最大 200 MiB。
- 长按对话选「终端」，或在设置 › 高级 › 文件与计算环境里点工作区那一行的「打开终端」，就能在这个对话的工作区里自己运行命令。它和 Mika 跑脚本用的是同一个工作区、同一套联网设置；Mika 看不到终端里的内容，终端里的命令也不进对话和运行记录。
- 「设置 › 能力 › 文件」集中查看各会话消息里的附件和导出文件，可按名称、会话、来源和类型筛选，打开、分享或加入会话草稿。类型按文件扩展名分为图片、PDF、音频、视频和其他文件。多选后可以一次把多个文件加入同一个会话的待发栏，也可以一次分享给其他 App。打开时默认筛选当前对话。文件库不备份文件，原文件被删除或失去访问权限时会显示不可用。
- 默认联网，不需要时在「设置 › 高级 › 文件与计算环境」关闭「允许脚本联网」。只支持 arm64 设备；其他设备照常安装，沙箱显示「此设备不支持」。
- 联网时这些命令也走「设置 › 高级 › 网络代理」（和 Mika 自己调模型、下更新、内置浏览器用的是同一个，见[模型与登录](models.md#网络代理)）。
- 同一页能看到沙箱占了多少空间，按对话清理工作区里的文件；有任务在跑的对话不清。

## 电脑上的 AI 工具也能用（CLI / MCP）

电脑上的 AI 工具可以通过 **CLI + Skill 或 MCP** 把任务交给 Mika、查进度并拿回结果，通常选一种即可，无需两套都配置；需要同时接入不同客户端时，也可以并用。手机 APK 是两者的共同前提，两种入口共用手机任务服务。怎么选、怎么连见[从电脑使用 Mika](computer.md)。

- **CLI + Skill**：适合支持 Skill、能执行命令的电脑 Agent。Skill 自带 CLI 脚本，无需另装全局 CLI 或配置 MCP；只在终端或脚本里使用时，单独装 CLI 即可。安装、升级和卸载见[电脑端 CLI / Skill 指南](computer-install.md)。
- **MCP**：有 USB 快速连接（经 ADB 转发并使用令牌验证），以及需要在手机上另行开启的 Wi-Fi／私有网络连接，见[电脑连接说明](mcp.md)。付款这类确认仍只能在手机上处理。

### 让电脑上的 AI 助手帮你安装

手机用数据线连上电脑，在手机上打开 USB 调试（开发者选项里别的开关不要动，除非 AI 助手请你打开；有的会清除手机数据），然后把下面这句话发给电脑上能执行命令的 AI 助手：

```
Follow https://github.com/kilvz/Claire/blob/main/docs/install-with-agent.md to install Claire on the Android phone connected over USB.
```

It checks the phone, downloads and installs Claire, turns on the permissions it needs, and stops to tell you whenever something needs a tap on the phone. You enter your API key in Claire yourself; it never goes through the agent. If you also ask for computer access, the agent configures the access method you choose. The steps are in [Installing Claire with an AI agent](install-with-agent.md).

## Requirements

| Item | Requirement |
|---|---|
| 安装、聊天、网页与沙箱任务 | 安卓 10 及以上（沙箱仅支持 arm64） |
| 操作手机 App | 安卓 12 及以上；安卓 12、13 上后台操作可能影响主屏焦点 |
| 推荐 | 安卓 14 及以上：后台屏有自己的焦点，不影响你在主屏打字；不同对话的任务同时进行也需要它 |
| Linux 沙箱 | 仅 arm64 设备；其他设备照常安装，沙箱显示「此设备不支持」 |
| 模型 | 支持工具调用的模型，可通过服务商 API、本地服务或账号登录配置，见[模型与登录](models.md) |

Phone app control needs wireless debugging paired once in the "Set up phone control" wizard (or the phone helper started from a computer over USB); every step is in the [phone control setup guide](setup-guide.md). You don't need to turn on accessibility by hand: once pairing succeeds, Claire turns it on by itself. For apps installed from GitHub rather than an app store, Android often blocks turning accessibility on manually ("Restricted setting"), and letting Claire do it avoids that.

## Try it

空对话页上方是手机里常用 App 组成的星云，光线转到哪个 App，问候下面就换成它的一条示例；点示例或星云里的图标，这句话会填进输入框，改了再发。点输入框时，上方也会出一排示例。也可以这样说：

- "Summarize what my WeChat group talked about today"
- "Open Xiaohongshu and summarize what this creator posted recently"
- "Set alarms for 9:40, 9:50 and 10:00 tomorrow morning"
- "Check the weather at 8 every morning and tell me only if it will rain"

## FAQ

The FAQ now has its own page: [FAQ](faq.md). For phone control, see [Troubleshooting](setup-guide.md#troubleshooting) in the setup guide.

## Use OpenAI Realtime for phone calls

In Settings › AI phone calls › Settings › Realtime voice service, add a configuration, select OpenAI Realtime, and enter an OpenAI API key with Realtime access. The default model is `gpt-realtime` and the voice is `marin`. Save the configuration, test the connection, and select **Use as default** for incoming and outgoing calls. Call audio goes to OpenAI and may incur API usage charges.

Before enabling auto-answer, manually answer a test call with Claire and check that both parties can hear each other.

## Follow up after an AI call

Enable call summaries, tasks and message drafts in AI calling settings. After an AI call, the selected main model summarizes the available transcript and drafts a short WeChat follow-up in the same request. Calls without a transcript do not trigger generation; small talk, a refusal to be contacted or no useful follow-up may produce no draft.

Open the call record to review, edit, save and copy the draft. It stays encrypted with the call history. This does not find contacts, open WeChat or send messages. Failed summaries can be retried from the call record; existing summaries without a draft offer “Write follow-up message” to compose one locally, without another model request. Review facts and commitments before using a draft.
