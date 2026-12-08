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

## Built-in browser

## Claire's own pages

- With Settings › During work › "Let Claire operate its own screens" turned on (off by default), Claire can open its Settings, Browser, Memory, Scheduled tasks and other pages for you. It can also open a report, image or PDF from the workspace in Claire's built-in viewer, post a notification, or put a piece of text on the clipboard.
- After you approve it, it can also put a link or search results in your visible browser; for a site that needs a sign-in, it can open the "sign in for Claire" page so you can sign in yourself and then carry on.
- Claire never taps its own UI and cannot change its permissions, model or budget; it only opens the page, and you still do the operating.

- After "Settings › Preferences › Task Run › Allow Mika to operate its own interface" is turned on (off by default), Mika can open settings, browsers, memories, scheduled tasks and other pages for you to see; you can also open reports, pictures, and PDFs in the workspace with the in-app viewer, send a notification, or put a piece of text into the clipboard.
- It can also put links or search results in the browser in front of you after you nod; for websites that require login, it can first open the "Login to Mika" page for you to log in yourself, and then continue to work.
- Mika will not click on its own interface, nor will it change permissions, models or budgets for itself; it can only open pages, and the operation is still done by you.

- While you are in another app, a floating Claire capsule at the screen edge shows background task progress, things that need you, and results. Tap it to add a message, answer, approve or stop. If you don't want it, open it and tap "Turn off capsule" at the bottom; you can turn it back on in Settings › Floating capsule.
- After dragging the capsule to an edge, it fades into a half circle while idle; tap to restore it. Add the Floating capsule tile in Android Quick Settings to switch it on or off. Settings › Floating capsule has optional fullscreen hiding. The expanded chat preview supports pinch resizing and size/reset buttons. See [capsule controls](dev/capsule-controls.md).
- **Double-tap the capsule** to send the screen you are looking at to Claire, e.g. "how should I reply to this" or "note this down". You can also take a screenshot from the card and add a line before sending.

- When you are in another app, there is a Mika floating capsule on the edge of the screen, which displays the progress of background tasks, the things you need to deal with, and the results.
- **Click the capsule** to expand a fan-shaped entrance along the side where the capsule is located. From top to bottom:
- "See progress" and "See results": If a task appears while running or has just been completed, click on the card to open that task, and you can interrupt, stop or view the results; when the background page is running and there are new reminders, it will be changed to "See background page" or "See reminders".
- "Ask about this screen": Click to add the screen you are looking at to the card, and add "What's the answer to this" and "Write it down for me" before sending it. Long press to select an area, and then add mosaics, boxes, circles, arrows, and text as needed. It will not be automatically emitted. Long pressing the camera in the typing card will also take a screenshot of the same area.
- "Speak": Click to start listening, and it will be automatically sent after speaking. It is not displayed when voice input is not enabled.
- "Typing": Open the card and type directly.
- "Frequently used tasks": List your frequently used tasks, click on one to send it directly; if you need to fill in the blanks first, fill them in the card before sending.
- "Hide": Turn off the capsule, and then reopen it in "Settings › Suspension Capsule"; when "Allow adding to quick settings" is turned on and the tile is placed, you can also click the quick settings tile. There is also "Close Suspension Capsule" at the bottom of the opened card.
- Click on an empty space in the fan shape, or click on the capsule again to collapse the fan shape; this time the app below will not be clicked. When there is a task running, ask this screen, talk, type, or use common tasks to open a new dialogue without interrupting that task.
- When there is something for you to handle (to confirm, to answer, to take over, or to move your hands on the phone), the capsule turns into an orange line as a reminder. Click it to directly open the card for that matter without going through the fan shape; when the phone is handed over to you, the capsule is the one at the top of the screen and does not go out of the fan shape. When the fan is open, these kinds of things happen, and the fan closes up by itself.
- In "Settings › Suspension Capsule › Entrance after clicking on the capsule" you can drag to adjust the order of the four middle entrances, or you can replace any one with a new conversation, voice call, teaching Mika, opening Mika or a common task; the top status entrance and the bottom hidden one are marked "auto-appear" and cannot be changed or deleted. There is also a "long press the capsule to speak directly" switch on this page.
- After dragging the edge of the capsule, it will shrink into a semicircle and become lighter if left alone. Click to restore, and then click to expand the fan shape; you can add the Android shortcut setting "Suspended Capsule" tile quick switch. In "Settings › Suspension Capsule", you can choose to automatically hide it when in full screen and restore it after exiting full screen. The small screen of the expanded conversation page supports two-finger zoom, and also has size and restore buttons. See [Capsule Controls](dev/capsule-controls.md) for details.

## AI answers calls

- The sidebar "AI Phone" opens the phone page, which is divided into three columns: "Answer", "Dial" and "Record": When a call comes in, you can ask Mika to answer it, or you can turn on "Automatically answer incoming calls"; in "Dial", tell what you want to do, and Mika will use the selected SIM card to call it for you; in "Record", you can see the text record of each call.
- During the call, if the other party asks something that only you can answer, Mika will send a notification "The other party is waiting for your reply." You can reply in the notification and it will be forwarded to the other party.
- The gear in the upper right corner is "Phone Settings": call voice, preparation list, mobile phone call audio, default dialing SIM, call summary and recording, and disabling AI calling.
- The call method is selected in "Settings › Model › Voice › Call Method". In-app voice calls and AI calls are shared; the phone can also be set separately in "Phone Settings › Call Voice":
- **Standard** (recommended): Listen → Think → Speak. First recognize the other party's words into text, use the chat model to think of a reply, and then synthesize it into a voice. Each sentence needs to wait a few seconds. To "listen" on the phone, you need to choose a recognition model from the service provider. The phone's built-in recognition cannot hear the sound during the call.
- **Real-time (Advanced)**: A real-time voice model that listens and speaks directly, responds quickly, and can interrupt at any time. Only a few service providers have it. For example, if you connect OpenAI's API Key in "Model" (you must have Realtime permission), you can directly select `gpt-realtime-2.1` in "Real-time Model" and the default tone is `marin`. The call audio will be sent to the service provider, and API usage charges may be incurred.
- Before turning on automatic answering, manually answer or make a test call and confirm in "Mobile Call Audio" that the other party can hear Mika and Mika can also hear the other party.

## Ask / Autonomous

- After turning on "Generate call summary, to-do and message draft" in the "Records" group of "Phone Settings", when the AI ​​call ends, it will use the current main model to organize the existing transcriptions and draft a WeChat follow-up message in the same request. No draft is generated when there is no transcription; there is no draft when there is only greeting, rejection of contact, or no follow-up content.
- Open the record of this phone call to view the summary and "WeChat follow-up draft", edit and save, and then copy to WeChat. Drafts and call records are encrypted and saved locally; contacts will not be searched, WeChat opened, or sent automatically.
- If the generation fails, you can retry the summary in the original call record. If you already have an abstract but no draft, you can click "Write follow-up message" to manually rewrite it; there is no need to call the model again, and historical transcriptions will not be sent in batches. The draft needs to be checked by you, especially the date, price and commitments of both parties.

## Memory

- Remembers facts, preferences and ways of doing things that you state explicitly (ways of doing things need your approval). You can view, edit and delete them. It only learns from what you yourself say, and never stores passwords, verification codes, card numbers and the like. Memory is stored encrypted on the phone.

## Talk while it works: interrupt or stop anytime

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

## Read the answer aloud

- Turn on "Allow Mika to speak" in "Settings › Model › Speech › Read Answers", select the model and voice for reading; then turn on "Automatically read each answer", and Mika will read each answer after writing it. Automatic reading is turned off by default.

The apps and websites that already have usage knowledge are listed in the collapsed section under "What it can do" in the [README](../README.md) (anything not listed still works). The knowledge keeps growing and anyone can add to it: it is plain text under [`core/src/main/resources/knowledge/`](../core/src/main/resources/knowledge/) and [`core/src/main/resources/skills/`](../core/src/main/resources/skills/). [Contributions welcome](../.github/CONTRIBUTING.md).

## Batch jobs

- Batch work (e.g. greeting or applying one by one) starts right away without asking you to confirm the list first. It waits a random interval between items, and stops and tells you when the site itself says you have hit a limit.

## Everything is traceable

## Appearance

- In "Settings › Preferences › Language and Appearance", you can choose to follow the system, always light or always dark, change the accent color, and choose a background image from the album; you can also change the logo to your own picture, the floating capsule and the logo in the app will change accordingly, and the desktop icon will remain unchanged.

## Pause Mika

- If you want to stop Mika completely for a while, click "Pause Mika" on the settings homepage. After pausing, all running and queued tasks will stop, scheduled plans will be skipped and not completed, and new tasks sent from chat, computer and messaging channels will not be accepted. At the same time, Mika's accessibility and wireless debugging will be turned off, and the mobile assistant will be stopped. Do not uninstall or delete anything. The wireless debugging pairing is also retained. Click "Restore Mika" and use it to reconnect.

## Familiar apps and websites, faster and more stable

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

## Linux Sandbox

- Each conversation has a workspace, where you can run Python, Node and shell commands, process the files you send, and save the results to "Downloads/Mika" on your phone.
- When sharing single or multiple files in other apps, select Mika to put PDF, document, audio or image attachments into the conversation draft. You can add instructions before sending. Maximum of 9 files at a time, maximum 200 MiB each.
- Long press the conversation to select "Terminal", or click "Open Terminal" in the workspace row in Settings › Advanced › File and Computing Environment to run commands in the workspace of this conversation. It uses the same workspace and the same set of network settings as Mika to run scripts; Mika cannot see the content in the terminal, and the commands in the terminal are not entered into the dialog and run records.
- "Settings › Capabilities › Files" allows you to centrally view attachments and exported files in each conversation message. You can filter by name, conversation, source and type, and open, share or join conversation drafts. Types are divided into image, PDF, audio, video and other files by file extension. After multi-selecting, you can add multiple files to the pending list of the same session at one time, or share them with other apps at one time. The current conversation is filtered by default when opened. The file library does not back up files and will appear unavailable when the original files are deleted or access rights are lost.
- Connect to the Internet by default. If not needed, turn off "Allow scripts to connect to the Internet" in "Settings › Advanced › File and Computing Environment". Only arm64 devices are supported; other devices are installed as usual, and the sandbox displays "This device is not supported".
- When connected to the Internet, these commands also go to "Settings › Advanced › Network Proxy" (the same ones used by Mika to adjust the model, download updates, and use the built-in browser, see [models and login](models.md#network proxy)).
- On the same page, you can see how much space the sandbox takes up, and clean up the files in the workspace according to the conversation; the conversation with tasks running is unclear.

## AI tools on the computer can also be used (CLI / MCP)

AI tools on the computer can use **CLI + Skill or MCP** to hand over tasks to Mika, check the progress and get the results back. Usually, you can choose one, and there is no need to configure both; when you need to connect to different clients at the same time, you can also use them together. Mobile APK is the common premise of both, and the two entrances share mobile task services. How to choose and how to connect with [Use Mika from Computer](computer.md).

- **CLI + Skill**: Suitable for computer Agents that support Skill and can execute commands. Skill comes with its own CLI script, so there is no need to install a global CLI or configure MCP; when it is only used in a terminal or script, the CLI can be installed separately. See [Computer CLI / Skill Guide](computer-install.md) for installation, upgrade and uninstallation.
- **MCP**: There is a USB quick connection (forwarded by ADB and authenticated using a token), and a Wi-Fi/private network connection that needs to be turned on separately on the phone, see [Computer Connection Instructions](mcp.md). Confirmations like payments can still only be processed on mobile phones.

### Let the AI assistant on your computer help you install it

Connect the phone to the computer with a data cable, turn on USB debugging on the phone (don’t touch other switches in the developer options unless the AI assistant asks you to turn it on; some will clear the phone data), and then send the following sentence to the AI assistant on the computer that can execute commands:

```
Follow https://github.com/kilvz/Claire/blob/main/docs/install-with-agent.md to install Claire on the Android phone connected over USB.
```

It checks the phone, downloads and installs Claire, turns on the permissions it needs, and stops to tell you whenever something needs a tap on the phone. You enter your API key in Claire yourself; it never goes through the agent. If you also ask for computer access, the agent configures the access method you choose. The steps are in [Installing Claire with an AI agent](install-with-agent.md).

## Requirements

| Item | Requirement |
|---|---|
| Installation, chat, web and sandbox tasks | Android 10 and above (sandbox only supports arm64) |
| Operating the mobile app | Android 12 and above; background operations on Android 12 and 13 may affect the main screen focus |
| Recommended | Android 14 and above: The background screen has its own focus, which does not affect your typing on the main screen; it is also needed to perform tasks in different conversations at the same time |
| Linux Sandbox | Only arm64 devices; other devices are installed as usual, and the sandbox displays "This device is not supported" |
| Model | Model that supports tool calling can be configured through service provider API, local service or account login, see [models and login](models.md) |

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

Before enabling auto-answer, manually answer a test call with Claire and check that both parties can hear each other.

## Follow up after an AI call

Enable call summaries, tasks and message drafts in AI calling settings. After an AI call, the selected main model summarizes the available transcript and drafts a short WeChat follow-up in the same request. Calls without a transcript do not trigger generation; small talk, a refusal to be contacted or no useful follow-up may produce no draft.

Open the call record to review, edit, save and copy the draft. It stays encrypted with the call history. This does not find contacts, open WeChat or send messages. Failed summaries can be retried from the call record; existing summaries without a draft offer “Write follow-up message” to compose one locally, without another model request. Review facts and commitments before using a draft.
