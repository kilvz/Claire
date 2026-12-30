<div align="center">

<img src="docs/media/logo.png" alt="Claire" width="88" />

# Claire

**An AI assistant that lives on your phone: say what you need, and it works your apps and the web until it's done.**

Claire is a fork of [Mika](https://github.com/wangzan101/Mika) by [Wang Zan](https://github.com/wangzan101), kept under the same [Apache-2.0](LICENSE) license. It keeps Mika's engine and gives it its own defaults: English first, and OrcaRouter as a built-in model provider.

Claire works on a hidden background screen, so you can keep using your phone while it runs.

<br/>

<a href="https://github.com/kilvz/Claire/releases/latest"><img src="https://img.shields.io/badge/Download%20APK-Android%2011%2B-2ea043?style=for-the-badge&logo=android&logoColor=white" alt="Download APK" /></a>

<br/>

<a href="https://github.com/kilvz/Claire/releases"><img src="https://img.shields.io/github/downloads/kilvz/Claire/total?label=downloads&color=2ea043" alt="downloads" /></a> <a href="https://github.com/kilvz/Claire/releases/latest"><img src="https://img.shields.io/github/v/release/kilvz/Claire?include_prereleases&label=version" alt="version" /></a> <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-lightgrey" alt="license" /></a>

<br/>

<img src="docs/media/wechat-send-side.gif" alt="From one sentence, Claire opens WeChat on its background screen, finds the contact and sends the message" width="640" />

<sub>"Send a message to File Transfer": Claire's chat on the left, each step on its background screen on the right (4× speed; chat list blurred)</sub>

</div>

## Why Claire

- **English by default.** Claire starts in English, and the agent's own instructions are written in English. The app UI comes in English plus 14 translations (Arabic, Persian, Simplified and Traditional Chinese, Japanese, Korean, Spanish, Portuguese, Russian, Indonesian, Turkish, Vietnamese, Uyghur in Arabic and Latin script) and follows your system language; switch it in Settings › Language.
- **OrcaRouter built in.** One API key reaches over 200 models through an OpenAI-compatible endpoint, including a free model (orcarouter/free) and one that picks the model for you (orcarouter/auto). Get a key at [orcarouter.ai/console/token](https://www.orcarouter.ai/console/token) and add it under Settings › Model.
- **Every popular provider.** Alongside OrcaRouter, Claire has presets for Vercel AI Gateway, Token Harbor, OpenCode Go and OpenCode Zen, Groq, Cerebras, Together AI, Fireworks AI, DeepInfra, Nebius Token Factory, SambaNova, Cohere, Hyperbolic, Chutes, Requesty, NVIDIA NIM, OpenRouter, Z.ai, Moonshot AI, MiniMax International, Baseten and the major model vendors (OpenAI, Anthropic, Gemini, xAI, Mistral, DeepSeek, Qwen, Kimi, Zhipu, SiliconFlow, Volcengine Ark, StepFun, Tencent Hunyuan, Baidu Qianfan, Cloudflare Workers AI, Ollama, LM Studio and any OpenAI-compatible, Anthropic, Gemini or OpenAI Responses endpoint).
- **Its own versioning.** Claire 4.1.1 tracks upstream Mika through commit `530dbc8b2` (29 December 2026). See [VERSION.md](VERSION.md) for how versions are numbered.
- **Same engine, current features.** Everything upstream Mika does — operating apps on a background screen, browsing the web, the Linux sandbox, schedules, skills and memory — is here, including the latest voice, calling, live control, video and settings work.

## Get things done with one sentence

<table>
<tr>
<td align="center" width="33%"><img src="docs/media/wechat-group.gif" width="230" alt="Reads through a WeChat group and summarizes today's chat" /><br/><b>"What did the group talk about today?"</b><br/><sub>Scrolls through the chat in the background, then sums it up</sub></td>
<td align="center" width="33%"><img src="docs/media/amazon-cart.gif" width="230" alt="Picks a charger on a shopping site and adds it to the cart" /><br/><b>"A charger under $30, rated 4.5 stars or more"</b><br/><sub>Adds the pick to the cart and stops before checkout</sub></td>
<td align="center" width="33%"><img src="docs/media/xhs-summary.gif" width="230" alt="Summarizes a creator's recent posts" /><br/><b>"What has this creator posted lately?"</b><br/><sub>Opens the app, reads post by post, then sums it up</sub></td>
</tr>
</table>

<details>
<summary>More demos</summary>

<table>
<tr>
<td align="center" width="33%"><img src="docs/media/boss-greet.gif" width="230" alt="Greets recruiters for 3 jobs on a job site" /><br/>Greets recruiters for 3 jobs on a job site</td>
<td align="center" width="33%"><img src="docs/media/google-flights.gif" width="230" alt="Finds the cheapest nonstop flight" /><br/>Finds the cheapest nonstop from San Francisco to New York</td>
<td align="center" width="33%"><img src="docs/media/hacker-news.gif" width="230" alt="Reads out the top 5 stories and their points" /><br/>Reads out the top 5 stories on a news site</td>
</tr>
<tr>
<td align="center"><img src="docs/media/job-greet.jpg" width="230" alt="Finds jobs and greets recruiters" /><br/>Finds jobs and greets recruiters</td>
<td align="center"><img src="docs/media/music-vip.jpg" width="230" alt="Watches ads to unlock music perks" /><br/>Watches ads to unlock music perks</td>
<td align="center"><img src="docs/media/food-order.jpg" width="230" alt="Orders takeout with stacked discounts and asks you before paying" /><br/>Orders takeout with stacked discounts, asks before paying</td>
</tr>
</table>

</details>

<sub>Several demos use apps popular in China: WeChat is the main messaging app there, and Xiaohongshu (RED) is a lifestyle and social platform. Claire isn't tied to them; it works with any app or website on your phone.</sub>

## New in 4.1.1

- **Scheduled tasks and timelines.** Editing an execution window reschedules calendar tasks already due, DST-skipped slots stay inside the window, pending condition checks are invalidated on edits, timezone changes keep the first-run floor, and runs that finish without a run record still post their report line. Parallel timelines keep failed tools and correct step results.
- **Phone collection and typing.** `phone_collect` keeps the completeness note at the item limit, deduplicates sticky bars at the top and bottom, and reuses a whole screen already carried by a scroll result; `phone_run` picks the previously successful input when several inputs share a name.
- **Chat, channels and backup.** Draft project ownership is restored after process recreation, re-asking with attachments keeps generated media, Telegram keeps the original topic for delayed or redelivered replies, Slack and Discord preserve retry cursors and merge offline/live DMs, Discord recognizes `sticker_items`, Feishu keeps pending notices, backup scratch and rollback files cannot overwrite real files, and cleanup leaves active staging folders alone.
- **Voice, sandbox and tools.** Read-aloud settings guide repair when a migrated catalog is unreadable, old ElevenLabs preset voices are cleared and an unset voice falls back to the account's first voice, sandbox startup probing respects the network setting, desktop web drags follow the initiating finger, tool timestamps use locale-independent digits, and the CLI preserves structured errors on interrupted response bodies.
- **Everything from 4.1.0 stays.** Expanded provider abilities across OpenRouter, OrcaRouter, Requesty, Together AI, DeepInfra, Vercel AI Gateway, Token Harbor, xAI, SambaNova, Mistral, StepFun and the Chinese providers, plus Tavily, Brave, Serper, Perplexity and Zhipu web search and the refreshed model-facts catalog.

## What it can do

| | |
|---|---|
| **Operate apps** | Reads long lists and chat histories, taps and types, shares text into apps; hands logins, verification codes and payments to you |
| **Browse the web** | A built-in desktop-class browser that keeps you signed in, reads pages, downloads and uploads; paces itself and hands block pages to you |
| **AI phone calls** | Answers or dials with a realtime voice model (OpenAI Realtime, Google Gemini Live or a self-hosted server), applies your auto-answer rules, lets you speak personally or hang up, records the call, and can summarize it and draft a follow-up |
| **Your current screen** | Double-tap the floating capsule to send the screen you're looking at: "how should I reply?", "note this down" |
| **Schedules and conditions** | "Remind me at 9 tomorrow", "do this every Friday", with execution windows and runs that survive a locked or dark screen |
| **Jump in or stop anytime** | Keep talking while a task runs to add or correct things (long-press to withdraw or edit one Claire hasn't picked up yet); after a stop it reports where it got to, and "continue" picks up from there |
| **Hold to talk** | Hold the chat input to speak and edit the words before sending; long-press the floating capsule to speak and release to send |
| **Voice output** | Read replies aloud with the system engine, an on-device voice, or a provider's speech model, with a voice choice per language; play or stop any single message and stop from the notification shade |
| **Images and video** | Generate or edit images, generate short videos, inspect a video in the workspace, save it to the gallery, or share it into another app |
| **Files and computing** | A Linux sandbox per conversation runs Python, Node and shell on the files you send (arm64); export an installed app's package when you need the APK |
| **From your computer** | AI tools on your computer can hand Claire tasks through CLI + Skill or MCP ([use Claire from a computer](docs/computer.md)) |
| **Message channels** | Talk to Claire from WeChat, Telegram, Discord or Slack, including the Telegram QR setup flow and reliable task receipts |
| **Live control (Skydive)** | Hand the virtual screen to ChatGPT Skydive for real-time control from the chat menu, watch it work, and take over whenever you like |
| **Mini apps** | Ask for a little tool (a water tracker, a checklist) and Claire builds it with its own data and screens; import, export and share them |
| **Pause everything** | Stop all work for a while without uninstalling or unpairing anything, then resume where you left off |

By default Claire runs in **Ask mode**: it checks with you only before spending money (placing orders, paying) and just does everything else. You can switch to **Autonomous mode** instead. See [Ask and Autonomous](docs/modes.md).

For how each of these works and the finer details, see [features in detail](docs/features.md).

<details>
<summary>Apps and websites with built-in usage knowledge (anything not listed still works)</summary>

The names are shown as they appear in the knowledge files.

<!-- generated:knowledge:start -->
<!-- Generated by ./gradlew updateReadme; do not edit by hand -->
| Category | Built in |
|---|---|
| **Apps** | Alibaba, Alipay, Amazon, Android Settings, Baidu, Baijiahao, Bilibili, BOSS Zhipin, ChatGPT, Chrome, Dedao, Dianping, Discord, Douyin, Feishu, GitHub, Gmail, Google Calendar, Google Drive, Google Maps, Instagram, JD, Jike, Kuaishou, LinkedIn, Meituan, Meituan Waimai, Netflix, Pinduoduo, QQ, QQ Mail, QQ Music, Reddit, Slack, Spotify, Taobao, Telegram, TikTok, Toutiao, Uber, Uber Eats, WeChat, Weibo, WhatsApp, X, Xianyu, Heybox, Xiaohongshu, YouTube, Zhihu |
| **Websites** | China Railway 12306, 1688, Amazon, Baidu Search, Bilibili, Google Calendar, Ctrip, Dianping, Douban, Douyin, GitHub, Instagram, JD.com, Gmail, Google Maps, Meituan, Taobao, Telegram, Baidu Tieba, Baidu Hot Search, Weibo, Sogou WeChat, WhatsApp, Xiaohongshu, Xiaoyuzhou, QQ Music, YouTube, Zhihu, BOSS Zhipin |
| **How-to skills** | App built-in functions, Change Claire's own settings, Turn content into text, Work with PDF documents, Get to the bottom of something, Messages and email, Make a mini app, Write a skill |
<!-- generated:knowledge:end -->

</details>

<details>
<summary>Supported model providers</summary>

<!-- generated:providers:start -->
<!-- Generated by ./gradlew updateReadme; do not edit by hand -->
Presets for DeepSeek, Qwen, Alibaba Cloud Bailian Token Plan, Kimi, Zhipu, Zhipu Coding Plan, SiliconFlow, Volcengine Ark, Volcengine Ark Coding Plan, Volcengine Ark Agent Plan, MiniMax, StepFun, Xiaomi MiMo, iFlytek Spark, Tencent Hunyuan, Baidu Qianfan, OpenRouter, Perplexity, OrcaRouter, Vercel AI Gateway, Token Harbor, OpenCode Go, OpenCode Zen, Anthropic, Gemini, OpenAI, xAI, Mistral, Groq, Cerebras, Together AI, Fireworks AI, DeepInfra, Nebius Token Factory, SambaNova, Cohere, Hyperbolic, Chutes, Requesty, NVIDIA NIM, Z.ai, Moonshot AI, MiniMax International, Baseten, Cloudflare Workers AI, Ollama, LM Studio and more; for any other provider pick Custom, which takes any OpenAI-compatible, Anthropic, Gemini or OpenAI Responses endpoint.
<!-- generated:providers:end -->

You can also skip the key and sign in with a ChatGPT (Plus / Pro), xAI / Grok, OpenCode Go or OpenRouter account. Steps for adding a model, and what to know about each sign-in, are in [models and sign-in](docs/models.md).

The quickest start is OrcaRouter: one key at [orcarouter.ai/console/token](https://www.orcarouter.ai/console/token), then pick the free model orcarouter/free, or orcarouter/auto to let it choose the model per prompt. You can give providers your own nicknames, and build a fallback order with a visual flow editor.

</details>

## Get started in three steps

1. **Install**: download the APK from [Releases](https://github.com/kilvz/Claire/releases/latest). On arm64 phones use the smaller `Claire-<version>-arm64.apk`; other phones use `Claire-<version>.apk`. The in-app updater picks the right one automatically.
2. **Connect a model**: in Settings › Model, pick OrcaRouter and paste your API key, or pick any other provider, or just sign in with an account ([models and sign-in](docs/models.md)).
3. **To operate phone apps**: follow the "Set up phone control" wizard in Settings and pair wireless debugging on the phone once ([setup guide](docs/setup-guide.md)). Skip this if you only want chat, web and files.

Then try saying: "Set alarms for 9:40 and 10:00 tomorrow morning" or "Check the weather at 8 every morning and tell me only if it will rain".

> 💡 Have a computer handy? Send this to the AI agent on it and it will set everything up for you:<br/>
> `Follow https://github.com/kilvz/Claire/blob/main/docs/install-with-agent.md to install Claire on the Android phone connected over USB.`

## Which phones

| | Requirement |
|---|---|
| Chat, web, files | Android 11 or later |
| Operating phone apps | Android 12 or later; **Android 14+ recommended** (the background screen has its own focus, so it doesn't get in the way of your typing on the main screen) |
| AI phone calls | Android 11 or later with a SIM and phone permission |
| Linux sandbox | arm64 devices |

Not sure your phone is up to it? Run Settings › Recovery & repair › **Compatibility self-check**: 12 checks in about a minute, and you can [send us the results](https://github.com/kilvz/Claire/issues/new?template=device-report.yml) in one tap.

## Privacy & safety

- **There is no Claire server**: what you say and what's on your screen go only to the model provider you set up.
- API keys and memories are stored encrypted on the phone; conversations and run records stay on the device; update checks only contact GitHub.
- Operating third-party apps and websites automatically may break their terms of service, so use your own judgment. For anything important, use Ask mode and check the results. See the [disclaimer](docs/disclaimer.md).

<details>
<summary><b>FAQ</b></summary>

**Wireless debugging turned itself off?** Android turns it off when you change Wi-Fi or restart. With your permission, Claire turns it back on by itself; if it still can't connect, go back to "Set up phone control" and pair again.

**Can't find wireless debugging on my phone?** Some phone systems leave it out. You can start the phone helper from a computer over USB instead; see the [setup guide](docs/setup-guide.md).

**Some screens can't be read or captured?** Pages like payments and password entry block screenshots, so Claire asks you to take over there.

**Can I use a model running on my own computer?** Yes: pick "Custom" as the provider and enter its address on your local network.

**Is the app in English?** Yes, by default. The UI is translated into Arabic, Persian, Simplified Chinese, Traditional Chinese, Japanese, Korean, Spanish, Portuguese, Russian, Indonesian, Turkish, Vietnamese and Uyghur (Arabic and Latin script), follows your system language, and can be switched in Settings › Language.

**Where do updates come from?** Only from this repository's [Releases](https://github.com/kilvz/Claire/releases); you can also upgrade in the app from About › Check for updates.

More answers are in the [FAQ](docs/faq.md).

</details>

## Community & contributing

- **Docs**: all docs and a suggested reading order are in the [docs index](docs/README.md)
- **Upstream**: Claire follows [Mika](https://github.com/wangzan101/Mika); upstream features are merged regularly and adapted to Claire
- **Community**: join the [X group chat](https://x.com/i/chat/group_join/g2116926829198246025/48B52j5svL); to reach the original author on WeChat, scan the QR code in the app under About › Contact the author (mention Claire in your request)
- **Follow the original author**: X [@wangzan101](https://x.com/wangzan101)
- **Report a problem**: [open an issue](https://github.com/kilvz/Claire/issues/new/choose); About › Send feedback in the app can attach diagnostics
- **Contribute**: add usage knowledge for an app or website (plain text, no code needed), or contribute code; see the [contributing guide](.github/CONTRIBUTING.md)

## License

[Apache-2.0](LICENSE) · [NOTICE](NOTICE) · [Third-party components](licenses/THIRD_PARTY_NOTICES.md)

Claire is a modified fork of [Mika](https://github.com/wangzan101/Mika); the upstream `NOTICE` attribution is preserved and the changes are documented in `VERSION.md` and the repository history.
