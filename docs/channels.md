# Using Claire in WeChat, Telegram, Discord, and Slack

Claire has four built-in message channels: WeChat, Telegram, Discord, and Slack. Once connected, send it a message from any device and it will do the work on this Android phone, then send back the results as text and images. The entry point is "Settings › Message Channels", with one page per channel.

A few things are the same for all channels:

- Every channel connects directly using your own account or bot, with no shared relay server in between; bot tokens and binding information are stored only on the phone.
- By default only private chats are accepted, and only from the account you paired or bound; group chats, channels, and messages from anyone else are ignored. Telegram, Discord, and Slack can enable group chats on their own pages (see "Mentioning Claire in groups" below); WeChat and Feishu currently support private chats only.
- Each channel page has a "Receive … messages" switch; turn it off to pause the channel, turn it on to resume.
- Tasks still run while the phone screen is locked, controlled by "Wake screen and unlock" under "Settings › Phone Operations" (on by default, shared by all channels); the lock-screen PIN or password is also stored on that row. Only tasks submitted by you personally in a private chat will unlock the phone.
- Direct messages sent to Discord and Slack while disconnected (phone offline, Claire stopped by the system) are caught up after reconnecting (in Slack, follow-ups in private chats and replies in recently active threads are also caught up); older historical threads and messages that @-mention it in groups and channels cannot be recovered. WeChat and Telegram are pull-based to begin with, so offline messages arrive as usual once connected.
- Long replies are automatically split into several messages according to each channel's per-message limit, breaking at paragraph and sentence boundaries first. Formatting in replies (bold, headings, links, lists, code) is converted per channel: Discord shows it as-is, Slack converts it to its own format, and WeChat and Telegram strip the markup and keep only the text (links are written as "text (URL)").
- Currently only text and images are handled; for other message types Claire replies "This type of message is not supported yet, please send text or an image".
- Say "send the result to my WeChat / Telegram / Discord / Slack" on the phone and Claire sends the result to that channel; if you don't name one, it goes to the bound channel you used most recently. Once any channel is bound, scheduled reminders and call summaries are also pushed there (phone notifications continue as before).
- You can also ask Claire to create scheduled tasks from a channel (e.g. "send me the weather every day at 8 AM"); the result at the scheduled time is sent back to the channel where the task was created.

## WeChat

No token needed — just scan a QR code to bind.

1. Open "Settings › Message Channels › WeChat" and tap "Scan QR code to bind".
2. Scan the QR code with WeChat and confirm authorization. The QR code is only used for this binding; if it expires, tap "Get a new QR code".
3. After binding, open the private chat with this Bot in WeChat and send text or images.

- The message scope is "private chat with me only".
- First version supports: private-chat text, images, and real tasks; Claire's follow-up questions, task results, and notifications. Payment confirmation and phone takeover can only be handled on the phone. Voice, files, group chats, and multiple accounts will come later.
- Up to 10 images per message, each no larger than 10 MiB (if the attachment size limit in settings is smaller, that limit applies).
- Only tasks from your own bound WeChat private chat will attempt to wake and unlock the phone (per the "Wake screen and unlock" switch). It will not use credentials sent in WeChat messages.
- "Unbind" stops receiving new messages and deletes the binding information stored on this device.
- Messages still pass through WeChat's backend, and cloud models access the network according to your existing configuration.

## Telegram

Use your own Telegram bot; by default it works in private chats, and it can also be @-mentioned in groups (see "Mentioning Claire in groups" below).

1. Open "Settings › Message Channels › Telegram". Tap "Open" in step 1 (it copies `/newbot` automatically), send it to @BotFather, first pick a display name, then a unique username ending in `_bot` (for example `my_mika_bot`).
2. Copy the HTTP API token that @BotFather replies with, paste it into "Bot Token", and tap "Verify and pair".
3. Pair your Telegram account: tap "Open in Telegram" (or scan the code with another device), then tap Start. After that the bot only accepts your account by default; once paired, the bot replies "Connected to Claire!".

- Supports: text tasks and follow-up replies, sending and receiving images, automatic splitting of very long replies, phone automation, and remote unlock.
- The page offers "Send test message" and "Open conversation"; "Unbind bot" removes the saved token and unbinds the current account, and you can re-pair at any time afterwards.

## Discord

Use your own Discord bot; by default you talk to Claire in direct messages, and it can also be @-mentioned in server channels (see "Mentioning Claire in groups" below).

Step 1 · Create and verify the bot:

1. Tap "Open Developer Portal" and sign in, tap New Application and give it a name, go to the Bot page, tap Reset Token and copy the token.
2. Paste the token into "Bot Token" and tap "Verify token". Direct messages do not require any server permissions to be checked.

Step 2 · Pair your Discord direct messages:

1. First add the bot to a private server: Discord requires you to share a server or authorize the app before direct messages are allowed. Tap "Add bot", pick a private server, and tap Authorize.
2. Copy the pairing command shown on the page (in the form `!pair` plus a one-time pairing code).
3. Open the direct message with the bot, paste, and send. Once pairing succeeds, the bot replies "Successfully paired with Claire!".

- Supports: text messages and multi-turn replies, sending and receiving images and screenshots, automatic splitting of long replies, and remote control of phone tasks.
- While "Receive Discord messages" is on, Claire keeps its connection to Discord in the background.
- If Discord rejects the token, the page shows "Invalid token"; check or regenerate it in the Developer Portal, then tap "Change token".

## Slack

Use your own Slack app over Socket Mode; no public server is required.

Step 1 · Create and verify the Slack app:

1. Tap "Copy app configuration" to copy the preset app manifest in one tap, with no need to check permissions manually.
2. Tap "Open Slack admin" → Create New App → From a manifest, choose a workspace, paste the configuration, and tap Install to Workspace.
3. Paste two tokens: in Basic Information → App-Level Tokens, generate an `xapp-` token with the `connections:write` scope and fill it into "App-Level Token"; in OAuth & Permissions, copy the Bot Token starting with `xoxb-` and fill it into "Bot Token". Tap "Verify token".

Step 2 · Pair your Slack direct messages:

1. Copy the pairing command shown on the page (in the form `!pair` plus a one-time pairing code).
2. Open the direct message with the Claire app, paste, and send.

- Supports: text messages and multi-turn replies, sending and receiving images, automatic splitting of long replies, and remote control of phone tasks.
- If it prompts you to enable Socket Mode, turn it on in the Slack app admin under Settings → Socket Mode, and Claire will reconnect on its own.

## Mentioning Claire in groups (Telegram, Discord, Slack)

These three channels only accept your private chats by default. To use them in groups, go to that channel's page (after pairing) and turn on the switches in the "Servers and group chats" section. The three switches open up access level by level; turning off a higher level turns off the lower ones with it:

- "Allow @ replies in servers and group chats": when on, it replies only when someone @-mentions it in a group or server channel; messages without a mention are neither read nor stored; the reply goes back in that group or channel. Slack replies are threaded under the message that mentioned it, and Discord replies quote that message. Each person in the group has their own conversation; when someone else chimes in or says "stop", it only affects their own conversation and never touches your tasks.
- "Allow anyone in the group to use it via @": by default only you can call it in a group. When on, anyone in the group can @-mention it to chat or have it look things up online; it will not use your phone on someone else's behalf, nor use your personal information.
- "Allow others to control the phone to run tasks": when on, other people can have it use your phone just like you do. There is a confirmation before turning it on: anyone in the group who @-mentions it can make your phone open apps, run tasks, and see the results, and Claire may also use information you have stored on their behalf. Only turn this on in small groups you trust.

Group messages never unlock your screen: wake screen and unlock only applies to your own private chats. Payment confirmation can still only be handled on the phone.

Preparation steps for each platform (the same steps are listed on the page):

- Telegram: add the bot to the group (group name → Add Members). Telegram's privacy mode is on by default, so the bot cannot see @-mentions in groups; send /setprivacy to @BotFather, select this bot, then select Disable; or make the bot a group admin. After that, send "@your bot + what you want done" in the group, or simply reply to its message.
- Discord: use the "Add bot" link from pairing to add the bot to the server; the bot needs to be able to see that channel and send messages in it (channel settings → Permissions), which works by default on most servers. In that channel, send "@your bot + what you want done".
- Slack: apps created with the configuration Claire provides can already receive @-mentions; apps created earlier need app_mentions:read added under OAuth & Permissions in the Slack app admin and an app_mention subscription under Event Subscriptions, then reinstalled to the workspace. In the channel, send /invite @your app name to invite it, then send "@Claire + what you want done".

## Feishu

Feishu is not configured in the app; instead you run the connector `companions/mika-feishu` on a computer, which hands tasks to Claire on the phone over a LAN or private network. See [Feishu](feishu.md) for the steps.
