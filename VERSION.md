# Claire versioning

Claire follows the same versioning scheme as Kai-custom: `a.b.c` with a
recorded base version.

- **Claire version:** 4.1.1 (versionCode 91)
- **Base version:** upstream Mika, merged through commit `530dbc8b2` (29 December 2026)
- **Package:** `com.kilv.claire` since 1.1.0 — installs alongside Mika
  (1.0.0 was still `com.wangzan101.mika` and could not install next
  to it).

## Bump rules

- Patch / minor fix: bump `c` — 4.0.0 → 4.0.1
- New feature or functionality: bump `b` — 4.0.0 → 4.1.0
- Major / breaking change: bump `a` — 4.0.0 → 5.0.0
- Upstream ports bump according to what the ported commits actually contain:
  fixes → `c`, new functionality → `b`, breaking/major change only → `a`. Never
  bump `a` merely because upstream moved.
- `versionCode` in `app/build.gradle.kts` increments on every release
  (it continues upstream's numbering).

## Releases

- 4.1.1: ported the latest upstream fixes through 29 December 2026. Scheduled tasks reschedule due calendar runs when an execution window is edited, keep DST-skipped slots inside the window, invalidate pending condition checks on schedule edits and preserve the first-run floor across timezone changes; runs that finish without a run record still report in their owning chat; phone collection keeps the item-limit completeness note, skips duplicate sticky bars and reuses whole-screen scroll results, typing prefers the previously successful input when names collide, and parallel timelines keep failed tools; chat restores draft project ownership after process restart and keeps generated media when re-asking with attachments; Telegram keeps the original topic for delayed and redelivered replies, Slack and Discord keep retry positions and merge offline/live DMs correctly, Discord recognizes sticker_items and Feishu keeps pending notifications; backup scratch and rollback files cannot overwrite real files and cleanup preserves active staging directories; read-aloud settings recover from unreadable migrated catalogs, old ElevenLabs preset voices are cleared, and an unset ElevenLabs voice falls back to the account's first voice; the sandbox startup probe follows the network setting, desktop web drags follow the initiating finger, and the CLI preserves structured errors when response bodies are interrupted.
- 4.1.0: expanded provider abilities across the curated list. OpenRouter gains images, video, speech recognition and text-to-speech; OrcaRouter gains images, video and voice; Requesty, Together AI, DeepInfra, SambaNova and Mistral gain images and voice; Vercel AI Gateway and Token Harbor gain images; xAI gains video; Perplexity joins as a chat and search provider; Tavily, Brave Search, Serper, Perplexity Search and Zhipu Web Search join web search; Zhipu gains web search, Tencent Hunyuan gains Hunyuan Image and Video, Baidu Qianfan gains image generation, MiniMax International shares MiniMax's full image/video/voice set, Xiaomi MiMo and iFlytek Spark gain chat presets, and StepFun gains speech recognition and synthesis. The model-facts catalog was refreshed and now covers every preset that has a models.dev entry, including Perplexity and Xiaomi MiMo. Release assets now include the smaller arm64 APK beside the universal APK.
- 4.0.0: ported the latest upstream fixes (through 28 December 2026, upstream 0.1.74). PRoot seccomp acceleration turns itself off when it cannot start a command and sandbox launch failures report the launcher reason; Android 14+ keeps reading the screen after screen off; scheduled tasks created in chat report their result in that chat too, calendar previews include schedules starting exactly at the preview start, and phone_collect notes when the page limit may leave more results; Telegram topic replies stay in the right topic; gateways rejecting an unnamed optional field get a retry without optional fields; sensitive-data filters use the password and code words of all supported languages; Arabic wording/direction/plurals and Portuguese phone-control naming are cleaned up; interrupted backup temp folders are cleaned at startup. The bundled model-facts catalog now covers all provider presets that have a models.dev entry (Hyperbolic, Baidu Qianfan and Volcengine Ark Agent Plan do not). English-only sweep continues: no Chinese in comments, docs, bundled skills/knowledge prose, sample mini apps or non-Chinese UI, and native language names in the picker are localized (Simplified Chinese / Traditional Chinese / Japanese).
- 3.0.0: ported the latest upstream work (through 26 December 2026). ChatGPT Skydive live control opens from the chat menu so your own ChatGPT account can operate a live virtual screen in real time; in-app voice calls also work on Google Gemini Live. Read aloud plays or stops single messages, stops from the notification shade and can follow each conversation. Read-only tools marked parallel-safe run together in one round and the compatibility self-check runs independent checks in parallel. On Android 13+ Claire types through the native accessibility InputMethod channel with read-back, treats full-width and half-width text as one and retypes a wrong result. Providers gain encrypted custom HTTP headers with an {{apiKey}} placeholder, image and video models can be picked from an existing model list, OpenCode Go uses the documented /inference path, and new presets cover Vercel AI Gateway, Token Harbor, OpenCode Zen, Cerebras, Together AI, Fireworks AI, DeepInfra, Nebius Token Factory, SambaNova, Cohere, Hyperbolic, Chutes, Requesty, NVIDIA NIM, Z.ai, Moonshot AI, MiniMax International and Baseten (OrcaRouter kept). Calls follow the app language end to end, replies get quote annotations, the autonomy switch is back on by default, accessibility stays off once turned off by the user, and the whole tree is English-only with 15 UI languages (Uyghur added).
- 1.0.0: first release (OrcaRouter, English by default).
- 1.1.0: own applicationId `com.kilv.claire` + app label Claire, so
  it installs alongside Mika instead of conflicting with it.
- 1.2.0: full Claire identity — the app calls itself Claire
  everywhere (settings, captions, prompts, phone-call greetings),
  the in-app updater checks `kilvz/Claire` releases, the author
  points at Kilv (`@KilZT`, his WeChat QR), and its own folders are
  `Pictures/Claire`, `Download/Claire`, `Music/Claire`.
- 1.2.1: release-signed with Claire's permanent keystore (GitHub
  secret `ANDROID_KEYSTORE_BASE64`, local backup
  `~/workspace/keystores/claire-release.keystore`). 1.2.0 was
  debug-signed and could not install over 1.1.0 — GitHub runners
  generate a fresh debug key per run, so the signatures never
  matched. From 1.2.1 on, releases install over earlier
  `com.kilv.claire` builds; 1.1.0 still needs one manual uninstall.
- 1.3.0: Antigravity provider — sign in with a Google account (your
  own OAuth client id/secret from a Google Cloud project or your own
  Antigravity install) and use its quota; Telegram bot channel in
  Settings, directly below WeChat (bot token + chat id, send/receive
  via the Bot API).
- 1.3.1: removed the Antigravity provider (Google sign-in) again;
  the Telegram bot channel stays.
- 1.3.2: the Telegram bot shows "typing..." while a channel task runs
  (refreshed every 4 s, stops when the task ends), and the "Got it —
  your task is registered." notice is sent only for the very first
  task after the bot is set up, not for later tasks.
- 1.3.3: Telegram gets its own paper-plane icon (`MikaIcons.Telegram`,
  drawn in the same hand-drawn stroke style) on the Settings home row
  and the Telegram settings header — it no longer shares the two-bubble
  `Chats` icon with WeChat.
- 2.0.0: rebase onto upstream Mika 0.1.51 — all 198 upstream commits
  since v0.1.50 ported (main `a85b8a7b`, 23 Nov 2026), cherry-picked in
  order: in-app voice calls (live subtitles, 13 voice vendors), MCP
  guided catalog (74 services, one-click auth), WeChat result push +
  intent gate, teach/learning, new providers (Cloudflare Workers AI,
  OpenDesign Go, OpenAI Fast/Ultrafast, model groups with failover),
  sandbox limit/timeout fixes, multi-file share to draft, and the
  23 Nov file splits + directory restructures (ui files into feature
  `ui/` packages, core packages regrouped, repo root layered).
  Claire's own work survives untouched: full rebrand, OrcaRouter
  preset, Telegram channel (typing indicator, first-only "Got it",
  paper-plane icon), permanent-keystore signing. No release tag yet —
  2.0.0 is merged to main; the release is a later call.
- 2.0.1: the "Voice input isn't ready" sheet now explains what the
  built-in speech recognition does and offers to install it — a button
  opens Speech Services by Google on the Play Store, so phones that
  ship without a recognizer can get one instead of only being told to
  pick a cloud provider.
- 2.1.0: English-first throughout. Every LLM prompt, tool description,
  call script, skill, built-in knowledge note, plugin manifest and doc
  is English, so the assistant no longer drifts into Chinese when the
  user writes in English. Chinese and the other UI languages remain as
  translations for users who choose them; Chinese-specific matching
  data and test fixtures are unchanged.
- 2.1.1: voice fixes. The on-device and streaming speech tests can be
  stopped — while a live engine is listening the test button becomes
  Stop, so "Say a sentence" finishes and verifies instead of running
  forever with the button disabled. Sherpa models can be downloaded
  directly from the speech selection page, a missing model explains
  that it needs downloading, and an archive without all four model
  files fails without leaving a partial model behind. Google speech
  services use their current Play Store name, Speech Recognition &
  Synthesis.
- 2.1.2: the multilingual on-device speech model loads as the
  zipformer2 export it is, so testing or using it no longer closes the
  app. Downloads keep running after leaving the page and show an
  unpacking step once the bytes arrive; the speech test waits for that
  to finish instead of reporting the model as missing. While listening,
  microphone updates no longer replace what was already heard, and a
  finished test shows the transcript. When Google's speech app is
  installed but Android offers no recognition service, the missing-voice
  sheet opens its settings instead of a store page that says Installed.
- 2.1.3: built-in speech recognition now uses a Google recognizer that is
  installed even when the phone has no default recognition service set,
  instead of showing install instructions. It looks for the service in
  Speech Recognition & Synthesis, the Google app and Android System
  Intelligence, tries them by name when Android offers no default, and
  moves on to the next one when the current one fails. On-device speech
  models load in the background, so the listening card appears at once
  instead of the voice button freezing while a large model loads, and
  speech from that moment is kept.
- 2.2.0: ported upstream Mika through commit `7f7a93155` (24 Nov 2026).
  The new front desk answers in a sentence or two while background tasks
  do the work: in chat and voice calls it dispatches tasks, takes
  additions and corrections, answers their questions, reports progress
  from the task board, and stops them — always with the user's whole
  original sentence. Voice calls now live in the conversation timeline
  with call records, tasks can be branched or re-asked from any finished
  turn, phone calls can ask the owner a question with a reply
  notification, and there is a new file library. Existing English copy,
  the international default provider, and the Google speech fix are
  kept.
- 2.2.1: ported upstream Mika through commit `6d364993f` (24 Nov 2026).
  The chat and settings pages are now a plain, flat style: white chat
  page with solid bubbles and no translucent layers, a three-block top
  bar, settings and AI call pages as light-grey groups with bare icons,
  and one shared borderless input field. The sidebar opens with browser,
  Teach Claire and AI calls as three cards and a lighter chat list; the
  plus panel groups camera, album, files and clipboard above Teach
  Claire, Skills and Saved. Only Claire is visible to the user now: chat,
  call and phone prompts, tool text and earlier turns never mention a
  front desk or background task, and the newest result Claire gave is
  kept in full so follow-ups about it still work. Take over, allow once,
  continue and stop happen directly on the card in the chat, progress
  lives in the bar above the message box, and cards appear only when
  something needs the user. AI call setup is redone automatically after a
  restart when Android dropped it, and web links from settings, About and
  answers open in Claire's own browser in a new tab. Existing English
  copy, the international default provider, and the Google speech fix are
  kept.
- 2.2.2: documentation and computer-tools pass. Every doc now calls the
  product Claire instead of upstream Mika: the README, feature guide,
  setup guide, install-with-an-agent guide, MCP and CLI pages, FAQ,
  computer pages, and the developer docs. Install commands point at
  `kilvz/Claire` releases and use the real package `com.kilv.claire`,
  APK name `Claire-<version>.apk`, accessibility component and external
  file paths; the CLI/Skill docs use Claire's `v2.2.x` tags. The bundled
  `mika` CLI now defaults to the `com.kilv.claire` package, so `mika
  connect` finds Claire without `--package`, and its messages say Claire.
  Existing English copy, the international default provider, and the
  Google speech fix are kept.
- 2.3.0: ported upstream Mika through commit `7ff1703f6` (25 Nov 2026)
  and added OpenCode Go sign-in. The model screen now offers OpenCode Go
  in the account sign-in group: Claire shows a short code, OpenCode's page
  confirms it, and each model then calls the protocol and address named in
  OpenCode's own model list. The interface speaks Vietnamese, the empty
  chat page is redesigned around a larger greeting with a swipeable promo
  card and two rows of example pills, and the composer turns its send
  arrow into a stop button while a reply or task is running. Settings
  pages keep their scroll position on back, task pause, voice-call step
  cards and followed-run controls are steadier, proactive listening
  re-registers after the system drops it, shared drafts honor their size
  tiers, and the sandbox source pack includes copyleft pip wheels.
  Existing English copy, the international default provider, and the
  Google speech fix are kept.

- 2.3.1: MCP tools now carry readable names that include the connector,
  so calls to GitHub, filesystem and other servers stay distinct even
  when two connectors share a label; a failed tool call is shown under
  the connector it belongs to instead of its internal name. The MCP
  catalog's Everything preset starts correctly and every preset
  description is translated. Run records, cancellation summaries and
  attachment lines now use English markers (older conversations still
  open), and the voice-briefing authorization phrase follows the
  interface language.

- 2.3.2: the shell transport picker's labels are centered and no
  longer clipped, so Auto, wireless debugging and Shizuku stay readable
  at any text size or display density. The build is warning-clean
  again: deprecated Android calls were replaced with their current
  equivalents (parcelable reads, call state, screen-reader checked
  state, predictive back, display metrics), the test compilations opt
  in to the coroutine and serialization APIs they use, and the few
  calls with no replacement are suppressed with the reason documented.
  The Gradle end-of-life notice is informational and the pinned
  Gradle/AGP/Kotlin versions still match upstream.

- 2.3.3: conversation titles stay in the language of the first message.
  An English chat no longer gets a Chinese title: the title prompt now
  asks for the message's language first, and a title that switches
  scripts is ignored, with the chat showing the user's first message
  instead. English titles are no longer cut off mid-word by the old
  16-character limit.

- 2.4.0: version bump only; no functional changes from 2.3.3.

- 2.5.0: the Telegram settings page shows a QR code for the saved bot
  once its @username is known (fetched once from Telegram with `getMe`
  and cached). Scan it with another phone to open the bot in Telegram,
  then tap Start. The token and chat ID setup is unchanged.

- 2.6.0: the Telegram settings page can scan a QR code to set the bot
  up — point the camera at a code holding the bot token from @BotFather
  (optionally `token|chatId`) and the bot is saved automatically, no
  manual token entry. A token alone fills the token field; the chat ID
  is still asked for. CameraX + ML Kit barcode scanning.

- 2.11.0: ported upstream Mika through commit `6fdd16bd5` (28 Nov
  2026). AI phone calls, their summaries and the pre-call briefing now
  follow the app language, and hang-up detection understands every
  supported language instead of Chinese only. The voice page can stop a
  running recognition, read-aloud or preview test, non-realtime
  recognition tests show a live waveform and finish after a pause, and
  each model's capabilities have their own row with test, preview and
  stop controls. Recognition language opens a bottom sheet, read-aloud
  speed and length use number dialogs, and built-in recognition reports
  a runtime failure as "couldn't start" and retries online once. Sharing
  images and videos from a task works again, lock-screen PIN detection
  handles editable PIN fields, Honor and MagicOS keyguards unlock through
  fallback window lists, and the self-check reports a virtual display
  without its own focus as partial support. In WeChat, the owner's stop
  command now stops running, queued and not-yet-started tasks in that
  chat. Chat history loads off the main thread, call transcripts keep the
  order things were said, Markdown export escapes list and heading
  markers, and the front desk no longer announces a task as started
  twice. Shared plumbing behind file sharing, atomic writes, app
  launching and voice streaming was consolidated with no behavior change.

- 2.12.0: ported upstream Mika through commit `6e8bbb76b` (28 Nov
  2026). Chat stays usable while work runs: conversations can be switched
  or created, and new tasks can start, with only tasks that operate the
  phone waiting for a free phone seat; the old busy hint is gone.
  Scheduled tasks can carry a pre-authorized AI call number. Call History
  cards are rebuilt with a follow-up draft dialog and end reasons in the
  app language, the dial brief, questions pill and call settings are
  polished, and call prompts are provider-neutral with a default greeting
  that follows the app language. The image-model and read-aloud settings
  pages, chat audio cards and the Connect-to-computer instructions are
  translated in every supported language. Lock-screen unlock warns when
  no credential is saved, streaming replies recover when a gateway keeps
  sending keep-alive comments, and the MCP guide names its stdio
  exemption. Existing English copy, Claire branding and the international
  default provider are kept.

- 2.13.0: ported the latest upstream work (through 7 Dec 2026).
  Mini apps can be created, imported and shared, each with its own
  database and screens; the floating capsule opens an arc of shortcuts
  and keeps finished results until viewed. Private Telegram, Discord
  and Slack DM channels join WeChat. Chat messages can be edited in
  place with an edit history, conversations export to PDF, AI calls can
  be recorded, and in-app calls work on OpenAI realtime, including
  self-hosted servers. On-device dictation sends automatically when you
  stop speaking, read-aloud gains MiMo voices, and calls warn when the
  phone's own recorder or call assistant is holding the audio. Settings
  gain project environment variables, a messaging-channels hub, model
  group and app-access polish, and many reliability fixes. Existing
  English copy, Claire branding and OrcaRouter are kept.

- 2.12.1: choosing a voice model no longer crashes when the saved voice
  settings cannot be read or written. Selecting the phone's built-in
  recognition or turning voice input off keeps the previous choice and
  says the change could not be saved; the speech-to-text page explains
  an unreadable voice catalog and offers a repair action, and a failed
  save shows a note instead of closing the page. Downloaded voice packs
  that are missing from the catalog are registered again when the page
  opens or after a repair, so they no longer need a restart to reappear.

- 2.10.3: the task tray says what a running task is doing even when
  Claire wrote no progress note (it falls back to the tool's reason and
  then to the task's reported progress). Built-in prompts, tool names,
  code comments and documentation are now entirely in English; Chinese
  remains only where the app must recognize or display it.

- 2.10.2: a promise is backed by work. The front desk must call a tool in
  the same turn as a first-person commitment ("On it, I'll …", "Let me
  check …", "I'm checking …"); when a text-only reply still promises
  something and no tool took effect, one silent corrective turn asks the
  model to dispatch it with the user's exact words. A rejected or failed
  dispatch counts as not started, so a paraphrased request is retried
  instead of being left as a promise.

- 2.10.1: pictures now arrive in Telegram. An image a task exports
  (share_file's PNG, JPEG, GIF or WebP) is sent into the chat as a
  photo, instead of being left only in `Download/Claire`. When
  Telegram's own photo size or dimension limits reject one, the
  original bytes go as a file rather than failing; an upload that
  cannot be confirmed is reported and never re-sent automatically.

- 2.10.0: live on-device dictation. Selecting the bundled Zipformer
  English 20M pack writes words as you speak, with no network, no quota
  and no length cap; the downloadable Zipformer Multilingual pack does
  the same for Arabic, English, Indonesian, Japanese, Russian, Thai,
  Vietnamese and Chinese. Live packs are always chosen explicitly —
  "Auto" and fallback chains keep using whole-utterance packs such as
  Whisper Base, which stays the recommendation for English and
  Indonesian — and calls keep their existing dictation. The streaming
  engine shares one loaded model across sessions, so starting and
  stopping dictation does not reload 45 MB each time; loading starts on
  press and audio queues meanwhile, so the first words are not lost.

- 2.9.0: merges the latest upstream Mika (through `644d3d2f2`) and
  adopts its offline voice-pack system. Voice input can run wholly on the
  phone with a downloaded Whisper Base pack for English and Indonesian,
  with download, file import, mirrors, checksum verification and an Auto
  fallback when the system recognizer is unusable. The catalog is curated
  to that one pack. Live/streaming on-device transcription is absent in
  this release and returns in 2.10. Also: settings search finds rows inside
  pages and scrolls to them, conversation branches copy generated media,
  a conversation's main model applies to its tasks, model-group retries are
  bounded, and capsule drag plus stock lock-screen PIN detection are fixed.

- 2.8.0: merges the latest upstream Mika. Voice input and read-aloud
  can now use backup models in order, share the chat provider's key pool,
  rotate keys on 429/401/403, and fail over when a whole model is
  rate-limited or overloaded; speech-to-text can follow the same service
  as Main or Light. The step after a user interjection goes to the main
  model, and root commands are only written by the main model.
- 2.7.0: merges the latest upstream Mika. New: pause everything from
  Settings; AI phone calls with realtime voice, auto-answer rules,
  summaries and follow-up drafts; video generation and video tools;
  system, on-device and provider voices with per-language selection; a
  rebuilt schedule editor with execution windows and reliable runs
  while the screen is off or locked; live settings search; conversation
  export; provider nicknames and a visual fallback editor; and Telegram
  setup by QR code. Fixes: the Telegram bot no longer crashes Claire
  when a message arrives ("unknown channel telegram"), and new
  wireless-debugging pairings are introduced as `claire@<model>`
  instead of `mika@<model>` (a phone paired earlier keeps the old entry
  until it is unpaired and paired again).

A release is cut by pushing a tag `v<version>` (e.g. `v1.1.0`).
`.github/workflows/release.yml` then builds the release APK on GitHub
Actions and publishes it as a GitHub Release with the APKs attached:
`Claire-<version>.apk` (all architectures) and
`Claire-<version>-arm64.apk` (arm64-v8a only, smaller; the in-app
updater chooses it automatically on arm64 devices), plus SHA256SUMS.txt.
The APK is release-signed
with the permanent key. Since 1.1.0 its package is `com.kilv.claire`, so it installs
alongside Mika — and alongside Claire 1.0.0, which was still
`com.wangzan101.mika` (uninstall that one first if it is on the
phone). It installs over earlier `com.kilv.claire` builds from 1.2.1
onward (1.1.0 was debug-signed with a throwaway CI key and needs one
manual uninstall first).
