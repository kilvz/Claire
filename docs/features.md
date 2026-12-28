# What Claire can do, in detail

Tell Claire what you want in one sentence, and it gets it done on your phone. This page has the details behind each item under "What it can do" in the [README](../README.md).

## Saved tasks

- Long-press one of your text messages and choose “Save as task”, then edit its title and instructions. You can also add, edit, or delete tasks using the star beside the composer or “Saved tasks” in Settings.
- Choosing a task on a new chat or through the star fills the current composer for editing before sending. Existing text requires confirmation before replacement.
- While editing, place the cursor where the text should vary and choose “Add a fill-in field”, then name it (for example, “Contact” or “Time range”). Selected text can also be replaced by a field. Choosing this task asks for those values before filling the composer. Repeated names share one value, with up to 12 distinct fields.
- You can still edit before sending. Cancelling the form or draft replacement leaves the original input untouched. Entered values do not change the saved task and are requested afresh next time.
- Tasks are stored locally, preserving the previous recommended-task list. Existing tasks remain literal until “Add a fill-in field” is used. Saving, filling and selecting tasks do not call a model or execute a task.

- Long press the text message you have sent, select "Save as frequently used task", edit the title and task content and save it; you can also manually add, edit and delete it in "Settings › Data › Frequently used tasks".
- Click the "+" next to the input box, go to "Commonly Used", select one of the "Commonly Used Sayings", fill in only the content in the current input box, make changes before sending; if there is a draft text, you will be asked whether to replace it.
- When editing, place the cursor at the position you want to change each time, click "Add field" and enter names such as "Contact Person" and "Time Range"; you can also select the text to be replaced first and then add it. When calling, fill in these contents first, and then fill in the current input box. The same name only needs to be filled in once, with a maximum of 12 different items.
- You can still modify it before sending it after filling it in; canceling filling in or canceling replacement of draft will not overwrite the original input. The specific filled-in values ​​are not written back to common tasks and will be filled in again next time.
- The list is saved locally and the original recommended task data is used. The old task remains as it is, and the filling function is enabled only after using "Add Filling Item". Saving, filling, and recalling do not request a model and do not automate tasks.

- Long-press a text reply from Claire and choose “Save to checklist”. Create a list or select an existing one, review the complete reply, and save it as a new version. Earlier versions remain available. “Saved checklists” is also accessible from the star beside the composer.
- Choose “Add information” to put the current list and your additions into a draft update request. Send it through the existing chat flow, then long-press the complete updated reply and save it to the original checklist. There is no background overwrite or separate model call.
- “Changes and history” keeps the latest 10 versions, showing added/rewritten and removed/replaced nonempty text lines plus the saved source reply. These are text differences, not judgments about which business facts are correct. Manual edits also create versions.
- “Use next” combines your next instruction with the latest checklist in the composer. Existing drafts can be kept or replaced. The latest content can also be copied. Failed writes retain edits, and stale editors cannot overwrite newer versions.
- Up to 30 lists are stored locally with encryption, independently of conversations; titles allow 100 characters and content allows 12000. Deleting a conversation does not delete its lists. Deleting a checklist removes its history as well.

- Long press Mika's text reply and select "Save as List" to create a new list or select an existing list to edit the complete reply and save it as a new version. The original version remains. You can open the "Saved List" in "+"›"Frequently Used".
- Click "Supplementary Update" in the list, fill in the new information, and the original list and update requirements will be put into the current input box. After sending, a complete update will be generated from the existing chat process; long press the updated reply, and then select the original list to save. The list will not be automatically rewritten in the background, nor will an additional model be called.
- "Changes and History" displays the last 10 versions. You can view the non-empty text lines that have been added or rewritten, removed or replaced, as well as the source reply when saving. It records textual changes and does not infer which business fact is correct. Manual modifications will also preserve the version.
- "For next step" fill in the things to be done next, and put the latest list into the input box; you can cancel or replace if you have a draft. You can also copy the latest content. Edits will be retained if storage fails, and expired edits cannot overwrite newer versions.
- Save up to 30 lists, each with a title of up to 100 characters and a content of up to 12,000 characters; lists and history are encrypted and saved locally, independent of conversations. Deleting a conversation does not delete the list; deleting it from the list will also delete its history.

- Open the star beside the composer → “Multi-step tasks” to create a task with 2–8 named steps. Edit, reorder, duplicate, or delete templates and supply requirements for each run. A running task uses an immutable template snapshot.
- Steps use the existing phone task service in sequence, each in its own conversation. Each receives the run requirements and the previous step’s text result, with instructions to inspect the current screen before acting. Previous clicks are never replayed. Results should retain information needed downstream; attachments and workspace files are not automatically passed between steps in this first version.
- Progress includes each step’s result and conversation, where you can answer questions, take over, or stop. The star remains available during execution. “Pause after this step” finishes the current step before pausing; continuing retains completed work.
- Only a successful existing outcome judgment advances automatically. Failure, cancellation, an unknown judgment, or process interruption requires review. Inspect the conversation, supply an existing result, or explicitly retry that step. Retries keep prior attempts and use new execution IDs. Potentially completed messages are never automatically resent; model-based judgments cannot guarantee exactly-once actions in external apps.
- Final text results are saved in run history and can be copied or inserted into the composer, protecting existing drafts. Run again with different requirements. Templates and history are encrypted locally; deleting a template retains its run history.
- Limits: 30 templates, 50 runs, 10 attempts per step; titles 100 characters, step instructions 2000, run requirements 4000, and results 12000. At capacity, only the oldest completed run is pruned. Oversized results require editing before continuing. One multi-step task runs at a time, using existing queueing, phone permissions, and model settings.

- "+" › "Common" › "Process" to create tasks containing 2–8 steps. Each step has a name and requirements, and you can adjust the order, edit, copy or delete the template. You can fill in the specific requirements this time when starting execution; modifying the template will not affect the execution that has already started.
- The steps are handed over to the existing mobile task service in order, using independent conversations for each step. This request is handed over to the next step together with the text result of the previous step, prompting the model to check the current page first; previous clicks will not be replayed. The results of the previous step should contain the information required for subsequent steps, and the first version does not automatically deliver attachments or workspace files.
- The progress page saves the results of each step and the execution dialogue. You can enter the dialogue to answer questions, take over or stop. While the task is running, you can still return to the progress page from "+" › "Common" › "Process". "Pause after this step is completed" allows the current step to end normally and then pause; when continuing, the completed results are retained.
- Only when the existing completion judgment considers that the step has been completed will the next step be automatically started. Failure, cancellation, unknown decision or process interruption will stop in "Pending": after viewing the execution dialog, you can fill in the results obtained to continue, or you can explicitly retry the step. Retry using a new execution number and retaining old attempts; messages that may have been sent will not be automatically resent. Completion determination still relies on the model, and there is no guarantee that the operation of the external App will only occur once.
- The final text result is automatically saved in the execution record and can be copied or filled in the current input box; existing drafts can be canceled or replaced. Execute it again to use new current requirements. Templates and running records are encrypted and stored locally. Deleting the template does not delete the running history.
- Up to 30 templates and 50 execution records; when the history is full, only the oldest completed record will be eliminated. Each step has a maximum of 10 attempts, a title of up to 100 characters, a step requirement of 2000 characters, a current requirement of 4000 characters, and a result of 12000 characters. Results that are too long need to be sorted manually before continuing. Run a multi-step task at the same time; each step inherits existing queue, phone permissions and model settings.

## Mini application

- Tell Mika "Make me a small accounting application", and it will make a small tool that can be used for a long time: with its own data and interface. Open, create or import in "Settings › Capabilities › Mini Apps".
- The model is not adjusted when viewing, clicking or filling in the mini application. Mika can also record in and out of conversations (for example, "Lunch 35" is recorded in the ledger), and what it records can be undone.
- You can add data sources (timing, web page conditions, notifications) and automatically record them. Each modification is a new version, and you can go back to the old version; you can see who changed what in the "Change Record".
- It can be placed on the desktop or pinned to the floating capsule; it can be exported to a file for sharing. It does not contain data by default and can be used by others after importing it. Scripted actions require the use of the Linux sandbox, which is only available on arm64 phones.

## Operate any app without taking up your screen

- Opens apps on a separate background screen and reads, taps, types and scrolls there while you keep using your phone. A small live view in the chat shows what it is doing; you can close it for the current task, leaving a small button at the bottom right that turns orange when Claire needs you.
- When several tasks run at once, “Background screens” next to “Running” in the side menu lists which app each task is using and how far it got; open one to watch its live screen, tap to enlarge it and pinch to zoom.
- When two tasks need the same app, the later one can wait until the other is done with it (up to a few minutes; it shows “Waiting for another task to finish with …”). Two tasks waiting on each other are caught at once instead of hanging.
- Reads long lists and chat histories screen by screen, e.g. "summarize what my group chat talked about today".
- Works even with apps whose UI cannot be read directly (custom-drawn UI, unlabeled controls): Claire reads on-screen text with the text recognition bundled in the APK, and with a vision-capable model it can also find buttons and input fields from screenshots.
- Can share a piece of text straight into an app (to send a message or save a note); Claire still picks the recipient and taps send on that page itself.
- Recognizes the system asking "open with which app", a dual-installed app asking "which one", and one app opening another (e.g. jumping to a payment page). It carries on when it can, and stops to let you act on screen when you need to choose or handle it yourself.
- Things only you should do (logging in, verification codes, payment) trigger a notification asking you to take over: the app moves to your main screen, you finish and hand it back, and Claire re-checks before continuing.
- When a task is done, the apps Claire opened stay in the background on the page where it finished: you find them in recent apps, and the next time Claire opens one it continues from there. They never jump in front of what you are doing. An app that is playing sound or video at that moment is closed; say "keep the music playing" or "close it when you're done" and Claire does that instead.

- Open the app on a separate background screen, read the interface, click, enter, and scroll, and you can use your phone as usual; the small screen on the conversation page shows what it is doing in real time; if you don’t want to see it, you can turn off the small screen for this task, leaving only a small button in the lower right corner, which will turn orange when you want to handle it.
- When several tasks are running at the same time, the "Background Screen" page next to "In Progress" in the sidebar lists which app is being used for each task and where it is done. Click to see its real-time screen, then click to zoom in to the full screen and zoom in with two fingers.
- When two tasks use the same app, the later one can wait until the previous one is finished before continuing (wait a few minutes at most, and the interface will say "Wait for the other task to finish using an app"). If the two tasks are waiting for each other, they will be recognized on the spot and will not be stuck all the time.
- Able to read long lists and chat records screen by screen, such as "Help me summarize what a certain group chatted about today."
- Apps with unreadable interfaces (you draw the interface yourself, and the controls have no names) can also be used: Mika uses the text that comes with the APK to recognize and read the words on the screen; when equipped with a model that can see pictures, you can also look at the pictures to find buttons and input boxes.
- You can share a piece of text directly into an app (sending messages, taking notes), and the recipient and sending are still clicked on that page by Mika.
- When the system asks "Which App to open?", when two apps are installed and asks "Which one to open," when one App opens another App (such as jumping to the payment page), Mika can recognize it: continue to do what can be handled, and if it requires you to choose or handle it yourself, it will stop and ask you to operate on the screen.
- Things that require you to handle by yourself (login, verification code, payment) will be notified and asked to take over: the App will be moved to the home screen, you will hand it back after processing, and Mika will re-verify before continuing.
- "Help me on this page...": Mika connects the app currently open on your screen to the background screen, stops on the page you are looking at and continues working on it, freeing up your screen for normal use. When it's done it will ask you if you want to put the app back on your screen. If you can't pick it up, just open the same app on the background screen as usual.
- When you open the app yourself and encounter an on-screen advertisement, Mika automatically clicks "Skip". In "Settings › Preferences › Automatically skip open-screen ads" switch, it is turned on by default, and Mika's accessibility is required.
- After finishing the task, the app opened by Mika will stay in the background by default and stay on the page where it was finished: it can be found in the recent tasks. The next time Mika opens it, it will continue to this page and will not jump to you. When you finish, the app that is playing sound or video will be closed; if you say "Let the music continue to play" or "Turn it off when you are done," Mika will do what you say.

## Directly read and write mobile phone data

Without opening the app, Mika can directly read and write text messages (verification codes can also be read), call history, contacts, calendar, health data, photos and files, notification bar, clipboard, location, usage time and system settings; it can turn on and off Wi-Fi, Bluetooth, mobile data, Do Not Disturb, manage apps (stop, clear data, deactivate, uninstall), send text messages, and record sounds being played on the phone.

- "Settings › Mobile Operations › Mobile Data › One-click All Authorization" allows the built-in assistant to grant permissions at once. You will be asked first when deleting, uninstalling, clearing data, or sending text messages.
- Permissions that cannot be granted do not affect the original usage: Mika can still open the corresponding App to operate. See [Phone Data](dev/phone-data.md) for details.

- 长按自己发过的文字消息，选择「存为常用任务」，编辑标题和任务内容后保存；也可以在「侧栏 › 常用任务」手动添加；在那里点一条就开一个新对话、填进输入框，看过再发，点右上「编辑」改、删、调顺序。
- 点输入框旁的「＋」，进「常用任务」，选一条，只把内容填入当前输入框，改好后再发送；已有文字草稿时会先询问是否替换。
- 编辑时，把光标放到每次要变化的位置，点「每次要填的空」，输入「联系人」「时间范围」等名称；也可以先选中要替换的文字再添加。编辑框和列表里只显示名称，不露花括号。调用时先填写这些内容，再填入当前输入框。同名项只填一次，最多 12 个不同项。
- 填写后仍可修改再发送；取消填写或取消替换草稿，都不会覆盖原输入。具体填写值不写回常用任务，下次使用重新填写。
- 列表保存在本机，沿用原来的推荐任务数据。旧任务保持原样，加了「每次要填的空」后才启用填写功能。保存、填写和调用不请求模型，也不会自动执行任务。

## 小应用

- 跟 Mika 说「帮我做一个记账的小应用」，它会做出一个能长期用的小工具：有自己的数据和界面。在「侧栏 › 更多 › 小应用」里打开、新建或导入。
- 在小应用里看、点、填都不调模型。Mika 也能在对话里往里记、从里查（比如「午饭 35」记进账本），它记的可以撤销。
- 可以加数据来源（定时、网页条件、通知），自动往里记。每次修改是一个新版本，可以回到旧版本；「变化记录」里看谁改了什么。
- 可以放到桌面、钉到悬浮胶囊；可以导出成文件分享，默认不带数据，别人导入后就能用。写成脚本的动作要用 Linux 沙箱，只在 arm64 手机上能用。

## 操作任何 App，不占你的屏幕

手机上装的 App 都能操作，不用事先适配：Mika 像人一样看屏幕、找按钮、点击输入，看得到就能操作。

- 在一块单独的后台屏上打开 App、读界面、点击、输入、滚动，你照常用手机；对话页上的小画面实时显示它在做什么；不想看可以把这个任务的小画面关掉，只留右下角一个小按钮，要你处理时它会变橙色。
- 两个任务要用同一个 App 时，后来的那个可以等前一个用完再接着做（最多等几分钟，界面上写「等另一个任务用完某 App」），两个任务互相等的情况会当场认出来，不会一直卡着。
- 能逐屏读长列表和聊天记录，比如「帮我总结一下某个群今天都聊了些啥」。
- 界面读不出来的 App（自己画界面、控件没有名字）也能用：Mika 用随 APK 自带的文字识别读屏上的字；配了能看图的模型时，还能看图找按钮和输入框。
- 能把一段文字直接分享进某个 App（发消息、记笔记），收件人和发送仍由 Mika 在那一页上点。
- 系统问「用哪个 App 打开」、装了两份的 App 问「打开哪一个」、一个 App 打开另一个 App（比如跳到付款页）时，Mika 认得出来：能处理的接着做，要你选或要你亲手处理的，会停下来请你在屏幕上操作。
- 需要你亲手处理的事（登录、验证码、付款）会发通知请你接管：App 挪到主屏，你处理完交还，Mika 重新核实再继续。
- 「帮我在这个页面……」：Mika 把你屏幕上正开着的 App 接到后台屏上，停在你看的那一页接着做，你的屏幕腾出来照常用。做完后它会问你要不要把 App 放回你的屏幕。接不过来时，就照常在后台屏上打开同一个 App。
- 你自己打开 App 碰到开屏广告时，Mika 自动点「跳过」。在「设置 › 手机操作 › 自动跳过开屏广告」开关，默认打开，要用到 Mika 的无障碍。
- 做完以后，Mika 打开的 App 默认留在后台、停在它做完的那一页：在最近任务里能找到，下次 Mika 再打开它也接着这一页，不会跳到你眼前。做完时正在放声音或视频的 App 会关掉；你说「让音乐接着放」或「做完就关掉」，Mika 照你说的办。

## AI answers calls

- The sidebar "AI Phone" opens the phone page, which is divided into three columns: "Answer", "Dial" and "Record": When a call comes in, you can ask Mika to answer it, or you can turn on "Automatically answer incoming calls"; in "Dial", tell what you want to do, and Mika will use the selected SIM card to call it for you; in "Record", you can see the text record of each call.
- During the call, if the other party asks something that only you can answer, Mika will send a notification "The other party is waiting for your reply." You can reply in the notification and it will be forwarded to the other party.
- The gear in the upper right corner is "Phone Settings": call voice, preparation list, mobile phone call audio, default dialing SIM, call summary and recording, and disabling AI calling.
- The call method is selected in "Settings › Model › Voice › Call Method". In-app voice calls and AI calls are shared; the phone can also be set separately in "Phone Settings › Call Voice":
- **Standard** (recommended): Listen → Think → Speak. First recognize the other party's words into text, use the chat model to think of a reply, and then synthesize it into a voice. Each sentence needs to wait a few seconds. To "listen" on the phone, you need to choose a recognition model from the service provider. The phone's built-in recognition cannot hear the sound during the call.
- **Real-time (Advanced)**: A real-time voice model that listens and speaks directly, responds quickly, and can interrupt at any time. Only a few service providers have it. For example, if you connect OpenAI's API Key in "Model" (you must have Realtime permission), you can directly select `gpt-realtime-2.1` in "Real-time Model" and the default tone is `marin`. The call audio will be sent to the service provider, and API usage charges may be incurred.
- Before turning on automatic answering, manually answer or make a test call and confirm in "Mobile Call Audio" that the other party can hear Mika and Mika can also hear the other party.

- 内置助手一连上，Mika 就经它把这些权限一次授好，不用你点。发短信、删除直接做；卸载、清数据先问你。
- 授不上的权限不影响原来的用法：Mika 照旧打开对应的 App 去操作。详见[手机数据](dev/phone-data.md)。

- After turning on "Generate call summary, to-do and message draft" in the "Records" group of "Phone Settings", when the AI ​​call ends, it will use the current main model to organize the existing transcriptions and draft a WeChat follow-up message in the same request. No draft is generated when there is no transcription; there is no draft when there is only greeting, rejection of contact, or no follow-up content.
- Open the record of this phone call to view the summary and "WeChat follow-up draft", edit and save, and then copy to WeChat. Drafts and call records are encrypted and saved locally; contacts will not be searched, WeChat opened, or sent automatically.
- If the generation fails, you can retry the summary in the original call record. If you already have an abstract but no draft, you can click "Write follow-up message" to manually rewrite it; there is no need to call the model again, and historical transcriptions will not be sent in batches. The draft needs to be checked by you, especially the date, price and commitments of both parties.

- 任何网站都能打开：在后台打开网页，用真实的点击和键盘输入操作页面，默认按电脑版网页打开。
- 能读页面正文，也能读页面自己收到的数据；支持下载、上传。
- 登录过的网站保持登录；侧栏「浏览器」里可以自己浏览，在这里登录的网站 Mika 办事时也能直接用。
- 翻页快慢跟着「操作节奏」：默认「快」只等页面加载完；选了「标准」「像人」时同一个网站连着换页会停一停，对限制浏览快慢的网站停得更久。认得出风控拦截页，交给你处理而不是硬闯。

- Remembers facts, preferences and ways of doing things that you state explicitly (ways of doing things need your approval). You can view, edit and delete them. It only learns from what you yourself say, and never stores passwords, verification codes, card numbers and the like. Memory is stored encrypted on the phone.

- Mika 可以把设置、浏览器、记忆、定时任务等页面打开给你看；也可以把工作区里的报告、图片、PDF 用 App 内查看器打开，发一条通知，或把一段文字放进剪贴板。
- 它也可以在你点头后，把链接或搜索结果放到你眼前的浏览器里；需要登录的网站，它能先打开「给 Mika 登录」页让你自己登录，再继续办事。
- Mika 不会点自己的界面，也不会给自己改权限、模型或预算；它只能打开页面，操作仍由你来做。

- Just speak to Mika directly on the chat page and in voice calls. If you can answer something right away, Mika will answer it right away; if you need to do things that need to be done (opening apps, searching online, operating mobile phones, sending messages), Mika will do it as soon as you say it, and you can continue talking about other things while you are doing it.
- Look at the progress bar above the input box for things you are doing: collapse it to one line, expand it to see every step and time of each thing, you can stop it, and you can also view the detailed process.
- Say it directly when you are working on it: supplement or correct the requirements, ask "Where are you doing?", answer the questions Mika asks you, and say you can't do it anymore, Mika will do it; when asking about the progress, tell the truth, don't make it up. What Mika does is the entire original sentence you said without rewriting it; it will not start, answer or stop a thing for you before you speak.
- When you are asked to handle it, a card will appear in the conversation, and you can do it on the card: if you want to choose, click Options; if you want to agree once, click "Allow this time" or "Deny"; if you want you to take over, click "I will handle it", and when done on your mobile phone, click "Processed".
- If it is done, the result will be fully written in the conversation; if it is not done, Mika will explain the reason and what can be done next.
- You can do several things at the same time with one sentence. Each task to operate the mobile app uses a background screen. If the queue exceeds the upper limit of "Settings › Preferences › Task Run › Simultaneous Tasks to Operate Mobile Phones", the queue will start automatically after the previous tasks are completed; tasks that only chat or check web pages do not count against the quota.
- When you leave the conversation page, the results of the completed tasks and the reasons why they were not completed will still be written back to this conversation; notifications will be sent when the tasks are completed, failed, and require you to handle them.
- Which model Mika uses to reply, select "Want" in "Settings › Model › Voice › Call Method", click here for both chat and call. "Model source" can choose to use a custom model, use the main model or use a lightweight model; if there is no lightweight model, use the main model. You can add a "Backup Model" to a custom model, which will take over in sequence when the main model fails. When using the main model or a lightweight model, turn on "Also Use Its Backup Chain" to use the backup set in the "Model".
- Click "+" in the dialogue: "Change Model" to individually select the main model for this dialogue, and "Thinking Level" to individually adjust the thinking intensity (only available when the current main model has a gear). It only affects the next task of this conversation, and the current task remains unchanged.
- Typing the detailed process of an event is a direct supply of the event: Mika reads it before the next step.
- You can click on each step in the detailed process to see what was clicked, what was entered, and what the result was.
- You can enter the "running process" while still working, and each step is lengthened according to time.
- Long press on a message that has been sent during the service process and has not been processed by the model, you can withdraw or retrieve the edit; the original reference will be retained when editing, and editing will not be provided when the input box has a draft; editing will not be provided for messages with selected text on the screen or web page.
- After pressing stop, Mika will add a few lines to explain: what was done, what was seen, how many times it was sent, and what was left unfinished. Next time you say "continue" it will know where to continue.

## Faster and steadier on familiar apps and websites

- When the input box of the dialog page is not typing, press and hold to speak, then release the word to fill in the input box, change it and send it again, it will not be automatically sent; when the task is sent while running, it will be interrupted. If you want to send it directly after you say it, press and slide up to slide into the "Listening" card. When it turns green and write "Release to send", release it. The words will be sent after the existing words in the input box. Swipe the card upwards to "Release Cancel" and then release it. This section will no longer be needed.
- In other apps, press and hold the floating capsule to speak, release it and send it directly to Mika (it will interrupt when the task is running, and it will answer when it asks you); release it on "Change" to open the card, and put the words in the input box for you to change. If you don’t want to long press and talk, go to "Settings › Suspension Capsule › Click on the entrance after opening the capsule" to turn off "Long press the capsule to speak directly". After that, long pressing the capsule will do nothing, and the "Speak" in the sector can be used as usual.
- By default, the phone's built-in speech recognition is used to produce words while speaking, free of charge. If you don't have a mobile phone or can't recognize it correctly, select a voice model from your service provider in "Settings › Models › Voice › Voice Input"; you can also download an offline voice package on the same page, and you can convert text even when you're not connected to the Internet, and the voice doesn't leave the phone. See [Models and Login](models.md#speech to text).

- 侧栏「AI 电话」打开电话页，分「接听」「拨打」「记录」三栏：来电时可以让 Mika 接听，也可以打开「自动接听来电」；在「拨打」里交代要办的事，Mika 打出去替你说（双卡手机可以选用哪张卡）；「记录」里看每通电话的文字记录。
- 通话中对方问到只有你能答的事，Mika 会发通知「通话对方在等你回复」，你在通知里回一句，它转告对方。
- 右上角齿轮是「电话设置」：通话语音、默认拨号 SIM（双卡手机才有）、通话摘要和录音，以及停用 AI 电话。还缺什么没准备好时，电话页顶上会提示，点进去是准备清单。
- 「接听」栏「接起来怎么说」有三项：「开场白」是接起来先说的一句；「给 AI 交代」写这段时间要 AI 怎么应对（可设有效期，以前写在「通话目的与说明」里的内容已转成一条一直有效的交代）；「通话人设」选用什么口吻说。AI 每通电话最长 10 分钟，由 Mika 定。
- 通话方式在「设置 › 模型 › 语音 › 通话方式」里选，应用内语音通话和 AI 电话共用；电话也可以在「侧栏 › 更多 › AI 电话」右上角的电话设置 › 通话语音里单独设：
  - **标准**（推荐）：听 → 想 → 说。先把对方的话识别成文字，用聊天模型想好回复，再合成成声音，每句要等几秒。电话里的「听」要选服务商的识别模型，或者跟得上通话的语音包（SenseVoice、Dolphin）；手机自带识别听不到通话里的声音。
  - **实时（高级）**：一个实时语音模型直接听和说，反应快、能随时打断，只有少数服务商有。比如在「模型」里接了 OpenAI 的 API Key（要有 Realtime 权限），就能在「实时模型」里直接选 `gpt-realtime-2.1`，默认音色 `marin`。通话音频会发给服务商，可能产生 API 用量费用。
- 「通话人设」里选一张人设卡，Mika 就按它说话；第一张「不用人设」就是平常的说法。「怎么称呼你」和「机主资料」存在本机，机主资料只把打开的项告诉模型，而且只在你自己拨出的电话里用。只用于中文电话。用人设时，外拨带任务的标准通话会在拨号时先写好来意和常见回应（要先配好决策服务），对方说完直接选一句播；标准通话只接明显是对 Mika 说、和这件事有关的话。被认真问是不是机器人时，Mika 会如实说自己是 AI。
- 常打的电话可以在「通话模板」里各存一份要办的事，可带电话类别（餐厅、理发、酒店等）和预存号码；存在本机，没有内置模板。「拨打」栏目标下面的「通话模板」一行可以新建、选用和管理模板：选一个，任务就填进目标，再按这次的情况改；也可以直接让 Mika 用某个模板打电话。号码栏的「从通讯录选」用系统联系人选择器选号码，不需要通讯录权限。
- 「自动接听来电」打开后默认接陌生号码（通讯录里没存的号码，要允许 Mika 读取通讯录），在「接哪些来电」里也可以改成只接名单内号码、所有来电或某几类来电。
- 不用先打测试电话：第一次 AI 接打完电话后，Mika 会发通知问一次「双方声音正常吗？」，选「不正常」就自动关掉自动接听，电话页顶上会提示去准备清单里的「手机通话音频」换一种接法，换好再打开。

- Turn on "Allow Mika to speak" in "Settings › Model › Speech › Read Answers", select the model and voice for reading; then turn on "Automatically read each answer", and Mika will read each answer after writing it. Automatic reading is turned off by default.

- 在「电话设置」的「记录」一组打开「生成通话摘要、待办和消息草稿」后，AI 电话结束时会用当前主模型整理已有转写，并在同一次请求里起草一条微信跟进消息。没有转写时不生成；只有寒暄、拒绝联系或没有可跟进内容时可以没有草稿。
- 打开这通电话的记录，可查看摘要和「跟进消息草稿」，编辑保存后再复制到微信。草稿和通话记录一起保存在本机；不会查找联系人、打开微信或自动发送。
- 生成失败时可以在原通话记录里重试摘要。已有摘要但没有草稿时，可点「写跟进消息」手动补写；无需再次调用模型，也不会批量发送历史转写。草稿需要你核对，特别是日期、价格和双方的承诺。

## Batch jobs

- 「明早 9 点提醒我」「每天早上看看天气，下雨才告诉我」「每周五做某件事」。
- 条件可以和上次比：「降价超过 50 块告诉我」比的是上次条件触发任务时的价格；「每次下雨都告诉我」连着几天下雨每天都说；也可以说「一天最多提醒一次」。
- 到点在原对话里执行，结果送回来；定时任务页可以新建、编辑、暂停、立即执行、删除：开着的排在上面，关着的和没成功的一次性任务排在下面；每行写做什么、什么时候、上次结果。新建时默认只填做什么和什么时候，下面一句写明什么时候运行；条件、运行时段、时区、空闲时再运行、允许直接拨打一个号码收在「更多选项」里。熄屏、锁屏时能不能准时运行：「亮屏和解锁」在 设置 › 手机操作 的「熄屏和锁屏时」一组里，电池不受限制、精确闹钟在 设置 › 权限 里；有没设好的，定时任务页底会出一行「熄屏时可能不准时」，点了直接过去。每天或每周的同一条计划可以有多个时刻（如 `08:00, 12:30, 20:00`），点时刻旁边的按钮用选择器增删，也可以直接输入；首次执行从日历选日期、再用时间滚轮选时刻。统一暂停与管理。在创建它的对话里也可直接要求修改内容、条件、提醒或重复规则。
- 点开一条定时任务，选择「执行记录」，可查看最近 10 次的触发时间和状态。
- 在菜单里选择「复制一份」，可以沿用任务内容、条件和重复规则，改好时间后保存；结果会回到同一个对话。

## Everything is traceable

- 在对话页和语音通话里，直接跟 Mika 说就行。能马上答的，Mika 马上答；要动手的事（开 App、上网查、操作手机、发消息），Mika 说一声就去办，办着的时候可以接着聊别的。
- 在办的事看输入框上方的进度条：收起时一行，展开看每件事的每一步和用时，可以停止，也可以查看详细过程。
- 办着的时候直接说：补充或更正要求、问「办到哪了」、回答 Mika 问你的问题、说不办了，Mika 都照着做；问进度时照实情说，不编。Mika 办的是你说的那一整句原话，不改写；你没开口，它不会自己替你开始、回答或停掉一件事。
- 要你处理时，对话里出一张卡片，就在卡片上办：要你选的，点选项；要你同意一次的，点「允许这一次」或「拒绝」（不花钱的还能点「本次任务内都允许」，这次任务里对同一个对象的同类操作不再问）；要你接管的，点「我来处理」，在手机上办完点「处理好了」。
- 办好了，结果完整写在对话里；没办成，Mika 说清原因和下一步能怎么做。
- 一句话可以同时办几件。要操作手机 App 的任务各用一块后台屏，超过同时操作手机的名额（一般 2 个，安卓 14 以下或低内存设备 1 个）的排队，前面的办完自动开始；只聊天、查网页的任务不占名额。
- 离开对话页时，办好的结果和没办成的原因照样写回这条对话；办完、没办成、要你处理都会发通知。
- Mika 回话用哪个模型，在「设置 › 模型 › 语音 › 通话方式」的「想」里选，聊天和通话都按这里来。「模型来源」可以选使用自定模型、使用主模型或使用轻量模型；没配轻量模型时用主模型。自定模型可以加「备援模型」，主用模型失败时按顺序接手；用主模型或轻量模型时，打开「同时使用其备援链」就沿用它在「模型」里设的备援。
- 在对话里点「＋」：「换模型」给这个对话单独选主模型，「思考程度」单独调思考强度（当前主模型有档位时才有）。只影响这个对话的下一次任务，正在跑的任务不变。
- 在一件事的详细过程里打字，是直接补给这件事：Mika 在下一步之前读到。
- 详细过程里的每一步都能点开，看这一步具体点了什么、输入了什么、结果怎样。
- 还在办也能进「运行过程」，每一步按时间往下长。
- 长按办事过程中已发送、模型还没处理的消息，可以撤回或取回编辑；编辑会保留原来的引用，输入框已有草稿时不提供编辑；带着屏幕或网页上选中文字的消息不提供编辑。
- 按停止后，Mika 会补几行交代：做了什么、看到了什么、发出了几次、哪些没做完。下次说「继续」它知道从哪接着做。

- In "Settings › Preferences › Language and Appearance", you can choose to follow the system, always light or always dark, change the accent color, and choose a background image from the album; you can also change the logo to your own picture, the floating capsule and the logo in the app will change accordingly, and the desktop icon will remain unchanged.

## Pause Mika

- If you want to stop Mika completely for a while, click "Pause Mika" on the settings homepage. After pausing, all running and queued tasks will stop, scheduled plans will be skipped and not completed, and new tasks sent from chat, computer and messaging channels will not be accepted. At the same time, Mika's accessibility and wireless debugging will be turned off, and the mobile assistant will be stopped. Do not uninstall or delete anything. The wireless debugging pairing is also retained. Click "Restore Mika" and use it to reconnect.

- 在「设置 › 模型 › 朗读回答」选朗读用的声音：手机自带的系统语音合成，或已接服务商里能朗读的模型；选中的那一行点「听一下」试听，音色、语速就在它下面。不想让 Mika 出声就选最上面的「不用」，它就不读回答、也不主动说话。
- 长按一条已经写完的回答，点「朗读」就只读这一条。换一条朗读时，上一条会停下。准备声音或朗读期间，点聊天页顶部的「停止朗读」，或在通知栏、锁屏上点「停止」。
- 「每条回答自动朗读」默认关闭。在聊天页右上角的「⋯」里点「本对话自动朗读」，选「开启」或「关闭」只影响这个对话。选「跟随默认」就沿用全局设置。回答多长都会读完，能边合成边读的模型自动边合成边读。
- 朗读的模型出错时换哪个，在「设置 › 模型 › 高级设置 › 备用模型」里设。

## 自主 / 询问

- 默认是**自主**：事情直接做完，付款前的确认、打电话、卸载或清数据也不先问。在 设置 › 手机操作 的「做事时」里关掉「自主模式」就是**询问**：只有花钱（真要付钱的下单、付款）、打电话、卸载或清数据先问你，发消息、发短信、提交、删除这些照样直接做完。详见[自主与询问](modes.md)。

## AI tools on your computer can use it (CLI / MCP)

- 记住你明确说过的事实、偏好和做事方式（列在记忆页的「关于你」「偏好」「做法」里），可以查看、修改，不要的点那一条删掉；只从你自己说的话里记；你明确让它记的照记，比如「记住我家 Wi-Fi 密码是……」。记忆保存在手机上，换手机时随安卓的备份和设备迁移带走。
- 办过的事 Mika 也会各记一条摘要，你说「照上次那样」时它自己去查；这些不在记忆页列出。

- **CLI + Skill** suits computer agents that support Skills and can run commands. The Skill includes its own CLI script, so you do not need a separate global CLI installation or MCP configuration. For terminal or script use alone, install just the CLI. See the [computer CLI / Skill guide](computer-install.md) for installation, updates and removal.
- **MCP** offers a quick USB connection (ADB forwarding with token authentication) and direct Wi-Fi / private-network access, which must be enabled separately on the phone; see the [computer access guide](mcp.md). Confirmations such as payments still have to be handled on the phone.

- 「设置 › 语言与外观」里可以选跟随系统、一直浅色或一直深色，换强调色，从相册选一张背景图片（不想要了，点「背景图片」下面的「换回纯色背景」）；还能在单独一组里把 Logo 换成自己的图，悬浮胶囊和 App 里的 logo 跟着换，桌面图标不变，「恢复默认 logo」换回来。

## 在微信、Telegram、Discord、Slack 里使用

- 「设置 › 消息渠道」里可以连接微信、Telegram、Discord 或 Slack，在任何设备上给 Mika 发消息、远程派任务，它在手机上办完把文字和图片结果发回来。
- 每个渠道都用你自己的账号或机器人直连，不经过共享中继服务器；默认只认你配对的那个账号的私聊，Telegram、Discord、Slack 可以在渠道页面里逐级打开群聊（别人默认只能聊天，不能替你用手机）。
- 微信扫码绑定；Telegram、Discord、Slack 用你自己建的机器人，填令牌后在私聊里配对。各渠道怎么配置见[消息渠道](channels.md)。

## 读取通知：从通知里挑出值得提醒的

- 在「设置 › 读取通知」打开后，Mika 读取你勾选的 App 的通知，交给你在模型页选好的模型（有轻量模型就用轻量模型；打开时不另外确认），挑出「值得提醒」的几条显示在悬浮胶囊上。点开后，这几条写成对话里 Mika 的一条消息，你直接回复想处理哪一条就行。默认关闭，需要授予通知使用权：点「授权」时，内置助手能用就由它代为打开，用不了再去系统设置。
- 每个 App 只有一个勾：读或不读，勾上的既读通知也从中归纳。第一次打开时先替你选好默认短信 App，之后收到消息类通知（按安卓的通知类别和会话样式认）的 App 也自动勾上，直到你自己改名单。
- 任务里可以问通知：Mika 把选了的 App 的通知原文加密留在手机上最多 2 天，归纳成每天、每周、每月的归纳，任务里可以问「今天谁找过我」。任务不会自动附上这些，要用时才去查。健康、财务、宗教、政治、性取向和伴侣关系这类推断一概不留。归纳出的话题、联系人和各级归纳不在界面上列出，由 Mika 自己用；想知道就在对话里问。
- Mika 内部控制每天用的 Token。Mika 不会不等你开口就自己说话，也不会替你回复。关掉开关就不再读取和发送，读过的都不留：没处理完的通知、存着的通知原文，和归纳出的话题、联系人、各级归纳一起删掉；系统里的通知使用权要你自己在系统设置里收回。

## 模型组

- 把几个模型（可以来自不同服务商）放进一个组，在选主模型、看图模型、轻量模型的地方当作一个模型来选。在「设置 › 模型 › 高级设置 › 模型组」新建：起名字、选策略、添加成员并排好顺序。
- 默认策略「按顺序切换」：前一个成员失败（限流、出错、鉴权失败等）才用下一个，不会把同一个请求并行发给几家。也可以选「按对话轮流」或「近期最快」。默认「同一对话固定一个模型」，只在失败时切换，避免频繁换前缀、保护缓存。
- 主模型组里只能放支持工具调用的模型，看图组至少要有一个能看图的模型。成员失败时，这次请求（包括截图）可能发给组内另一个服务商。详见[模型与登录](models.md#模型组)。

## 导出对话

- 在对话页右上角「⋯」或侧栏长按一条对话，选「导出对话」。可以逐条勾选要导出的消息，格式选 Markdown、JSON、HTML 或 PDF（PDF 会打开系统的打印界面，在里面选「另存为 PDF」）。
- 可以选是否带上工具步骤、附件、屏幕截图、时间和模型名；密钥一类的信息总会隐去，还可以再选「同时隐藏手机号、邮箱和路径」。带附件或截图时导出为 zip。导出前可以预览，文件存到你选的位置。

## AI tools on the computer can also be used (CLI / MCP)

AI tools on the computer can use **CLI + Skill or MCP** to hand over tasks to Mika, check the progress and get the results back. Usually, you can choose one, and there is no need to configure both; when you need to connect to different clients at the same time, you can also use them together. Mobile APK is the common premise of both, and the two entrances share mobile task services. How to choose and how to connect with [Use Mika from Computer](computer.md).

- **CLI + Skill**: Suitable for computer Agents that support Skill and can execute commands. Skill comes with its own CLI script, so there is no need to install a global CLI or configure MCP; when it is only used in a terminal or script, the CLI can be installed separately. See [Computer CLI / Skill Guide](computer-install.md) for installation, upgrade and uninstallation.
- **MCP**: There is a USB quick connection (forwarded by ADB and authenticated using a token), and a Wi-Fi/private network connection that needs to be turned on separately on the phone, see [Computer Connection Instructions](mcp.md). Confirmations like payments can still only be processed on mobile phones.

## 技能

- 技能是 Mika 办某类事的做法说明。在「设置 › 技能」里查看、启用或停用、编辑全文、分享（带附件的发 zip，只有文字的发全文）、恢复上一版和删除；有来源的技能可以检查更新。
- Mika 会从办成的事里整理出新技能，直接放进「我的技能」先试用：用它办成过事就转为正式，不灵就自动停用；不想要就关掉开关或删掉。你在对话里让它写下的做法也会存成技能。
- Mika 还会自己记下各个 App 的操作经验和办成过的操作路线，下次做得更快、更稳。这些由它自己记、自己用、对不上自己停用，不在设置里出现。
- 「我的技能」最后两行：「教 Mika」打开和侧栏同一个教学页，你在手机上做一遍，Mika 看着学成技能；「导入技能」：粘贴 GitHub 链接（owner/repo 也行）、SKILL.md 或 zip 文件的链接、技能全文，或者选本地的文件、文件夹，加入后直接试用。

## 插件与环境变量

- 在「设置 › 高级」的「扩展 › 插件」里点「安装插件」，选一个插件 zip 安装，可以给 Mika 增加它能读的技能。每个插件可以单独启用或停用，查看它带的技能和权限，卸载插件不影响对话和记忆。
- 只带技能的插件只是文字，读不到你的数据。有的插件还带脚本工具，或者会改写系统提示词：这些脚本在手机上以 Mika 的身份运行（不进 Linux 沙箱），能读到对话、记忆和模型密钥，也能改动 Mika 的数据和设置。这类插件装好后会弹窗写明它能做什么并提醒这一点，只装你信得过的。
- 「设置 › 高级 › 插件 › 环境变量」保存「名字 = 值」，比如插件需要的 API Key，插件脚本和提示词钩子运行时会收到这些变量。值在界面上默认隐藏。

### Let the AI assistant on your computer help you install it

Connect the phone to the computer with a data cable, turn on USB debugging on the phone (don’t touch other switches in the developer options unless the AI assistant asks you to turn it on; some will clear the phone data), and then send the following sentence to the AI assistant on the computer that can execute commands:

## 过程可查

- 回答下面列出来源（读过的页面、截图）；每次任务都有可回看的过程记录。
- 每次任务一行小结：总用时、和模型来回几次、用了多少 Token、多久看到第一次反馈；设置里的「Token 用量」按天、按服务商、按模型统计。

## Linux 沙箱

- 每个对话一个工作区，可以跑 Python、Node 和 shell 命令，处理你发来的文件，把结果放进对话里(内容多的写成文档,对话里只说结论和要点),你要时再存到手机的「下载/Mika」。
- 在其他 App 里分享单个或多个文件时，选择 Mika 就能把 PDF、文档、音频或图片等附件放进对话草稿。你可以补充说明后发送。一次最多 9 个文件，每个文件最大 200 MiB。
- 长按对话选「终端」，或在设置 › 高级 › 运行环境里点工作区那一行、选「打开终端」，就能在这个对话的工作区里自己运行命令。它和 Mika 跑脚本用的是同一个工作区、同一套联网设置；Mika 看不到终端里的内容，终端里的命令也不进对话和运行记录。
- 「侧栏 › 文件」集中查看各会话消息里的附件和导出文件，可按名称、会话、来源和类型筛选，打开、分享或加入会话草稿。类型按文件扩展名分为图片、PDF、音频、视频和其他文件。多选后可以一次把多个文件加入同一个会话的待发栏，也可以一次分享给其他 App。打开时默认筛选当前对话。文件库不备份文件，原文件被删除或失去访问权限时会显示不可用。
- 默认联网，不需要时在「设置 › 高级 › 运行环境」关闭「允许脚本联网」。只支持 arm64 设备；其他设备照常安装，沙箱显示「此设备不支持」，对话里不能附图片和文件，输入框旁的「＋」照常有，换模型、教 Mika、技能、常用任务、剪贴板都能用。
- 联网时这些命令也走「设置 › 高级 › 网络代理」（和 Mika 自己调模型、下更新、内置浏览器用的是同一个，见[模型与登录](models.md#网络代理)）。
- 同一页能看到沙箱占了多少空间，按对话清理工作区里的文件；有任务在跑的对话不清。

It checks the phone, downloads and installs Claire, turns on the permissions it needs, and stops to tell you whenever something needs a tap on the phone. You enter your API key in Claire yourself; it never goes through the agent. If you also ask for computer access, the agent configures the access method you choose. The steps are in [Installing Claire with an AI agent](install-with-agent.md).

## Requirements

- **CLI + Skill**：适合支持 Skill、能执行命令的电脑 Agent。Skill 自带 CLI 脚本，无需另装全局 CLI 或配置 MCP；只在终端或脚本里使用时，单独装 CLI 即可。安装、升级和卸载见[电脑端 CLI / Skill 指南](computer-install.md)。
- **MCP**：有 USB 快速连接（经 ADB 转发并使用令牌验证），需要在手机上另行开启的 Wi-Fi／私有网络连接，以及经 Tailscale（不用服务器）或自托管网关从外网连接，见[电脑连接说明](mcp.md)。付款这类确认仍只能在手机上处理。

Phone app control needs wireless debugging paired once in the "Set up phone control" wizard (or the phone helper started from a computer over USB); every step is in the [phone control setup guide](setup-guide.md). You don't need to turn on accessibility by hand: once pairing succeeds, Claire turns it on by itself. For apps installed from GitHub rather than an app store, Android often blocks turning accessibility on manually ("Restricted setting"), and letting Claire do it avoids that.

## Try it

Above the empty dialogue page is a nebula composed of commonly used apps on the phone. Which app the light goes to, the greeting is replaced with an example of it; click on the example or the icon in the nebula, the sentence will be filled in the input box, change it and send it again. When you click on the input box, a row of examples will appear above. It can also be said like this:

- "Summarize what my WeChat group talked about today"
- "Open Xiaohongshu and summarize what this creator posted recently"
- "Set alarms for 9:40, 9:50 and 10:00 tomorrow morning"
- "Check the weather at 8 every morning and tell me only if it will rain"

## FAQ

The FAQ now has its own page: [FAQ](faq.md). For phone control, see [Troubleshooting](setup-guide.md#troubleshooting) in the setup guide.

## Use OpenAI Realtime for phone calls

In Settings › AI phone calls › Settings › Realtime voice service, add a configuration, select OpenAI Realtime, and enter an OpenAI API key with Realtime access. The default model is `gpt-realtime` and the voice is `marin`. Save the configuration, test the connection, and select **Use as default** for incoming and outgoing calls. Call audio goes to OpenAI and may incur API usage charges.

空对话页正中是一句问候，下面三条示例：先是给 Mika 点 star、关注作者这几条推广，点过的以后让给挑过的案例（只出手机上装了的 App，场景错开）。点一条，这句话会填进输入框，改了再发。点输入框开始打字时示例收起，只留问候；一收键盘就回来。也可以这样说：

## Follow up after an AI call

Enable call summaries, tasks and message drafts in AI calling settings. After an AI call, the selected main model summarizes the available transcript and drafts a short WeChat follow-up in the same request. Calls without a transcript do not trigger generation; small talk, a refusal to be contacted or no useful follow-up may produce no draft.

Open the call record to review, edit, save and copy the draft. It stays encrypted with the call history. This does not find contacts, open WeChat or send messages. Failed summaries can be retried from the call record; existing summaries without a draft offer “Write follow-up message” to compose one locally, without another model request. Review facts and commitments before using a draft.
