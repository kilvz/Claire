<div align="center">

<img src="docs/media/logo.png" alt="Claire" width="88" />

# Claire

**An AI assistant that lives on your phone: say what you need, and it works your apps and the web until it's done.**

Claire is a fork of [Mika](https://github.com/wangzan101/Mika) by [Wang Zan](https://github.com/wangzan101), kept under the same [Apache-2.0](LICENSE) license. It keeps Mika's engine and gives it its own defaults: English first, and OrcaRouter as a built-in model provider.

<a href="https://github.com/wangzan101/Mika/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/media/readme/download.en.dark.svg" /><img src="docs/media/readme/download.en.light.svg" height="102" alt="Download APK" /></picture></a>&nbsp;<a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/media/readme/star.en.dark.svg" /><img src="docs/media/readme/star.en.light.svg" height="102" alt="Star" /></picture></a>

<sub>Android 10+ · Open source and free · No server · No root</sub><br/>
<sub><a href="#get-started-in-three-steps">Get started ↓</a> · <a href="docs/README.en.md">Docs</a></sub>

<a href="https://github.com/wangzan101/Mika"><img src="https://img.shields.io/github/stars/wangzan101/Mika?style=flat&logo=github&label=Star&color=FFD700" alt="Star" /></a> <a href="https://github.com/wangzan101/Mika/releases"><img src="https://img.shields.io/github/downloads/wangzan101/Mika/total?label=downloads&color=2ea043" alt="downloads" /></a> <a href="https://github.com/wangzan101/Mika/releases/latest"><img src="https://img.shields.io/github/v/release/wangzan101/Mika?include_prereleases&label=version" alt="version" /></a> <a href="https://trendshift.io/repositories/326940#achievements"><img src="https://img.shields.io/badge/Trendshift-%231%20Kotlin%20daily%20%26%20weekly-555" alt="Trendshift" /></a>

<br/>

English · [简体中文](docs/readme/README.zh-CN.md) · [繁體中文](docs/readme/README.zh-Hant.md) · [日本語](docs/readme/README.ja.md) · [한국어](docs/readme/README.ko.md) · [Español](docs/readme/README.es.md) · [Türkçe](docs/readme/README.tr.md) · [Tiếng Việt](docs/readme/README.vi.md) · [Português](docs/readme/README.pt.md) · [Русский](docs/readme/README.ru.md) · [Bahasa Indonesia](docs/readme/README.id.md) · [العربية](docs/readme/README.ar.md) · [فارسی](docs/readme/README.fa.md) · [ئۇيغۇرچە](docs/readme/README.ug.md) · [Uyghurche](docs/readme/README.ug-Latn.md)

<br/>

<img src="docs/media/wechat-send-side.gif" alt="From one sentence, Claire opens WeChat on its background screen, finds the contact and sends the message" width="640" />

<sub>"Send a message to File Transfer": Claire's chat on the left, each step on its background screen on the right (4× speed; chat list blurred)</sub>

</div>

## Why Claire

- **English by default.** Claire starts in English, and the agent's own instructions are written in English. The app UI comes in English plus 12 translations and follows your system language; switch it in Settings › Language.
- **OrcaRouter built in.** One API key reaches over 200 models through an OpenAI-compatible endpoint, including a free model (orcarouter/free) and one that picks the model for you (orcarouter/auto). Get a key at [orcarouter.ai/console/token](https://www.orcarouter.ai/console/token) and add it under Settings › Model.
- **Its own versioning.** Claire 2.9.0 tracks upstream Mika through commit `644d3d2f2`. See [VERSION.md](VERSION.md) for how versions are numbered.
- **Same engine, current features.** Everything upstream Mika does — operating apps on a background screen, browsing the web, the Linux sandbox, schedules, skills and memory — is here, including the latest voice, calling, video and settings work.

## Get things done with one sentence

<table>
<tr>
<td align="center" width="33%"><img src="docs/media/wechat-group.gif" width="230" alt="Reads through a WeChat group and summarizes today's chat" /><br/><b>"What did the group talk about today?"</b><br/><sub>Scrolls through the chat in the background, then sums it up</sub></td>
<td align="center" width="33%"><img src="docs/media/amazon-cart.gif" width="230" alt="Picks a charger on a shopping site and adds it to the cart" /><br/><b>"A charger under $30, rated 4.5 stars or more"</b><br/><sub>Adds the pick to the cart and stops before checkout</sub></td>
<td align="center" width="33%"><img src="docs/media/xhs-summary.gif" width="230" alt="Summarizes a creator's recent posts" /><br/><b>"What has this creator posted lately?"</b><br/><sub>Opens the app, reads post by post, then sums it up</sub></td>
</tr>
</table>

You can also say:

- **Apps**: "Sum up what the group chatted about today"; set Mika as the default digital assistant and long-press the power button to call it with the current screen <sub>(works with any app, no root, no per-app integration; logins, verification codes and payments are handed to you)</sub>
- **Web**: "See what people say about these earbuds and sum up the pros and cons", "Download this paper's PDF and translate it into Chinese" <sub>(a built-in desktop-class browser that stays signed in, downloads and uploads)</sub>
- **Files**: "Transcribe this recording and turn it into meeting notes", "Combine the tables in these screenshots into one Excel sheet" <sub>(each conversation has a Linux sandbox that runs Python, Node and shell)</sub>
- **Create**: send a photo, "change the background to a beach"; "make a 5-second video from this photo" <sub>(images with OpenAI or Gemini, videos with Volcengine Ark Seedance or OpenAI, all on your own key)</sub>
- **Calls**: "Call the repairman and ask what time he can come fix the AC tomorrow"; after a call, draft a follow-up message <sub>(Standard mode: speech recognition → your chat model → speech synthesis, any models; or Realtime with OpenAI Realtime, Volcengine Ark Doubao, or Google Gemini Live)</sub>
- **Phone data**: "Move tomorrow's meeting to 4 and text everyone invited", "What was that verification code just now?", "Turn on Do Not Disturb and turn it off at 7 tomorrow"
- **Automation**: "Do my daily check-ins in these shopping apps, and every day at 8 from now on", "Tell me when this drops by more than $50"
- **Mini apps**: "Make me a water-intake tracker", "How much water did I drink this week?" <sub>(little tools Mika builds in chat, each with its own data and screen; scheduled tasks and reminders can write into them)</sub>

## Call it from anywhere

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

<table>
<tr>
<th colspan="2" align="center">🤖 Any AI product can call Mika</th>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="docs/media/readme/remote-doubao.webp" width="360" alt="In Doubao, say &quot;use Mika MCP, open Settings and look up this phone's model&quot;; Mika opens Settings in the background and replies with the model, system, chip, memory and storage" /><br/><b>Doubao</b><br/><sub>"Open Settings and tell me this phone's model"</sub></td>
<td align="center" valign="top" width="50%"><img src="docs/media/readme/remote-workbuddy.webp" width="360" alt="In WorkBuddy, say &quot;use Mika MCP to open Xiaohongshu and see what's there&quot;; Mika opens the app and lists the posts on the feed" /><br/><b>WorkBuddy</b><br/><sub>"Open Xiaohongshu and see what's there"</sub></td>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="docs/media/readme/remote-today.webp" width="180" alt="In Today, say &quot;open the first three jobs and just say hi&quot;; Mika opens each job on the app, greets the recruiter and moves on, then reports all three as delivered" /><br/><b>Today</b><br/><sub>"Open the first three jobs and say hi"</sub></td>
<td align="center" valign="top" width="50%"><img src="docs/media/readme/remote-manus.webp" width="180" alt="In Manus, ask to send a message to a test group; Mika opens WeChat, finds the group, sends the message and confirms it appeared" /><br/><b>Manus</b><br/><sub>"Send a message to the test group on WeChat"</sub></td>
</tr>
</table>

| From | How |
|---|---|
| **Floating capsule** | In any app, tap the capsule and pick **Ask about this screen** to send it what you're looking at: "how should I reply?", "save these places"; you can also type or speak |
| **Long-press power** | Once Mika is the default digital assistant, long-press to call it with the current screen attached |
| **Phone calls** | Answers and places calls for you, then writes up a summary and follow-up messages |
| **Other AI products** (Doubao, Manus, Today, WorkBuddy…) | Open **Use from other AIs** and connect it; that AI then talks to Mika just like you ([use Mika from a computer](docs/computer.en.md)) |

## Get started in three steps

1. **Install**: download the APK from [Releases](https://github.com/wangzan101/Mika/releases/latest).
2. **Connect a model**: in Settings › Model, enter an API key, or just sign in with a ChatGPT, xAI or OpenRouter account ([models and sign-in](docs/models.en.md)). Models are billed at the provider's prices; Mika itself is free.
3. **To operate phone apps**: follow the "Set up phone control" wizard in Settings and pair wireless debugging on the phone once ([setup guide](docs/setup-guide.en.md)). Skip this if you only want chat, web and files.

Then try saying: "Set alarms for 9:40 and 10:00 tomorrow morning".

> 💡 Have a computer handy? Send this to the AI agent on it and it will set everything up for you:<br/>
> `Follow https://github.com/wangzan101/Mika/blob/main/docs/install-with-agent.en.md to install Mika on the Android phone connected over USB.`

<sub>Several demos use apps popular in China: WeChat is the main messaging app there, and Xiaohongshu (RED) is a lifestyle and social platform. Claire isn't tied to them; it works with any app or website on your phone.</sub>

## New in 2.10

- **Pictures in Telegram.** A task that exports an image now delivers it to the Telegram chat as a photo instead of leaving it only in `Download/Claire`; an image Telegram rejects on its own size or dimension limits arrives as a file with the original bytes.
- **Live on-device dictation.** The bundled Zipformer English 20M pack writes words while you speak, with no network, no quota and no length cap; select it under Settings › Models › Voice input. The downloadable Zipformer Multilingual pack does the same for Arabic, English, Indonesian, Japanese, Russian, Thai, Vietnamese and Chinese from Settings › Models › Voice input › Offline voice packs. Live packs are always chosen explicitly: "Auto" and fallback chains keep using whole-utterance packs such as Whisper Base, which remains the recommendation for English and Indonesian.
- **Offline voice packs.** Voice input can run entirely on the phone with a downloaded voice pack: Whisper Base, covering English and Indonesian. Download it in Settings › Models › Voice input › Offline voice packs, import it from a file when the phone is offline, or fetch it through a mirror; every file is checked against its checksum. "Auto" falls back to an installed pack when the system recognizer cannot be used, and the pack stays selected across downloads, updates and restores.
- **Settings search reaches inside pages.** Searching settings now finds individual rows and switches, then scrolls to the row and highlights it.
- **Better conversations and models.** Branching a conversation copies its generated images, audio and video; a conversation's own main model now applies to tasks it starts; model groups retry a rate-limited member once before moving on; exports list missing or oversized attachments.
- **Capsule and phone fixes.** Dragging the capsule out of its edge half-circle follows the finger from the first frame, and the stock PIN field on the lock screen is recognized correctly again.
- **Everything from 2.9 stays.** Offline voice packs, settings search, conversation branching, per-conversation models, capsule and lock-screen fixes, and the earlier voice, phone-call and reliability features.
## What it can do

By default Mika runs in **Autonomous mode** and just does everything; turn it off under Settings › Phone control and Mika checks with you first before paying, calling, or uninstalling and resetting apps ([what Mika asks first](docs/modes.en.md)). For the details of each feature, see [features in detail](docs/features.en.md).

<details>
<summary>Apps and websites with built-in usage knowledge (anything not listed still works)</summary>

The names are shown as they appear in the knowledge files.

<!-- generated:knowledge:start -->
<!-- Generated by ./gradlew updateReadme; do not edit by hand -->
| Category | Built in |
|---|---|
| **Apps** | 阿里巴巴, 支付宝, Amazon, Android 设置, 百度, 百家号, 哔哩哔哩, BOSS直聘, ChatGPT, Chrome, 得到, 大众点评, Discord, 抖音, 飞书, GitHub, Gmail, Google Calendar, Google Drive, Google Maps, Instagram, 京东, 即刻, 快手, 领英, 美团, 美团外卖, Netflix, 拼多多, QQ, QQ邮箱, QQ音乐, Reddit, Slack, Spotify, 淘宝, Telegram, TikTok, 今日头条, Uber, Uber Eats, 微信, 微博, WhatsApp, X, 闲鱼, 小黑盒, 小红书, YouTube, 知乎 |
| **Websites** | China Railway 12306, 1688, Amazon, Baidu Search, Bilibili, Google Calendar, Ctrip, Dianping, Douban, Douyin, GitHub, Instagram, JD.com, Gmail, Google Maps, Meituan, Taobao, Telegram, Baidu Tieba, Baidu Hot Search, Weibo, Sogou WeChat, WhatsApp, Xiaohongshu, Xiaoyuzhou, QQ Music, YouTube, Zhihu, BOSS Zhipin |
| **How-to skills** | App built-in functions, Change Claire's own settings, Turn content into text, Work with PDF documents, Get to the bottom of something, Messages and email, Make a mini app, Write a skill |
<!-- generated:knowledge:end -->

</details>

<details>
<summary>Supported model providers</summary>

<!-- generated:providers:start -->
<!-- Generated by ./gradlew updateReadme; do not edit by hand -->
Presets for DeepSeek, 通义千问, 阿里云百炼 Token Plan, Kimi, 智谱, 智谱 Coding Plan, 硅基流动, 火山方舟, 火山方舟 Coding Plan, 火山方舟 Agent Plan, MiniMax, 阶跃星辰, 腾讯混元, 百度千帆, OpenRouter, OpenCode Go, Anthropic, Gemini, OpenAI, xAI, Mistral, Groq, Cloudflare Workers AI, Ollama, LM Studio and more; for any other provider pick Custom (自定义), which takes any OpenAI-compatible, Anthropic, Gemini or OpenAI Responses endpoint.
<!-- generated:providers:end -->

You can also skip the key and sign in with a ChatGPT (Go / Plus / Pro / Business), xAI / Grok or OpenRouter account. Steps for adding a model, and what to know about each sign-in, are in [models and sign-in](docs/models.en.md).

</details>

## Get started in three steps

Chat, web and files work from Android 10; operating apps needs Android 12, and **Android 14+ is recommended**. Not sure your phone is up to it? Run Settings › Phone control › **Compatibility self-check**: it takes about a minute, and you can [send us the results](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml) in one tap.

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

- **There is no Mika server**: what you say and what's on your screen go only to the model provider you set up; API keys are stored encrypted on the phone; memories, conversations and run records stay on the device (Android backup and phone transfer carry them to a new phone, without the keys), and update checks only contact GitHub and the update mirrors listed under About (on by default; you can edit them or turn them off).
- Memory keeps only preferences and ways of doing things you've clearly told it, and you can view, edit or delete them; passwords, codes and card numbers are kept only when you ask it to remember them.
- Operating third-party apps and websites automatically may break their terms of service, so use your own judgment. For anything important, check the results ([disclaimer](docs/disclaimer.en.md)). Apps like WeChat run their own risk controls and may show a security warning or restrict login when operated automatically: keep the pace moderate and be careful with important accounts.

<details>
<summary><b>FAQ</b></summary>

**Wireless debugging turned itself off?** Android turns it off when you change Wi-Fi or restart. With your permission, Claire turns it back on by itself; if it still can't connect, go back to "Set up phone control" and pair again.

**Can't find wireless debugging on my phone?** Some phone systems leave it out. You can start the phone helper from a computer over USB instead; see the [setup guide](docs/setup-guide.md).

**Some screens can't be read or captured?** Pages like payments and password entry block screenshots, so Claire asks you to take over there.

**Can I use a model running on my own computer?** Yes: pick "Custom" as the provider and enter its address on your local network.

**Is the app in English?** Yes, by default. The UI is translated into Arabic, Persian, Simplified Chinese, Traditional Chinese, Japanese, Korean, Spanish, Portuguese, Russian, Indonesian, Turkish and Vietnamese, follows your system language, and can be switched in Settings › Language. The built-in app and website knowledge is written in English, with on-screen names kept in the language they appear in (often Chinese), so you can use Claire entirely in English.

**Where do updates come from?** Only from this repository's [Releases](https://github.com/kilvz/Claire/releases); you can also upgrade in the app from About › Check for updates.

More answers are in the [FAQ](docs/faq.md).

</details>

## Community & contributing

- **Docs**: all docs and a suggested reading order are in the [docs index](docs/README.en.md)
- **Community**: join the [X group chat](https://x.com/i/chat/group_join/g2116926829198246025/48B52j5svL); to reach the author on WeChat, scan the QR code in the app under About › Contact the author (mention Mika in your request)
- **Follow the author**: X [@wangzan101](https://x.com/wangzan101)
- **Report a problem**: [open an issue](https://github.com/wangzan101/Mika/issues/new/choose); About › Send feedback in the app can attach diagnostics
- **Contribute**: the easiest start is adding usage knowledge for an app or website (plain text, no code needed); code contributions are welcome too, see the [contributing guide](.github/CONTRIBUTING.md)

<p align="center"><a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/media/readme/star-card.en.dark.svg" /><img src="docs/media/readme/star-card.en.light.svg" width="640" alt="If Mika saves you time, give it a star — it helps more people find it." /></picture></a></p>

## Star History

<a href="https://star-history.com/#wangzan101/Mika&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&theme=dark&v=20261125-2135" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&v=20261125-2135" width="600" />
  </picture>
</a>

## Contributors

Thanks to everyone who has helped build Mika:

<a href="https://github.com/wangzan101/Mika/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=wangzan101/Mika&max=100&columns=12" alt="Contributors" />
</a>

## License

[Apache-2.0](LICENSE) · [NOTICE](NOTICE) · [Third-party components](licenses/THIRD_PARTY_NOTICES.md)
