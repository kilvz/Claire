# Claire current-state survey: generalization, special-case patches, dead code, and other optimizations (2026-12-22)

Based on commit `af97980b1` (versionName 0.1.71, versionCode 72). This document is a working draft for whoever picks up the work later and for Agents: each item has an ID, location, problem, fix, effort, and confidence, and can be claimed individually by ID.

## 0. How to use this document

### Scope and constraints

This round is survey-only; no changes are made. All recommendations satisfy two constraints:

- **No UI changes**: page appearance and interaction stay unchanged. Business logic, duplicated state, and unused Composables mixed into page files may be changed.
- **No major new features.**

A few items touch the boundary of these two constraints (for example, filling in missing strings will show different text to non-Chinese/English users); these are marked in the item.

### Relationship to the previous two drafts

- `2026-12-07-project-optimization-analysis.md`: mainly engineering infrastructure. Of these, running Lint in CI, moving the release script, and the bug template are done; R8, large files in git, dependency upgrades, and device tests that only compile are still not done.
- `2026-12-14-architecture-cleanup-analysis.md` (based on 0.1.61): the first and second batches are done, and most of the dead code listed then has been deleted. When this document reuses its IDs, it says so (e.g. CLEAN-1).

This document covers only what still holds and what appeared after 12-14. Compared with the previous two, the new focus is **generalization** (especially the language dimension) and **special-case patches**.

### Method and confidence

The whole repository's main code is 294,760 lines of Kotlin (`app/src/main`: 1,111 files; `core/src/main`: 684), reviewed read-only across seven areas: phone operation layer, Agent core and prompts, models and voice calls, channels and remote and triggers, repo-wide dead code, web and sandbox and storage, and build and tests. No build or tests were run, and no real device was used.

- About 20 items were independently re-verified during consolidation and all matched the code; these are marked "re-verified" in the item.
- After drafting, codex (`gpt-6.3-astra`, read-only) reviewed the whole document against the code. The factual errors, judgment errors, and fix risks it pointed out were checked one by one against the code and the text was improved; changed items are marked "corrected after codex review" or "supplemented after codex review"; omissions it added are in §7.
- The remaining items come from reading code during the area reviews; line numbers are as of `af97980b1` and will drift later, so find them by symbol name.
- Conclusions that something is "not called" come from whole-word searches, not compile verification. Grep once more before deleting, and run `tools/check.sh` after deleting.
- Confidence: high = solid evidence; medium = the current state is solid but the fix or impact is uncertain; low = only a lead. Anything marked "to be confirmed" must be checked before acting.

### Path abbreviations

- `A/` = `app/src/main/java/com/wangzan101/mika/`
- `C/` = `core/src/main/kotlin/com/wangzan101/mika/core/`
- `P/` = `core/src/main/resources/prompts/`

### Areas not covered

- `P/feedback/tools.md` (48KB) was only scanned by keyword, not read item by item.
- `A/capsule/` (10,000 lines), `A/about/`, `A/record/`, `A/terminal/`, and `A/cap/phonedata/` were only scanned at grep level.
- Unused private members were not systematically scanned; rely on compiler warnings or detekt.
- Write-only fields in data classes are only leads (e.g. `missedIntervals` in `Triggers.kt`, `hardlinksCopied` in `RootfsExtractor.kt`).

## 1. Overall assessment

**What is done well**

- Brand adaptation does not bypass `DeviceProfile` checks; the phone operation layer does not hardcode third-party package names; system components are resolved by Intent or system resources.
- Web capabilities do not branch by site; site knowledge lives in resource data; WebView capabilities use feature detection.
- Conversation model capabilities are declared via `Capabilities` and the preset table; outside the preset table there are almost no branches by provider name.
- The channel shell (registration, keep-alive, backoff, text segmentation, group chat policy) is shared; the MCP server has no special cases for any particular client.
- There are no TODOs or commented-out code blocks in main; strings, resources, and dependencies have no first-order orphans; 10,650 JVM tests take about 4.5 minutes, with zero `@Ignore`.

**Main outstanding debt**

1. **The language dimension is the biggest generalization gap.** The app has shipped 13+ UI languages, but almost all logic that "reads text to make decisions" has only Chinese/English word lists, and normalization differs from place to place. Among these, the payment gate and duplicate-click protection involve missing payment prompts and duplicate sends.
2. **Parallel implementations are the main source of special-case patches.** The same mechanism is written once per place, so fixes do not reach all paths: four channels, four model adapters, Skydive and the main path, two settings-page navigators, and various small utilities.
3. **There is not much dead code, but three large pieces need a decision.** The wrap-up verification chain, proactive learning management operations, and the old/new dual voice paths.

## 2. Generalization

### 2.1 Language dimension

The common fix is in GEN-1; the items below give only location and consequences.

**GEN-1 Build one lexicon and a unified normalization function**
- Current state: each place maintains its own Chinese/English word list; Traditional/Simplified folding (`C/screen/uistate/Hant.kt`) is used in only two or three places; Chinese numeral normalization has two implementations (`C/learn/memory/NumberText.kt` replaces digit by digit, `C/frontdesk/DeskWords.kt:66-95` calculates by positional value), and the Chinese numeral for 120 yields 12 and 120 respectively (corrected after codex review: the original draft's example, the Chinese numeral for 105, gives the same result in both places; `Grounding.kt:63` handles number plus magnitude, a different responsibility, so it is not a third implementation).
- Fix:
  - Build one lexicon in core, registered as "semantic key → words in each language" (confirm, send, pay, skip, back, search, limit, captcha, sign-in, ...); all objects reference only semantic keys.
  - One unified normalization function: strip whitespace, lowercase, fold Traditional/Simplified, full-width/half-width, and normalize digits across scripts. `digitsToAscii` in `A/selfcheck/SelfCheckText.kt:17-22` (using `Character.digit`) is already a generic implementation; move it down to core.
  - Prefer structural signals where available; the lexicon is only a supplement.
  - Hand intent-type judgments back to the model.
  - Add a `RepoRulesTest`-style rule forbidding new UI word lists outside the lexicon.
- Effort: medium. Confidence: high.

**GEN-2 The payment gate recognizes only Chinese/English words and `¥ $` plus the yuan character** (re-verified)
- Location: `C/safety/gate/IrreversibleDetector.kt:43-120` (`AMOUNT` at `:110`); `C/safety/gate/ConfirmationGate.kt:237` uses the same currency set; `Grounding.kt:49` already recognizes `€£`; the three are inconsistent.
- Consequences (corrected after codex review): button names such as the Japanese word for "pay", Spanish "Pagar", and German "Jetzt kaufen", and amounts in € £ ₩ ₹, are not in the word list, so the text path cannot recognize them. But this does not always mean a missed prompt: `IrreversibleDetector.kt:136-141,483-507` also looks at resource IDs, child elements, same-row text, and action parameters, and `C/action/RiskJudge.kt:40-45` unconditionally marks recognized pay and order as payment. So it is "the chance of a missed judgment increases significantly", not "it will definitely not ask". The reverse direction also has a problem: when the amount re-check in `ConfirmationGate.kt:96,178-195` cannot recognize the currency, execution may still fail after approval.
- Fix: use `\p{Sc}` plus ISO codes for currencies, shared by all three places (this step is independent and low-risk, and can be done first); route the word list through GEN-1; structural signals (amount + bottom sheet + primary button, for which `hasPayableAmount` is already a prototype) are only a supplement and do not replace existing judgments.
- Risk: changing the recognition scope directly changes the "ask / don't ask / reject" outcome (`C/action/Approval.kt:67-71`). Per CLAUDE.md, do not proactively strengthen or casually delete; only add coverage, never narrow it.
- Effort: medium. Confidence: high for the current state, medium for the consequences.

**GEN-3 "Clicking again will cause trouble" relies on Chinese/English button names**
- Location: `A/cap/phone/a11y/ClickFallback.kt:18-35,84-96` (`CONFIRM_WORDS`, `STATEFUL_CJK`, `STATEFUL_EN`).
- Consequences (corrected after codex review): in foreign-language UIs, the Japanese word for "send", Spanish "Enviar", and the Korean word for "payment" are not recognized as outbound actions on the name-based path. Adding the second path has other prerequisites: `ClickFallback.kt:79-94` also recognizes resource IDs such as `btn_send`, `ScreenActions.kt:46-49` checks both the node and the click target, and `AndroidScreen.kt:427-448` and `ChangeWait.kt:57-68` require the tree and screen to be unchanged, the window to be stable, and the foreground package and IME boundary to be unchanged. So it is "a possibility of duplicate sending", requiring several conditions at once. The same applies to toggles outside the list (add-to-cart, check-in, vote).
- Fix: judge by evidence whether the first click was delivered. If within a short time after the node click the target package emits `TYPE_VIEW_CLICKED` / `SELECTED`, or the node's checked / selected changes, do not add the second path. The name list becomes a fallback.
- Effort: medium. Confidence: medium (whether custom-drawn controls emit click events needs confirmation on a real device).

**GEN-4 Memory "remember / edit / delete" requests rely on regexes for 13 languages** (re-verified)
- Location: `C/general/MemoryRequests.kt` (732 lines); `C/general/MemoryTools.kt:196` returns `edit_not_requested` on no match; `C/learn/memory/MemoryConfirmations.kt` is isomorphic; FORGET / ONE_OFF in `C/learn/memory/MemoryExtractor.kt:107-108` recognize only Chinese/English, inconsistent with the coverage of the 13-language table.
- The commit history shows language-by-language additions: `30bbf84df`, `1caf30a34`, `ac17096cd`, `c28f29abf`.
- Consequences: German, French, Italian, Hindi, and Thai users saying "lösch das" will always have `memory_edit` rejected (`MemoryTools.kt:191-196`). The save side has little impact: `asksToRemember` (`:123-141`) requires a match only when saving a memory with inferred details; ordinary verbatim saves do not require it.
- Fix (corrected after codex review; the original draft's "the two regex tables can be deleted entirely" does not hold):
  - Besides recognizing "edit" and "delete", the edit check also handles negation and hypothetical context in the full utterance (to prevent extracting "delete" from "do not delete"); this part cannot be deleted.
  - `MemoryConfirmations` supports cross-turn confirmation (`C/agent/AgentLoopPrep.kt:51-59` and `UserUtterances.kt:30-40,133-142` allow a verified confirmation from the previous turn), so it cannot be casually removed either.
  - A viable direction: stop always rejecting languages outside the table and instead let the model judge intent, keeping the negation and hypothetical checks; the regex tables become a "fast path for known languages". Have `MemoryExtractor` let the model provide `one_off` directly in op.
- Effort: medium. Confidence: the problem is solid; the fix needs evaluation to confirm no false saves or false deletes.

**GEN-5 On-screen state recognition recognizes only Chinese/English**
- Location: `C/screen/uistate/ScreenDiagnosis.kt:55-63` (CAPTCHA, PAYMENT, SMS_CODE), `LimitNotice.kt:10-18`, `BackAffordance.kt:10-19`, `C/cap/phone/SplashAd.kt:36-42`, `A/cap/phone/a11y/SplashScan.kt:104-105`, `A/cap/phone/a11y/AndroidScreen.kt:736` (`SEARCH_WORDS`).
- Consequences: in foreign-language apps, CAPTCHA pages, payment pages, limit notices, back, and splash skip cannot be recognized.
- Normalization is inconsistent: `LimitNotice` only strips whitespace and lowercases, `BackAffordance` only lowercases, so the Traditional Chinese words for "back" and "limit reached" are not recognized; "search" has three definitions.
- Effort: follows GEN-1. Confidence: high.

**GEN-6 Web login and risk-control detection recognize only Chinese/English**
- Location: `C/cap/web/WebBarrier.kt:21-58`, `C/cap/web/PageDigest.kt:103`, `A/cap/web/LoginProbe.kt:41-47`.
- Consequences: on Japanese, Korean, Russian, Spanish, and Arabic sites, "login required", "blocked by risk control", and "browser not supported" cannot be detected, so the block page is read as body text or retried repeatedly.
- Fix: consolidate the three into one table; change the detection order to prioritize structural signals (visible password field, `autocomplete=current-password`, HTTP status, CAPTCHA frame).
- Effort: medium. Confidence: high.

**GEN-7 Digits are recognized only as ASCII**
- Location (corrected after codex review): `in '0'..'9'` in `A/device/KeyguardFields.kt:29` and `[0-9]` in `C/cap/phonedata/VerificationCode.kt:10-12` indeed recognize only ASCII.
- The original draft also listed `C/cap/phone/WheelMath.kt`, which does not hold: the `\d` and `isDigit()` it uses match Unicode decimal digits on Android; only in JVM unit tests does `\d` default to ASCII, so the two environments behave differently. Whether the wheel has problems in Arabic and Persian needs a real-device check and cannot be inferred from the code.
- Fix: pass the two ASCII-limited places through `digitsToAscii` first; the full-width special case in `WheelMath` can be merged into the same normalization function, incidentally eliminating the difference between JVM tests and real devices.
- Effort: small. Confidence: medium.

**GEN-8 SMS verification codes recognize only Chinese/English keywords, and include the bare word `code`**
- Location: `C/cap/phonedata/VerificationCode.kt:8`.
- Consequences: SMS in Japanese, Korean, Spanish/Portuguese, Russian, Vietnamese, Indonesian, Arabic, and Persian cannot be extracted; the bare `code` treats "promo code 2024" and "zip code 10001" as verification codes.
- Fix: route keywords through GEN-1. There is no ready answer yet for how to tighten the bare `code` (corrected after codex review): the original draft's "adjacent to digits and no other 4–8 digit number in the SMS" does not rule out the two examples it itself gives, and `:14-18` also has a "take the first number" fallback. One possible direction is to remove the bare `code` and keep only phrases such as `verification code`, `security code`, and `OTP`; the cost is that SMS that only says "Your code is 1234" cannot be extracted, so this needs to be weighed against real SMS samples.
- Effort: small. Confidence: high.

**GEN-9 The back key is assumed to be in the top-left corner** (re-verified)
- Location: `C/screen/uistate/BackAffordance.kt:48-55` (`centerX <= screenWidth * 0.2`).
- Consequences: in RTL layouts for ar, fa, and ug, the back key is in the top-right corner; when key injection is rejected, this last fallback cannot find the back key.
- Fix: change it to "top start side", or have the app pass in the layout direction.
- Effort: small. Confidence: high.

**GEN-10 Call farewell is a word list for about 20 languages, patched one case at a time**
- Location: `A/calls/CallFarewellPolicy.kt:11-104`. Commits `aa2cacb7c`, `c7d506bf4`, `4e028d75f`, `c28f29abf`.
- Fix: demote the word list to a fast path; on a miss, have a lightweight model judge the last one or two sentences once (the in-call check for "agreed but never started" already uses this path), or let the realtime model declare the end itself through the tool channel. Tests should pin "rules + fallback" rather than specific words.
- Effort: medium. Confidence: high.

**GEN-11 Vendor profiles for the developer options guide only have Chinese and English labels**
- Location: `A/cap/phone/setup/DeveloperOptionsProfiles.kt:41-54` (One UI's "Software information", HyperOS / MIUI's `targetLabels`, ColorOS's "Version"), with no resource names. The AOSP path (`DeveloperOptionsNavigator.kt:100-104`) does it right, taking the current-language text from the system settings package.
- Consequences: when a Samsung device is set to Spanish, Portuguese, or Korean, the "Software information" step cannot be found and falls back to manual.
- Fix: add `intermediateResourceNames` to the profiles and fill in the string resource names from each skin's settings package.
- Effort: medium (need to look up each skin's resource names). Confidence: high.

**GEN-12 Literal-grounding rules for numbers, dates, and units are mostly Chinese-centric**
- Location: `C/safety/verify/Grounding.kt:21-48,261`. Magnitudes only recognize the Chinese characters for hundred million, ten thousand, and thousand; dates only recognize year-month-day and ISO; relative dates only recognize the Chinese words for "today", "tomorrow", and "weekday X".
- Consequences: "1.2M", "Oct 23", and "tomorrow" are not compared by value. In the product, `EvidenceLedger.kt:91,107` relies on it to find sources for answers, and the evaluation `C/eval/Checks.kt:141` relies on it for scoring.
- Effort: medium. Confidence: medium.

**GEN-13 Internal role prompts are in Chinese, corrected by four identical patches**
- Location: `P/roles/memory_extract.md:16`, `skill_draft.md:24`, `app_knowledge.md:20`, `teach_skill.md:21` all contain "don't write in Chinese just because this description is in Chinese". `ba5f59389` already found the root cause in the main loop and changed it to English, but the roles did not follow.
- Related: skill section headings are hardcoded in Chinese (`C/learn/skills/SkillDrafter.kt:303`, `P/tools/skill_save.md:2`); the skill reading page hard-matches icons and styles by Chinese heading (`A/skills/ui/SkillReadingView.kt:54-71`).
- Fix: change the roles to English uniformly and delete the four patches; use stable keys for section headings.
- Effort: medium (need to regenerate golden samples and run the evaluation). Confidence: high.

**GEN-14 `stop_summary` references Chinese markers, while the code supplies English markers for non-Chinese**
- Location: `P/roles/stop_summary.md:18-19`; `C/agent/StopSummary.kt:120-124`; `:44-49` injects examples with string `replace`, so changing one character in the prompt silently breaks it; from `:280` it maintains a separate set of multilingual copy, the only file in the repo that branches on `isZh`.
- Fix: fix the markers shown to the model in English; change the examples to placeholders; have the app inject the fallback copy shown to users.
- Effort: small. Confidence: high.

**GEN-15 Other language assumptions (minor items)**
- The address detection for "is this a concrete value from the user's own words" only understands Chinese and takes the form of "rules plus an exception list" (`C/learn/memory/UserUtterances.kt:154-174`, more than 60 exception words).
- The unread count in contact conversation names only recognizes the Chinese pattern "(N new messages)" (`C/proactive/ContactIdentity.kt:37`, whose class comment explicitly says "add one whenever a new form is seen"); in English or Traditional Chinese UIs, every additional unread message turns into a new contact. Recognize by structure: a number inside parentheses followed by at most a few non-digit characters.
- App "kind" wording only covers Simplified Chinese, Traditional Chinese, and English (`C/learn/knowledge/AppCandidates.kt:7-24`); low priority.
- Site names are truncated to 12 UTF-16 units, a limit set for Chinese (`A/browser/SiteLooks.kt:150,199`), so "Stack Overflow" is stored as "Stack Overflo" — data loss. Changing it changes the text in the grid; whether that counts as a UI change is undecided.
- `A/skydive/ui/SkydiveHome.kt:233,249,251` concatenates Chinese and English directly in three places even though `strings_skydive.xml` already exists — an oversight; `A/about/ui/LicensesScreen.kt` hardcodes about 11 entry names.

### 2.2: App, scenario, and provider dimension

**GEN-16 The generic loop hardcodes 5 Chinese apps and a 12306 branch** (re-verified)
- Location: `C/agent/TaskStages.kt:118-124` (package names of Amap, Dianping, Xiaohongshu, Ctrip, 12306), `:176-183` (labels applied by the regex for "refund, change ticket, buy ticket"), `:114` (the label whitelist starts with "check ticket, book ticket"); `P/roles/task_stages.md` repeats the same label table. Origin: `de8088a59` (#716).
- Fix: delete `commonApps` and the 12306 branch; app names should come only from the installed list and knowledge entries (`stageAppNames` already merges the two).
- The label whitelist must stay (corrected after codex review): `:72-74` notes that only reviewed generic labels go into the collapsed, publicly visible notification, and `TaskStagesTest.kt:153-155` specifically verifies that content such as a customer's name shows only a sequence number. The original draft's "let the model produce it in the user's language and have the code only limit length" would put private task content into the notification and would also change the visible content. What can be done is to remove the ticketing-specific words from the whitelist (the Chinese words for check ticket, book ticket, refund ticket, change ticket, plus Tickets and Refund) and fill in generic labels for other languages from the GEN-1 word list.
- Effort: small. Confidence: high.

**GEN-17 Two rules in `principles.md` that only hold for Chinese e-commerce sit in the generic layer**
- Location: `P/system/principles.md:126-128` (the Chinese words for buy, place an order, purchase, pay, or snap up), `:90-91` (the Chinese words for boost, bargain down, group buy).
- Fix: merge 126-128 into `:49-51` using semantic wording; change 90-91 to "steps that require other people's participation to complete stop here".
- Effort: small. Confidence: high.

**GEN-18 DeepSeek off-peak hours are written into the core**
- Location: the tool schema in `C/general/ScheduleTask.kt:76,79` carries this description for all users; `C/trigger/ExecutionWindow.kt:29-38`, `PlanEditor.kt:15`; `Triggers.kt:413-414` identifies this window by value equality when the time zone changes.
- Fix: move the off-peak window into provider preset data; it appears in the schema only when the current main model's provider has off-peak hours. Enum names and existing data stay unchanged.
- Effort: small to medium. Confidence: high.

**GEN-19 The generic realtime call interface is written with Volcengine types**
- Location: `A/calls/CallRealtimeProvider.kt:6-13,56-60` (`Flow<VolcRealtimeEvent>`, `VolcRealtimeCredentials`); 9 occurrences of `if (openAi)` after `A/calls/VolcRealtimeClient.kt:173`; Gemini Live is another 627 lines (`A/voice/vendors/GeminiLiveRealtime.kt`) that reimplements connection, timeouts, and the close watchdog.
- Related: what a conversation can do is judged again outside the conversation by protocol name (the comment "keep consistent with each conversation's sendCue" at `A/calls/PhoneDesk.kt:254` is manual sync; `A/voicecall/ui/VoiceCallController.kt:356-376` bypasses the registry and news up a client directly; `A/calls/briefing/VoiceBriefingController.kt:91-93` hardcodes Volcengine).
- Fix: in two steps. First rename events, credentials, and exceptions to neutral names (pure rename); then extract a `RealtimeSocketSession` base class to handle phases, the send queue, backpressure, and the close watchdog, leaving the three vendors to write only codecs. Declare capabilities such as `supportsCue` on the conversation and have callers read them.
- Effort: large. Confidence: high.

**GEN-20 WebSockets for realtime calls and streaming recognition do not go through the proxy** (re-verified)
- Location: `VolcRealtimeClient.kt:155-158`, `GeminiLiveRealtime.kt:234-237`, and `A/voice/StreamingAsr.kt:35-37` build their own `OkHttpClient.Builder()` instead of going through `NetProxy.shared.client`. REST for chat, TTS, and STT uses the proxied `ProviderStore.modelHttp`.
- Consequences: users who can only connect through a proxy can chat and use read-aloud, but cannot connect realtime calls.
- Effort: small. Confidence: high (whether this is an intentional bypass for low latency is to be confirmed).

**GEN-21 "Is this an official OpenAI URL" is scattered across 6 places**
- Location: `C/model/OpenAiSpeechModel.kt:110,155`, `C/model/OpenAiVideos.kt:49`, `C/model/ResponsesModel.kt:165`, `A/settings/ProviderTypes.kt:139`, `A/calls/OpenAiCallProtocol.kt:68`, `A/voice/model/RetiredVoiceModels.kt:28`. Each is written differently.
- Consequences: Azure OpenAI, official reverse proxies, and enterprise gateways are all treated as "compatible services" in these 6 places. `OpenAiCallProtocol.kt:67-68,92` does not specify a transcription model for non-official hosts (it still sends the `transcription` object) and on that basis sets the connection timeout to 60 seconds; whether cloud compatible services like Bailian can get a transcription when no model is specified needs real testing (corrected after codex review: the original draft said "definitely cannot get one").
- Fix: consolidate into a single predicate function; further, make it a capability field on the preset or model.
- Effort: medium. Confidence: high.

**GEN-22 Model name prefixes determine request shape and capabilities**
- Location: `A/voice/Transcriber.kt:152-153` (`gpt-transcribe`), `A/voice/vendors/VendorStt.kt:154` (`qwen3-asr`), `A/voice/BailianProtocol.kt:40`, `C/model/VendorVideos.kt:110`, `C/model/VendorImages.kt:38-42` (`wan2.7`, names containing `edit`), `A/voice/vendors/VendorModelLists.kt:89-121`.
- Consequences: when a gateway adds a prefix to a model name, releases a new dated version, or renames a generation, it lands in the wrong branch.
- Fix: make it a field on the binding; keep name matching only as a "guess when it is not in the table", centralized in one place.
- Effort: medium. Confidence: medium-high.

**GEN-23 Balance queries branch on preset name strings, and the DeepSeek URL alias is split across three places**
- Location: `A/settings/AllowanceRoute.kt:23-29`; `C/model/usage/DeepSeekPricing.kt:45`; `A/settings/ProviderPresets.kt:38-48` only recognizes the one without `/v1`.
- Consequences: if the user enters `…/v1` as in the official docs, balance and pricing recognize it but the preset does not, so the thinking level, the 1M window initial value, and image generation and search capabilities are all lost.
- Fix: add `aliases` to `ProviderPreset` and a balance source to `Vendor`, and have all three places read from the table.
- Effort: small. Confidence: high.

**GEN-24 Cost estimation covers only DeepSeek, and pricing is scraped from Chinese documentation pages**
- Location: `C/model/usage/Pricing.kt:55` (`Tariffs.all = listOf(DeepSeekTariff)`); `DeepSeekPricing.kt:46-67` matches page text with regexes.
- Fix: have `tools/models/refresh-catalog.py` include prices when generating the catalog from models.dev, and create a generic static `Tariff`.
- Effort: medium. Confidence: medium (price field coverage to be confirmed).

**GEN-25 Adding a channel requires changing about 9 places beyond the registry** (one of them re-verified)
- The docs list only 4 places. Not listed: `A/settings/ui/MessagingChannelsScreen.kt:35-44,105-125` (a set of named parameters per channel); `C/cap/channel/ChannelOwnerCapability.kt:96` (the schema hardcodes four channel names, so a fifth cannot be chosen by the model unless added); the channel lists in the same file `:71` and in `C/assembly/DeskToolIndex.kt:49`; `A/MikaApp.kt:120-147`.
- Fix: have the entry page and connection counts iterate over `app.channels.all` (UI unchanged); take the enum from `port.channels()`; have `ChannelRuntime` expose the backup items.
- Effort: small to medium. Confidence: high.

**GEN-26 Notifications have two read paths with different rules**
- Proactive learning: `A/proactive/NoticeMapper.kt` → `NoticeFilter`, which strips control characters, drops ongoing, group summaries, and foreground services, applies the blocklist, and checks its own package by prefix.
- Mini app data source: `A/miniapp/NoticeFeedDispatcher.kt:271-290` reads fields itself, without stripping, dropping, or checking the blocklist, and tests its own package with `pkg == context.packageName` (so .dev and release builds read each other when both are installed).
- Consequences (inferred, not verified on a device): a progress notification may be written repeatedly by the same regex every time its text changes; a group summary and its child notifications each match once.
- Fix: share the read, the stripping, and the "system characteristics" gate between the two.
- Effort: medium. Confidence: medium to high.

**GEN-27 Chat notifications are split by package name (four QQ package names plus WeChat)**
- Location: `C/proactive/NoticeShapes.kt:25-37`. The class comment itself says two of them are "guesses, never seen on a real device", and there are known misjudgments.
- Fix: replace the trigger conditions with generic signals (`CATEGORY_MESSAGE`, no conversation style, body shaped like "name: content"), and demote the package name table to overrides for "verified forms".
- Effort: medium. Confidence: medium (needs real-device samples).

### 2.3 Device and system dimension

**GEN-28 Launching apps on Android 10 takes the slow path** (re-verified)
- Location: `A/cap/phone/shell/ShellService.kt:93-95` only recognizes the 12-parameter `startActivityAsUser`, while Android 10 has 11, and minSdk is 29.
- Consequences (corrected after codex review): on Android 10, launches that reach this reflection throw an exception and log a warning, then fall back to `am start`, which is slower and gives a coarser result code. Not every launch is like this: `ShellLaunchOps.kt:88-101` can succeed earlier for restoring an old task or launching a desktop across users; sharing (`:309-331`) is also affected, and system actions (`:349-361`) can fall back to a PendingIntent.
- Fix: build the arguments for 11 or 12 parameters according to the count, the same way as `ShellLaunchOps.kt:115-117`.
- Effort: small. Confidence: medium-high (not verified on an Android 10 device).

**GEN-29 The sandbox supports only arm64-v8a** (re-verified)
- Location: `A/cap/sandbox/RootfsInstaller.kt:213`, `SandboxState.kt:119`.
- Consequences: the entire sandbox capability is unavailable on x86_64 and 32-bit-only ARM devices.
- Fix: have `tools/sandbox` also produce an x86_64 package. The architecture limitation itself is already documented (`docs/dev/capabilities.md:348`, `A/selfcheck/AndroidSelfCheck.kt:662`), so nothing more needs to be added.
- Effort: large (build and package size). Confidence: high.

**GEN-30 The "desktop" package set appears in four places with two definitions**
- Location: `A/cap/phone/a11y/UserAppHandoff.kt:21-26` takes only the default desktop (the comment notes that listing all would treat Settings as a desktop) and re-resolves on every call; `ScreenSpill.kt:71-80`, `MainSplashSkip.kt:35-38`, and `ScreenAccessibility.kt:110-116` take all of them and are `by lazy`, so they do not refresh when the user changes the default desktop mid-session.
- Fix (corrected after codex review): the two definitions have different responsibilities (one decides "is this a desktop", the other collects navigation sources), so they cannot be merged into one set. They can share the query implementation, expose two results — "default desktop" and "all HOME handlers" — and let the latter three refresh.
- Effort: small. Confidence: high for the code facts; medium for whether Settings appears in the query results.

**GEN-31 "The system has no wireless debugging" is decided by brand**
- Location: `A/cap/phone/setup/DeveloperSettings.kt:43-48`. It goes through DeviceProfile, which is compliant, but only covers Huawei; old Honor devices from the same lineage or other ROMs that removed this item are still guided to turn on a switch that does not exist.
- Fix: probe whether the confirmation page component resolves, and keep the brand list as a fallback.
- Effort: small to medium. Confidence: medium (the probing method needs real-device confirmation).

**GEN-32 Minor items**
- The targeted id list for skipping splash screens leans toward Chinese ad SDKs (`A/cap/phone/a11y/SplashScan.kt:107`); on a first miss, do one bounded broad search, match by the `SKIP_ID` regex, and write the result into `SplashButtons`.
- The pocket mode low-light threshold is hardcoded and duplicated (`A/pocket/PocketGuardManager.kt:126,135`, `lux < 5f` in two places).
- The in-app call sample rate is hardcoded (`A/voicecall/VoiceCallAudio.kt:138,146,207`, `A/voice/PcmRecorder.kt:55-61`), while the carrier call path reads what the session declares; currently the four session types happen to agree, so it is only a latent risk.
- The mini app runtime's time zone is fixed at process start (`A/miniapp/MiniApps.kt:65`), so after crossing time zones "today" is computed in the old time zone; change it to a provider.
- The built-in search engine recognizes search result pages only by hardcoded prefixes (`A/browser/SearchEngine.kt:38-52`); if Bing redirects to a regional domain or the parameter is not first, it fails to recognize the page; parse by registrable domain plus parameter name.
- The sandbox DNS fallback hardcodes 1.1.1.1 and 8.8.8.8 (`A/cap/sandbox/AndroidSandbox.kt:64`), which fails on some networks with no visible reason.
- Verification codes are recognized by a provider domain list (`C/cap/web/WebBarrier.kt:25-29`); there is a fallback, so it is not serious; the list could move into resource data.
- The lock screen is always recognized as `com.android.systemui` (`A/device/SystemPackages.kt:6`); whether any ROM puts the credentials page in another package remains to be confirmed.

## 3. Special-case patches

### 3.1 Channels: fix one provider, then the next

**CASE-1 Inbound verdict logic is scattered across four channels**
- Commit history: `0b10573f1` fixed quoted attachments in WeChat → `1775070d3` applied the same fix to Telegram and Discord (the comment literally says "#1535 the same shape fixed for WeChat"); `d2db0a96c` and `33a134637` fixed the same mixed-send issue in two passes; `f102d7007` added 429 handling to Telegram; `d1eba7e15` added "unaccepted pending must be confirmed and discarded" to Telegram.
- Root cause: `ChannelInbox.verdict` (`A/channel/ChannelInbox.kt:77-79`) is used only by Discord and Slack; WeChat and Telegram each assemble their own conditions.
- Fix: normalize inbound messages into a shared `InboundMessage` (text, attached images, other attachments, quoted content), put the whole verdict, persistence, and dispatch pipeline into `ChannelInbox`, and let each channel implement only protocol mapping and download.
- Effort: large (can migrate channel by channel). Confidence: high.

**CASE-2 Each of the four channels has its own HTTP egress implementation**
- Locations: `C/cap/discord/DiscordApi.kt:329-367`, `C/cap/slack/SlackApi.kt:401-428`, `C/cap/telegram/TelegramApi.kt:346-360`, `C/cap/wechat/WechatApi.kt:262-281`.
- Inconsistencies:
  - Result classification is based on exception type (`C/run/Channel.kt:99-104`), and what each channel throws differs (corrected after codex review; the draft's "the other three record all non-2xx as Uncertain" was wrong): Discord throws a rejection-type exception for every non-2xx and records Failed; Slack records 401 as Failed (`SlackApi.kt:124-127,411-413`) and other non-2xx as Uncertain; Telegram records a rejection as Failed when it can parse an error code and description (`TelegramApi.kt:176-182,350-358`), and records Uncertain when there is no structured error body — such a 429 cannot even enter the retry branch.
  - There are three different 429 wait durations; Discord stuffs `retry_after` into the exception message and parses it back out.
  - WeChat has no rate-limit retry.
  - Discord and Slack REST use blocking `execute()` (`DiscordApi.kt:345,308`, `SlackApi.kt:404,373`), which cannot be cancelled on network switch; a 20MB download has to wait for the read timeout.
  - Size-capped download is written four times.
- Fix: one shared executor that is cancellable, waits once and resends on 429, unifies the three-way classification, and reads with a cap. Each channel only provides how to read the error code and `retry_after`.
- Effort: medium. Confidence: high.

**CASE-3 Four parallel Store implementations**
- Locations: `A/wechat/WechatStore.kt`, `A/telegram/TelegramStore.kt`, `A/discord/DiscordStore.kt`, `A/slack/SlackStore.kt`. WeChat and Telegram share 84 identical lines verbatim; Discord and Slack share 105.
- Side effect: every inbound message rewrites the whole state.json multiple times. Discord does it once each for source, pending, and confirmation; WeChat can reach four times for a single-message batch (context, pending, confirmation, plus the per-batch cursor, `WechatStore.kt:122-166`, `WechatChannel.kt:153`).
- Fix: extract `ChannelLedger` (pending, acknowledged, deduplication, atomic persistence) and an encrypted credentials file; each Store keeps only protocol cursors.
- Effort: medium. Confidence: high.

**CASE-4 All four copy the `Channel.send` skeleton, and the details have drifted**
- Blank body: Discord, Slack, and Telegram all skip and return Delivered (different implementation locations, same result); only WeChat sends an empty message anyway (`WechatApi.kt:216`). (Corrected after codex review: the draft described this as a Telegram-only issue.)
- The second check for "rebinding between queueing and actual send" exists only in WeChat and Telegram; duration logging also exists only in those two.
- Image-send validation has three sets of rules; Telegram hardcodes the file name as `mika-image.png`, though it may actually be jpg.
- Quoted messages enter the prompt in three different ways across the four channels; WeChat drops the quoted text entirely.
- Fix: a `ChannelSender` template plus shared outbound image reading and quote assembly.
- Effort: medium. Confidence: high.

**CASE-5 WeChat pending redelivery keeps the early return that Telegram already fixed** (reviewed)
- Location: `A/wechat/WechatChannel.kt:101-104`; if one pending item is not accepted, the whole round returns without fetching new messages. The other three confirm and discard.
- Impact (corrected after codex review): the shape is the same as the one fixed in Telegram, but there is no evidence that normal operation can produce persistently mismatched pending items: `WechatStore.kt:50-65,94-99,122-145` clears the ledger on account switch and checks the binding before writing, and WeChat has no group chat toggle. Treat it only as a lead.
- Note when changing it: the same condition also checks for rebinding and for invalidating old requests on stop (`:102,174-175`); that early return is useful and must not be changed to confirm-and-discard along with the rest.
- Effort: small. Confidence: low to medium.

**CASE-6 Only Slack does "persist first, download in a separate coroutine"**
- `15f863d30` only changed Slack; Discord still downloads images directly in the gateway event callback (`A/discord/DiscordRuntime.kt:99`). Whether this delays the heartbeat remains to be confirmed.

Rough estimate: the app side of the four channels is about 5000 lines, of which 1200–1500 lines can be merged away. The duplication in the settings page (Discord and Slack share 311 identical lines) is UI code; merging it does not change the appearance but has a large regression surface, so put it last.

### 3.2 Model adapters: four copies written separately

**CASE-7 Three implementations of "drop unrecognized optional fields and resend"; Gemini has none**
- Locations: `C/model/OpenAiCompatModel.kt:149-167` (set-based, recognizes 400/422, remembers); `AnthropicModel.kt:130-137` (single boolean, recognizes only 400); `ResponsesModel.kt:126-134` (three booleans).
- Side effect: recovery from an invalid thinking-block signature exists only in Anthropic (`:118-124`). Anthropic's `max_tokens` is required; when the limit is unknown it takes `OutputLimit.of` (`AnthropicModel.kt:69`), i.e. the default capped at one quarter of the window, and there is no recovery path if rejected. (Corrected after codex review: the draft said "always sends 32000"; in fact a 32k window only gets 8k.)
- Fix: a shared `OptionalFields(names, statuses = {400, 422})`.
- Effort: medium. Confidence: high that the mechanism is duplicated.

**CASE-8 The same error is classified differently by the four adapters**
- 413: Anthropic and Gemini treat it directly as "context too long"; Chat Completions and Responses must first match a more specific error code, and only fall back to the generic `Server(413)` if none matches.
- `insufficient_quota`: recognized by Chat Completions and Responses (`ResponsesModel.kt:246-248`), not by Anthropic or Gemini. (Corrected after codex review: the draft said only one recognized it.)
- "try again in Ns" in the body: not read by Anthropic or Responses.
- Consequence: connecting the same gateway through a different protocol changes compaction, retry, and key-rotation behavior.
- Fix: do the common mapping in `ModelHttp`, and let each protocol add only its specific cases.
- Effort: small to medium. Confidence: high.

**CASE-9 The fix for leaked tool-call markup is wired into only one adapter**
- Location: `LeakedToolMarkup.repair / stripMarkup` has only 3 call sites in production code, all in `OpenAiCompatModel.kt:382,475,497`.
- Consequence: it fixes a model defect, not a protocol defect. When DeepSeek uses an Anthropic-compatible endpoint, the garbled text goes into the UI and history as-is.
- Fix: move it to the common exit of the four adapters; make the formats a registrable table.
- Risk (added after codex review): `LeakedToolMarkup.kt:18-25,108-132` restores call markup in the body into an executable `ToolCall`, so extending it to all four changes execution semantics; Anthropic and Responses streaming previews are already emitted early (`AnthropicModel.kt:353,363`, `ResponsesModel.kt:299-301`), so changing only the common exit cannot stop leaks in the preview. There are no instances of leaks actually occurring on the other three protocols; get an instance before acting.
- Effort: medium. Confidence: medium.

**CASE-10 Model construction assembly logic is copied twice, and one copy misses the tariff** (reviewed)
- Locations: `A/settings/ProviderServices.kt:79-110` includes `tariff`; `A/settings/ProviderModelFactory.kt:196-228` is almost line-for-line identical but `:209` lacks it.
- Consequence: after a task falls back to the fallback model, usage is recorded as "no tariff".
- Fix: the minimal change is to add `tariff` at `:209`. Merging the two must preserve the differences on the fallback side (forced vision capability, reasoning-tier filtering, and task-level overrides at `ProviderModelFactory.kt:212,220,242-246`); it cannot simply be changed to call the former (added after codex review).
- Effort: small. Confidence: high.

**CASE-11 Rejection of `stream_options` is not remembered**
- Location: `OpenAiCompatModel.kt:120-124`; at `:132`, a 400 whose body contains `stream` falls back to non-streaming (there is already `!streamForToolCalls` to prevent back-and-forth retries), and the match is too broad.
- Consequence: a gateway that does not recognize the usage option takes a wasted 400 on every streaming request.
- Fix (corrected after codex review): make rejection of `stream_options` memorable. Adding the name to `OPTIONAL_FIELDS` alone is not enough; `:152-157,188-190` control the actually sent fields and the usage option respectively, and both must be wired. The "streaming unsupported" check cannot look only at `error.param`; `MeteredHttpTest.kt:99` covers a plain-text rejection, which must be preserved as well.
- Effort: small. Confidence: high.

**CASE-12 The same code is copied once in each of the four adapters**
- The wrap-up for "streaming request returned a whole JSON document", the placeholder text when images cannot be viewed, and tool schema parsing.
- Merging System messages into the system text is done only by Anthropic and Gemini, and even their filter conditions differ (`isNotEmpty` vs `isNotBlank`); the other two keep the message position, which is a protocol difference.
- A gateway's camelCase quirk was fixed only in the non-streaming half (`OpenAiCompatModel.kt:347-403`).
- Effort: small. Confidence: high.

### 3.3 Phone operation

**CASE-13 Skydive has its own parallel screen operation implementation**
- Location: `A/cap/phone/skydive/SkydiveStage.kt:55-177`, which implements its own `ScreenPort`. Typing uses its own implementation plus `Thread.sleep(60)×4`; after paste and set-text it checks for change (`:119-131,173-177`), but it lacks `TextInput`'s exact content verification and Ctrl+V result confirmation; gestures use only the first finger.
- Two points corrected after codex review:
  - The keyboard occlusion check is not an omission. `C/cap/phone/skydive/SkydiveProtocol.kt:42-48` specifies that the virtual screen does not pop up the soft keyboard, and `docs/dev/capabilities.md:233` states that real-time control injects directly; this is intentional design.
  - Scrolling is not fixed at the screen center. The actual Scroll command goes through `C/cap/phone/skydive/SkydiveDriver.kt:86-94,160-169`, starting from the cursor position. There is a more concrete problem there; see §7 item 1.
- Fix: extract the minimal surface that `TextInput` depends on into an interface, and have Skydive reuse the typing read-back verification and multi-finger gestures.
- Effort: medium to large. Confidence: medium.

**CASE-14 The two settings page navigators are copies of each other and have diverged**
- Locations: `A/cap/phone/setup/DeveloperOptionsNavigator.kt` and `WirelessPairingNavigator.kt`.
- Divergence: dialog recognition differs — the latter does not include `password_entry`, `pinEntry`, etc., so it does not stop at a credentials confirmation page; settings package parsing has three variants; the latter has OriginOS toggle touch-point handling, the former does not.
- Fix: extract `SettingsPageDriver`, leaving only state machines in the two navigators.
- Effort: medium. Confidence: high.

**CASE-15 Lock screen credentials page recognition is three parallel paths stacked from four fixes** (to be confirmed)
- Locations: `A/device/KeyguardFields.kt:12-24`, `A/device/KeyguardPinPad.kt`. Commits `b275733f6`, `5710b50fa`, `d23dc2552`, `0a553e2bc`.
- The most general rule already exists (numeric keypad geometry recognition) and could be considered the primary rule. Whether it can replace the others equivalently needs regression on those device models.
- Effort: medium. Confidence: low to medium.

### 3.4 Payment gate and prompts

**CASE-16 "Payment" in a job title is treated as a payment, so a job-title regex was added**
- Location: `IrreversibleDetector.kt:128-133,368-376` (`FINANCIAL_JOB` plus two counterexample tables), commit `b70b1cf20`; the test `FinancialJobTitleTest` pins 13 specific job titles.
- Root cause: a strong word counts if it appears in any element name. The same root cause also spawned four exclusion tables: STATUS_PREFIXES / SUFFIXES, PAYMENT_ADS, EXCLUDED, and ORDER_CONTEXT.
- Fix: judge strong words only when the tapped element itself is an action control; do not judge list rows, titles, or body text.
- Risk (added after codex review): `:379-384` already has a length limit; `:483-487,541-543` deliberately support payment buttons of the form "non-clickable text inside an unnamed clickable container", so simply narrowing to "clickable short-name buttons" would miss existing recognition. How many exclusion tables can be deleted must be decided by regression in `IrreversibleDetectorTest`; do not assume "most can be deleted". As with GEN-2, coverage can only be added, not narrowed.
- The recruitment-scenario word list ("communicate, apply, greet", `:86-98`) is the same; it can be declared by app knowledge.
- Effort: medium. Confidence: medium-high.

**CASE-17 The same rule is written three or four times in the prompts**
- "Ask whether it exists vs. cannot find it": five places including `principles.md:203-209`, `capabilities/general.md:2-5`, `feedback/loop.md:40-41`.
- "Please wait is not an obstacle": `principles.md:191-192`, `phone.md:111-113`, `web.md:33`.
- "Login wall, SMS code, CAPTCHA handoff": four places.
- "Only payment, dialing, and uninstall require asking": two places.
- Consequence: every turn's system prompt carries the duplication (system 17KB, capabilities 52KB), and the wording has drifted between places.
- Fix: keep general rules only in principles; capability sections state only the step specific to that capability; feedback references them without restating.
- Effort: small. Confidence: high.

**CASE-18 Chinese example words in capability sections are one-off case artifacts**
- `phone.md:123` (the Chinese for "too many operations, abnormal environment"), `web.md:47` (the Chinese for "N sellers"), `image.md:15`, `principles.md:205`. Replace with descriptive wording.

**CASE-19 Fixed text shown to the model is still scattered in code**
- Violates the first sentence of `P/README.md`. Locations: `AgentLoop.kt:541,640`, `ContextCompressor.kt:372-373`, `HistoryPruner.kt:31-36`, `ContextBuilder.kt:285-290`, `C/frontdesk/DeskBrain.kt:434-470`, `DeskTools.kt:27-45` (a Chinese sentence mixed into an English schema), `DeskBackground.kt:18-20`.
- Fix: move them into `feedback/loop.md` or a new `feedback/desk.md`, and bring them under golden-sample review.
- Effort: small. Confidence: high.

### 3.5 Scattered small utilities

**CASE-20 Six separate JSON parsers for model replies** (reviewed)
- `C/model/ModelJson.kt` (tolerant, can re-ask); `C/agent/OutcomeJudge.kt:89-106`; `C/proactive/ReplyJson.kt`; `C/learn/skills/SkillDrafter.kt:161-167`; the three most fragile `removePrefix("```json")` calls: `C/agent/TaskStages.kt:63`, `C/trigger/ConditionOutcome.kt:21`, `C/screen/vision/Locator.kt:290`.
- Consequence: when the model says a sentence before giving JSON, condition-trigger evaluation and stage planning fail outright. Image-based localization is less affected: `Locator.kt:62-64,289-295` uses an unanchored search for the named `bbox_2d`, allowing preceding text; only a bare array requires a whole-string match.
- Fix: add `firstArray` / `lastObject` to `ModelJson`, and switch all the rest to call it.
- Effort: small. Confidence: high.

**CASE-21 The "ask a lightweight model once" pattern is written separately each time**
- Main model plus fallback plus timeout plus exception swallowing plus parsing: one copy each in `StopSummary.kt:52-67`, `OutcomeJudge.kt:56-71`, `TaskStages.kt:52-62`, `C/learn/replay/RouteMatcher.kt:85-92`, five places in `C/proactive/Notice*.kt`, and `DeskBrain.kt:287`; timeouts range from 6s to 30s, and failure handling differs too: most silently return null, `DeskBrain` logs it, and `OutcomeJudge` tries the fallback and then returns Unknown.
- Fix: extract `RoleCall(model, fallback, timeout).ask(role, input, parse)`, and emit the failure reason uniformly as a RunEvent.
- Effort: small to medium. Confidence: high.

**CASE-22 Text truncation splitting emoji has been fixed three times, but bare `take(n)` is still scattered around**
- Fix commits `3f93c19fd`, `a00770c41`, `889d013b0`; the shared function is `takeWhole` in `C/model/TextCut.kt:7`.
- About 43 places still use bare `take`, such as `C/export/ExportDocumentBuilder.kt:119`, `A/chat/ConversationTitler.kt:49`, `C/cap/sandbox/SandboxTools.kt:260,263`, `C/cap/web/Interact.kt:141`.
- There are also a dozen or so private `clip` / `cut` helpers, with inconsistent ellipsis styles.
- Fix: switch user-facing and persisted truncation to `takeWhole`, and add a rule in `RepoRulesTest` forbidding `take(Int)` on String (with a whitelist). `takeWhole` does not back off one step when the limit is 1 and the first character is a surrogate pair (`TextCut.kt:4-12`), so replacing it in places that take the first character, such as `A/settings/ui/models/ModelsScreen.kt:105`, does not help; those need to take by grapheme.
- Effort: small. Confidence: high.

**CASE-23 The MediaStore write flow is copied 8 to 9 times**
- Six copies with `cleanPending` total 516 lines: `A/cap/sandbox/ShareExporter.kt`, `A/cap/image/ImageExporter.kt`, `A/cap/audio/AudioExporter.kt`, `A/media/AudioShareExporter.kt`, `A/media/ShareFileExporter.kt`, `A/media/VideoExporter.kt`. Three more: `A/browser/AuthenticatedBrowserDownloads.kt:45-110`, `A/cap/phonedata/SystemAudioData.kt:31-43`, `A/about/QrImage.kt:19-34`. `A/StartupChores.kt:51-60` schedules 6 startup cleanups for this.
- Behavior is already inconsistent: the `SystemAudioData` write has no try/catch, so a failure leaves an empty shell. The 14 InlinedApi lint warnings also come from here.
- Fix: extract `MediaStoreWriter(collection, relativePath)`.
- Effort: medium. Confidence: high.

**CASE-24 Four separate file name sanitizers**
- `A/cap/web/WebDownloads.kt:395-447`, `A/cap/sandbox/Attachments.kt:55-67` plus `C/cap/sandbox/ShareRules.kt:40-63`, `C/export/ExportNames.kt:8-60` (#698 was fixed separately for it), `A/channel/ChannelImages.kt:145` (keeps only ASCII, so Chinese names all become underscores).
- Fix: consolidate into `core/workspace/FileNames`, with one `clean` and one `fit`.
- Effort: medium. Confidence: high.

**CASE-25 About 12 places infer MIME from the extension, but the patch was applied in only one**
- `A/export/ConversationExportSource.kt:132-139` separately added fallbacks for `md` and `json`; the rest each call `MimeTypeMap`.
- Fix: a single `Mimes.ofName(name)` backed by one shared supplement table.
- Effort: small. Confidence: high.

**CASE-26 Multiple sets of "which extensions count as images"** (corrected after codex review; value downgraded)
- Locations: `A/ui/viewer/ViewerKind.kt:7`, `A/files/ui/LibraryFileType.kt:18` (adds svg, avif, tiff), `C/export/ExportDocumentBuilder.kt:175`, `A/channel/InboundImages.kt:30,60`, `A/task/ResultDelivery.kt:15`, `A/telegram/TelegramImageFiles.kt:187`.
- Two errors in the original draft: `A/frontdesk/DeskResultFiles.kt:19` lists text extensions, not images; `.heic` is treated as an image in export (`ExportDocumentBuilder.kt:175` includes heic and heif), so the example of "treated as a regular attachment during export" does not hold.
- The judgment needs tightening too: being displayable, exportable, passable to the model, and sendable through a given channel are different capabilities; different sets do not equal implementation drift. `ResultDelivery` and `TelegramImageFiles` are completely identical and can be merged; for the rest, it is only worth extracting "base image extensions" into a constant that each place adds to or subtracts from.
- Effort: small. Confidence: medium.

**CASE-27 The Chinese "site <domain>" protocol string is defined 7 times**
- `A/chat/ui/ChatEvidence.kt:11`, `A/chat/ui/SourceViewModel.kt:51`, `A/capsule/CapsuleThread.kt:184`, `A/browser/ui/BrowserPageAsk.kt:406`, `C/learn/memory/TaskMemoryRecorder.kt:107`, `C/agent/StopSummary.kt:239`, `C/learn/skills/SkillDrafter.kt:135`; the generating site is `C/run/record/RunEvent.kt:311`.
- Problem: the structured `Place(kind=Site)` is flattened into a Chinese string on disk, then guessed back separately in 7 places.
- Fix: keep the constant in one place and provide `siteOf(label)`; new records carry a kind field. Extract the activity line format (`StopSummary.kt:117-134` and `TaskMemoryRecorder.kt:34-35`) as well.
- Effort: small. Confidence: high.

**CASE-28 Other duplication**
- About 45 small functions for reading JSON fields, with two different semantics; `Json { ignoreUnknownKeys = true }` instances: 40 in app, 64 in core. Core already has `C/net/JsonFields.kt`; promote it to shared.
- The copy loop of "64K buffer, check cancellation per chunk, throw when over the limit" is hand-written in 8+ places; the one at `A/skills/SkillImportFlow.kt:138` is not cancellable.
- Both download pipelines each implement "carry cookies per address on every hop" (`A/cap/web/WebStack.kt:48`, `A/browser/AuthenticatedBrowserDownloads.kt:36`).
- Two copies of `dumpsys audio` player parsing (`A/cap/phone/shell/AppsAfterTask.kt:73-81`, `AudiblePlayback.kt:38-69`).
- Multiple accessibility tree walkers, with different depths and limits.
- Sampled decoding is written 4 to 5 times; `A/chat/ui/SourceScreen.kt:102`, `A/task/ui/RunTimelineScreen.kt:399`, `A/task/ui/TaskPlaybackScreen.kt:218,236` decode the entire screenshot.
- The same code is written twice in `HttpMcpClient` (`C/cap/mcp/HttpMcpClient.kt:118-162` and `:240-288`), creating a new client for each request during the handshake; SSE parsing is a third copy.
- Two copies of failure copy: the Chinese fallback in `C/agent/FailureCode.kt:108-190` and the resource version in `A/task/TaskFailureCopy.kt` are parallel item by item.
- Two `MiniAppTools` with the same name (`C/remote/` and `C/miniapp/`), each with its own parameter validation.
- Same-named types: two `Risk` (`C/action/Approval.kt:23`, `C/tool/AgentTool.kt:14`); two `sameSite`.

### 3.6 Triggers and conversation storage

**CASE-29 Plan editing repeatedly fixes "changed A and lost B"**
- Commits: `c05b85b86`, `604fcd6c6`, `d61cab98d`, `a2fc9dbd4`, `744486a9f`, `7f563a677`.
- Root cause: `TriggerDefinition` (`C/trigger/Triggers.kt:18-64`) puts user configuration and runtime state in the same class; editing goes through "definition → text draft (minute precision) → rebuild definition", then recovers state by comparison (`PlanEditor.kt:221-229`).
- Related: `rezone` guesses "follow device" from "time zone string equals the old device time zone" (`Triggers.kt:409-410`), so when the user explicitly pinned a time zone and it happened to be the device time zone at the time, it gets moved.
- Fix: split into `TriggerSpec` and `TriggerState`; store `followsDevice` explicitly in the sidecar.
- Effort: medium to large. Confidence: medium.

**CASE-30 Conversation sidecar files (14 suffixes) have no registry**
- Locations: `A/chat/ConversationStore.kt:379-383` (deletion manually lists suffixes), `:274-282` (indexing lists them again), `:1146` (`title_auto` uses another naming scheme just to delete along with it). Title, pin, archive, etc. use non-atomic `writeText`, so being killed leaves an empty file.
- Fix: one `Sidecar` table (suffix, whether atomic), with deletion, indexing, and writing all consulting the table. The on-disk format does not change.
- Effort: medium. Confidence: high.

## 4. Dead code and architecture cleanup

### 4.1 Three big ones that need a decision

**DEAD-1 The final review chain is unreachable on the product path** (reviewed, formerly CLEAN-2)
- Evidence: `A/task/RunAgentStage.kt:113` and `RunToolStage.kt:142` hard-code `reviewFinalAnswer = false`; `C/agent/AgentLoop.kt:174` defaults to true; nothing in main constructs `Verifier`.
- Only exercised in tests: `C/safety/verify/Verifier.kt` (317 lines), `P/roles/verifier.md`, `C/agent/AnswerReview.kt:60-87`, the send-back branch in `AgentLoopFinish.kt:104-117`, `TurnPolicy.unconfirmed`, three feedback keys, `AgentLoop.VERIFYING_NOTE` / `UNCONFIRMED_NOTE`; tests such as `VerifierTest` (327 lines).
- Outdated statements: the comment "must be provided on the product path" at `AgentLoop.kt:124`; a prompt line in `capabilities/general.md:15-17` that no longer holds in the product.
- Options: if not restoring it, delete it (keep `Grounding`, `EvidenceLedger`, and deserialization of old events); if keeping it, move it to the evaluation side, keep the prompt out of the APK, and change the core default to false.
- The whole file cannot be deleted (added after codex review): the `Evidence` class defined at `Verifier.kt:64` is still constructed on the product path, via the call chain `AgentLoopFinish.kt:99-102` → `AnswerReview.kt:44-45` → `C/tool/ToolDispatcher.kt:416-420`. Move `Evidence` out before deleting.
- To be confirmed: whether evaluation still depends on it.

**DEAD-2 Proactive learning management operations have no callers** (formerly CLEAN-1)
- After the "What Claire knows" page was retired: seven StateFlows in `A/proactive/LearnDigestOps.kt:126,189,282,294`, `LearnTopicOps.kt:21,50,135,148-158`, `LearnJournalOps.kt:127`, `LearnRunner.kt:120-144`.
- `A/proactive/ProactiveRuntime.kt:135,138` hard-codes `sensitive = { false }` and `digest = { true }`. Only the "allow sensitive inference" direction is unreachable; filtering of sensitive content itself is running (`LearnDistill.kt:166,176` passes the policy, `C/proactive/TopicPool.kt:182,191` and `ContactPool.kt:192` enforce it), so it cannot be deleted as an entire branch. (Wording corrected after codex review.)
- `budgetChanged` and `limitOf` at `C/model/usage/ProactiveBudget.kt:60` are leftovers after the budget settings were retired.
- The test `LearnRunnerTest.kt` (3384 lines) tests a lot of this.
- To be decided: whether to keep this kind of UI.

**DEAD-3 Old and new dual voice paths** (formerly ARCH-4)
- `migrated` hits 68 lines across 23 files in the app; that count mixes in migration markers unrelated to voice (`vdl_migrated` in `DeviceAccessSettings.kt`, markers in `PlainData.kt`, etc.); the conditional forks for the dual voice paths are about 24; `TtsProtocol` is two same-named enums (`A/settings/VoiceSettings.kt:20`, `A/voice/model/VoiceCatalog.kt:68`).
- `CallVoiceProtocol` and `RealtimeProtocol` correspond one-to-one and are connected through a conversion layer; the old `CallVoiceProfileStore` is still on the runtime path; the new `SttAdapter` has to translate back to the old `SpeechEngineSpec`.
- `f5d469831` and `9f662adee` are bugs where the two identity systems do not match (`49cbb2e2d` fixed an invalid selection within the catalog, so it does not count as this category).
- Fix: the runtime path recognizes only the catalog's `VoiceModel` and binding; old profiles remain only in migration.
- Risk (added after codex review): `A/voice/model/VoiceModelEnvironment.kt:87-109` keeps the old behavior when migration fails and repairs a corrupted catalog with old data; `A/voice/VoiceInput.kt:55` and `A/calls/CallVoiceOps.kt:51,96` actually depend on the old path. Failure recovery and usability for existing users must be solved before the old path can be retired.
- Effort: large. Confidence: medium.
- Done (third batch): all `migrated` forks on the runtime path are removed (voice input, file transcription, read-aloud, AI calls, in-app voice calls, voice task assignment). Failure recovery is now a projection: `LegacyVoiceProjection.of` is a pure function from "old profile → catalog entry"; migration writes it to disk, and when migration fails or the catalog cannot be read, `VoiceModelEnvironment.projectLegacy` puts it into the in-memory catalog, so all three states resolve to the same identity (`LegacyVoiceProjectionTest`). `CallVoiceProtocol` is merged into `RealtimeProtocol`, the two `TtsProtocol` are merged into one, and old names are mapped only when reading or writing old files. What remains: when migration has not succeeded, the settings page is still the old page and edits old settings (`migrated` is only checked by these settings-page branches); `CallSettings` old credential migration and `migrateDefaultGreeting` are kept per the cutoff line.

### 4.2 Safe to delete immediately

Of 7189 top-level declarations, about 30 items and 250 lines are unused by both main and tests. The ones spot-checked below are marked "reviewed". Codex checked references for every item in this section; four items in the original draft could not be deleted as written and have been rewritten or moved to §4.3.

1. `LanguagePromptDialog` at `A/settings/ui/LanguagePromptDialog.kt:90` (about 120 lines, reviewed); `hasPrompted`, `markPrompted`, and `KEY_PROMPTED` at `A/i18n/AppLanguage.kt:47-56,126`. They were not deleted after `328dac9dd` changed first launch to follow the system. `filterLanguages` in the same file is still used and must stay. Clean them as a group: `markPrompted` is still called by `set()` at `AppLanguage.kt:125-126` (the written value is never read); three device tests read and write `language_prompted` as a string (`SidebarDestinationsDeviceTest.kt:28`, `InlineScreenControlDeviceTest.kt:37`, `PhysicalFoldDeviceTest.kt:43`, reviewed), so they must be changed together.
2. `MikaIcons.Power`, `Steer`, `Hash`, `Sun`, and `Smear` in `A/ui/theme/Icons.kt` (two reviewed).
3. Dead copy constants: `PhoneSetupCopy.ROW_TITLE`, `ROW_SUBTITLE`, `REPAIR`, `REPAIR_SUBTITLE`; `ModelsCopy.ROLES`, `KIND`, `API_KEY`, `CHANGE`; `ChatCopy.KEPT_PAGE`; `CapsuleCopy.EXPAND`; `RunMetricsCopy.STATS_SUBTITLE`; `UsageCopy.settingsValue`; `GroundingCopy.GROUP`. After deleting them, also clean up the string keys that become orphaned, then run `python3 tools/i18n/translations.py check`. Before removing keys, check references one by one again: `settings_phone_ops`, `phone_repair`, `model_kind`, `cap_vision`, `capsule_expand` are still used directly elsewhere and must not be deleted along with the wrapper constants.
4. Miscellaneous: `Danger` and `aiCount` in `A/mcp/ui/ConnectAiPages.kt`; `ConversationStore.lastMessageAt` (reviewed); `MikaApp.runningCalls` (reviewed); `PluginErrors.INVALID_PACKAGE`; `MikaLinks.REPO_LABEL`; `ProcRunner.collect`; `RemoteOwnership.UNSCOPED`; `ConnectionWatch.isGone`; `SlackApi.historyAfter` (reviewed); `ExportIds.files`; `Feedback.has`.
5. `P/roles/app_classifier.md`: no load site in main; it is kept only by the `PromptLayoutTest.noOrphanFiles` allowlist (reviewed). Update the allowlist in sync when deleting it.
6. All three values of `CallVoiceProtocol.supportsInAppCall` return true (reviewed), and the comment is still the old one. The check at `VoiceCallController.kt:191` can be removed; the condition at `:292` also contains `profile == null`, so only the latter half can be removed, not the whole thing.
7. Two stale allowlist entries in `RepoRulesTest` (`ProactiveLearnScreen.kt`, `personal`); `app/lint-baseline.xml:3174` points to a deleted file, and another 15 entries contain personal paths; regenerate after the deletions are done.
8. `typealias TaskRegistry = TaskCenter` (the comment calls it a "legacy name from the migration period"); just update the references in two tests.
9. The old-marker cleanup line at `A/cap/sandbox/SkillsSync.kt:63`.
10. Small fallback: the empty 403 branch at `DiscordApi.kt:348-350`.

### 4.3 Needs intent confirmation first

- **`FeatureFlags.persona`** (reviewed): `setPersona` is only called by tests; no UI can change it. If it is deleted as always-on, we need to decide how to handle old installs where it was manually turned off.
- **Six SpeedFlags** (`inlineScreen`, `batchSteps`, `adaptiveVision`, `replay`, `lightSteps`, `tablesAtBirth`): the v6 upgrade turns them all on at once; there is no entry in settings, and only evals turn them off temporarily. About 30 checks. If evals do not do a comparison, promote them one by one to permanent.
- **`SpeedFlags.deepLinks`**: a known, intentionally deferred feature; keep it, out of cleanup scope.
- **"Unpair"** (old CLEAN-5): `BuiltinShell.unpair` and `RecoveryPermissions.revokeAll` have no callers in main, yet `docs/dev/capabilities.md:80,97` still describes them. Was it intentionally retired, or was the entry point lost?
- **`releaseAnimations` and the restore side of `AnimationHold`** (moved here from "can be deleted immediately" after codex review): the old doc says "can be deleted after one release", but it is still on the product path: `A/task/TaskRun.kt:752` calls it at the end of every task (reviewed), `TaskRecovery.kt:205-266` has multiple recovery entry points, and `AnimationHoldTest` still verifies recovery. The number of releases passed cannot prove that all old installs have recovered; whether to delete it should be decided by "is there still any path that turns animations off now".
- **`remoteUnlock`** (same as above): all four channels set it to true, but the interface default is false (`A/channel/RemoteChannels.kt:19-22`, reviewed); `unlockCheck` uses it to decide whether to grant unlock authorization, and `RemoteChannelsTest.kt:60-65` specifically verifies that channels that do not declare it get nothing. It is the protection that "new channels cannot unlock remotely by default", not a redundant field; keep it.
- **`A/cap/phone/shell/CallAudioPreflight.kt`**: a `@Keep` manual diagnostic entry point with no callers anywhere in the repo; undecided after two rounds.
- **About 45 declarations used only by tests**. More like feature leftovers: `WebHandover.showLogin`, `ProviderServices.proactiveModel`, `WebUrlPolicy.sameSite` / `sameOrigin`, `ScreenGraph.commonPrefix`, `ContextBuilder.clipBody`, and three methods of `CdpCommands`. Test doubles placed in main: `MemoryChildRunStore`, `ComponentLib`; they can be moved to testFixtures.
- **`RetiredVoiceModels.shutdowns = emptyList()`**: the whole expiry-based retirement mechanism is currently idle; it is a table kept for the future.
- **`TEMP_COMPACTION_EVERY_ROUNDS`** (`A/settings/ProviderTypes.kt:165-169`): the comment says "delete after validation passes"; currently it is 16 rounds for all models. Once decided, rename it to drop TEMP.

Not dead code, do not delete: `A/shell/ScreenInspectMain.kt`, `HelperMain.kt` (the CLI launches them by class name); `KnowledgeIndex.main` (used by the build); `NioFdSys`, `SANDBOX_PACKAGES`; the whole `C/eval/` package; fields with `@SerialName` in the channel APIs; the manifest entry packages `a11y/`, `assist/`, `sandbox/`, `shell/`, `setup/`.

### 4.4 Migration code

About 12 one-off migrations have no unified registry and each uses its own check. The project is only 8 weeks old; suggest first setting a floor of "below version X, no direct upgrade", then building a migration table (name, introduced version, completion marker) next to `StartupChores`.

| Location | Introduced | Verdict |
|---|---|---|
| `AppLanguage.KEY_PROMPTED` | v0.1.50 | The dialog is retired; can be deleted now |
| `SkillsSync.kt:63` | v0.1.0 | Can be deleted |
| `container-proxy.bin` in `A/settings/NetProxyStore.kt` | v0.1.32 | First batch |
| `repairStaleContextDefaults`, `migrateRoles` in `A/settings/ProviderPersistence.kt` | v0.1.35 / v0.1.0 | First batch |
| `claimLegacy` in `A/task/RemoteTaskReceipts.kt:73` | v0.1.38 | First batch |
| `LEGACY_*` in `A/settings/WebSearchSettings.kt:68-90` | v0.1.39 | First batch |
| `A/calls/CallSettings.kt:114`, `CallPolicy.migrateDefaultGreeting` | v0.1.40–41 | Decide together with DEAD-3 |
| `releaseAnimations` | v0.1.52 | Still on the product path; see §4.3; cannot be deleted based on version count |
| Old evidence format in `A/chat/ui/ChatEvidence.kt:27` | — | Add to the retention-period list |
| `migrateOwner`, `PersonalHistoryImport`, `PlainData.migrate`, `vdl_migrated`, `speed_defaults_applied_v6`, `LEGACY_NOTE` | After v0.1.57 | New; keep |
| `C/tool/LegacyNames.kt`, `C/run/record/LegacyEvents.kt`, old `TraceFiles` format | v0.1.0 | Needed to read old records; not a one-off migration; keep |
| `LEGACY_IMAGE_PATH` in `WechatChannel.kt:179-188` | — | Dead code once the old ledger is cleared |

### 4.5 Architecture boundaries

The rules enforced by `PackageDependencyTest` are not broken. Beyond those rules:

- **Lower layers in core reference higher layers**: `C/model/usage/ConversationUsage.kt:3-7` references `agent` and `frontdesk`, so the file is in the wrong layer; `C/model/oauth/LoopbackCallback.kt:3` references `device.adb.OwnListeningPorts`, a generic port utility placed in the adb package.
- **`ToolContext` is a big bag holding the ports of every feature**: `C/tool/ToolContext.kt:15-63` directly knows the port types of `trigger`, `self`, `search`, and `proactive`.
- **`cap/` obtains business objects via `applicationContext as MikaApp`**, which package-level rules cannot catch; at least 10 places (count reviewed): `A/cap/phone/skydive/AndroidSkydivePort.kt:23-24`, `SkydiveStage.kt:257-258` (these 4 are new), `A/cap/phonedata/NotificationData.kt:20`, and the `as?` variants at `A/cap/sandbox/AndroidSandbox.kt:153`, `A/cap/phone/a11y/ScreenAccessibility.kt:73,176,511`, `MikaInputMethod.kt:47`. Should be changed to injection.
- **The `capAllowed` allowlist is wider than the docs**: it permits `settings`, `media`, `web`, `MikaApp`. Tighten it to match the docs, or change the docs.
- **`ShellCallAudio.kt`** belongs to AI calls by business domain, yet sits in the phone-operation shell directory.
- **`FeatureFlags` is misnamed**: most of its 287 lines are appearance and capsule preferences. Can split the class without touching storage.
- 27 pairs of bidirectional dependencies between package groups; the docs do not promise unidirectionality, so just record them.

### 4.6 Docs and repo hygiene

- **The `architecture.md` directory table omits `A/skydive/` (1609 lines) and `A/diag/`** (also a correction: the only Java file under `app/src/main` is `org/webrtc/AnyH264EncoderFactory.java`, used by Skydive's WebRTC, not a leftover; the original draft's claim that `A/pocket/` still has a .java is wrong); "skydive" cannot be found anywhere in the text, and `roadmap.md` does not mention it either.
- **`architecture.md:54`** says `companions/` is three companions that "do not go into the APK"; there is actually a fourth, `companions/tailscale`, and it is compiled into the APK (`libmikats.so`, 7.9MB).
- The `tools/` list at **`architecture.md:56`** omits `tools/models`, `tools/release`, `tools/uyghur`.
- `docs/dev/persona.md:111` still mentions `RunSpec.disabledCapabilities`, which no longer exists in the code.
- **Two unarchived changes in `openspec/changes` have landed in code, but not a single box is checked in `tasks.md`**: `feat-annotated-quote` (0/31) can be archived; `feat-screen-map` (0/53) can be archived after confirming Task 10, and we need to decide whether `commonPrefix` is wired into replay or deleted.
- One-off snapshots are still in `docs/dev`: two triage docs, `flashphone-v1.1.6-v1.1.12.md`, `miniapps-acceptance-2026-12-01.md` (which by directory convention should be in `docs/design/acceptance/`), and `remote-device-access-check.md`.
- `docs/granted-folders.md` has no English version.
- **`docs/design/prototypes`**: 127 files, 19.5MB, only 13 referenced elsewhere; `2026-11-25-empty-chat-greeting.html` alone is 11MB.
- **`docs/design/plans`**: 31 documents with no "implemented" marker or archiving mechanism.
- Tests for behavior that no longer exists: follow DEAD-1 and DEAD-2. The flag tested by `FeatureFlagsPersonaTest` is still being read (there is just no UI to change it), and in `PhoneSetupCopyTest:47,54` only some constants on the same line are retired; both go with their respective cleanups and are not counted separately.
- Of the 26 files in `app/src/test/.../ui/`, 22 do not test `ui` (old CLEAN-21); purely a placement issue, lowest priority.

## 5. Other optimizations

### 5.1 Build and CI

**OPT-1 Release builds do not enable R8 or resource shrinking** (reviewed)
- `app/build.gradle.kts` has no release minify configuration, and there is no proguard file anywhere in the repo.
- The arm64 release package is 165.4MB (144MB on 12-07): dex 59.8MB, `rootfs.tar.xz` 60.7MB, native libraries 30.8MB, `resources.arsc` 8.1MB. dex is the only part that can be shrunk substantially without changing functionality.
- Risk: 23 private-API reflection sites, multiple JNI libraries, kotlinx.serialization, Shizuku, AIDL; a missed keep rule only crashes at runtime. First do a real-device regression on a perf build.
- Entry points launched by class-name string need separate keep rules: `C/device/shell/HelperHandoff.kt:22,55-57` launches `A/shell/HelperMain.kt` with a command string, and it has only `@JvmStatic` and no `@Keep` (reviewed), whereas the similar `ScreenInspectMain.kt` has one. Add it before enabling R8. (Added in codex review.)
- Effort: medium. Confidence: high on the current state; how much can be saved is speculation.

**OPT-2 The CI app job takes about 22 minutes, half of it Lint**
- `tools/check.sh:33`. The second gradle invocation, `:app:lintDebug`, takes 10 min 12 s and also analyzes unit-test and device-test sources.
- Fix: split Lint into a parallel job (expected to drop to about 12 minutes), or use `lint { ignoreTestSources = true }`.
- Effort: small. Confidence: high on the timing; the gain from splitting needs measurement.

**OPT-3 CI build cache almost never hits**
- `.github/workflows/ci.yml:33,62,99,132`. `:core:compileKotlin` is compiled once in each of 4 jobs.
- `BuildConfig.GIT_HASH` at `app/build.gradle.kts:10-12,25` changes on every commit, so the app compile can never hit the cache; there are only 4 usage sites, so it can be changed to be read at runtime.
- Configuration cache is not enabled.
- Effort: small. Confidence: the misses are a fact; the cause is medium confidence.

**OPT-4 Dependencies are somewhat old, with no automatic updates**
- Compose BOM 2024.12.01, AGP 8.7.3 (only tested up to compileSdk 35; the project uses 36, so every build prints a warning), Gradle 8.11.1. No dependabot.
- Upgrading Compose across two years may change the UI look and feel, conflicting with "do not change the UI"; for now upgrade only AGP, Gradle, and non-UI libraries.
- Effort: medium.

**OPT-5 Large files go straight into git**
- `.git` is 453MB. `rootfs.tar.xz` at 59MB already has 6 historical versions; two AARs total 51.5MB.
- Fix: download and cache at build time by checksum (the offline voice pack already works this way). Shrinking history is not recommended.

**OPT-6 Small items**
- `app/src/main/baseline-prof.txt` has not changed since v0.1.0; after screens moved into each feature's `ui/` subpackage, its coverage has narrowed.
- `test-apk.yml` does not install Go and relies on what the runner ships; inconsistent with `ci.yml`.
- The version numbers of `companions/mika` and `mika-feishu` have always been 0.1.0, so when users report issues the version cannot be told apart; the release script can align them along the way.
- The CLI hardcodes the phone-side file protocol constants (`companions/mika/scripts/mika_cli.py:39-41,485`), so if the phone changes the chunk size the CLI reports a protocol error; send them in `limits` and have the CLI read them first.

### 5.2 Performance

**OPT-7 Conversation storage reads and writes the whole file every time**
- Every appended turn reads, parses, encodes, and rewrites the whole file (`ConversationStore.kt:995-1016,1101-1121`), accumulating to O(n²).
- Many calls that "only want to know a tiny bit" also read the whole file: `A/task/TriggerRuntime.kt:347,478`, `RunRecovery.kt:112`, `PhoneHistory.kt:97` (only checks whether a runId exists; `PhoneHistory.kt:45-65` needs the full history for paging and `TriggerRuntime.kt:439-443` needs to read the old state, so these two cannot be switched to `hasRun`); `ConversationTitler.kt:35`, `NoticeTalks.kt:62` (only check emptiness); `A/frontdesk/DeskRegistry.kt:157-159` (reads the whole file for each sub-conversation just to get the first turn).
- `allRecords()` holds the storage lock while reading all conversations (`:951-967`), so whenever the file store refreshes it blocks task writes.
- Building the index for the first time does about 9 sidecar probes per conversation (`:274-303`), even though `dir.list()` already returned all file names.
- Fix: add a small LRU keyed by "file name + mtime + size" to `read(f)`; serve "is it empty, first sentence, turn count" from a summary table; add `hasRun(id, runId)`. Switching to line-by-line append is a format change, so defer it.
- The lock in `allRecords` cannot simply be narrowed (added in codex review): `cleanKeptFiles` at `:405-428` calls it under the same lock to decide whether an attachment is referenced for the last time before deleting the file. Releasing the lock could wrongly delete a file just referenced by a new record. First reduce the lock hold time with caching, or build a reference-count index for kept files.
- Effort: small to medium. Confidence: high.

**OPT-8 Backup export and import read the whole package into memory**
- Location (corrected after codex review): export reads each file into memory before writing the zip at `A/backup/BackupEngine.kt:240-290`. On import, `A/backup/ui/BackupScreen.kt:76-79` first reads the whole archive into memory, and `BackupEngine.kt:548-551` only checks the cumulative size after each individual entry has been decompressed; 128 MiB is the cumulative limit after decompression, not an upper bound on peak memory. Low- and mid-range devices may OOM.
- Fix: the import side already has on-disk staging (`:356-404`); what needs changing is the decompression front end and the UI's pre-read. The export side intentionally "reads and checks everything before opening the target file" (`:216-219,296-313`); writing directly as it reads would truncate the user's existing backup when the limit is exceeded or a read fails; to stream, first write a temporary file and then swap it in.
- Effort: medium. Confidence: medium.
- There are two other correctness issues in the same file; see §7 items 2 and 3.

**OPT-9 Web search creates a new OkHttpClient for every task**
- `A/settings/WebSearchSettings.kt:104-128`; `A/task/RunToolStage.kt:117-133,252` calls it when installing tools and in the subtask creation callback; `A/self/AndroidSelfPort.kt:83` also creates one just to check whether it is "configured". The `pools` in `C/net/NetProxy.kt:74-81` stores weak references and only clears stale entries when proxy settings change (verified); otherwise it grows with the number of tasks, but the volume is very small.
- Effort: small. Confidence: high.

**OPT-10 Main thread and polling**
- The settings page navigators traverse the accessibility tree cross-process on the main thread (`DeveloperOptionsNavigator.kt:97,189`, `WirelessPairingNavigator.kt:49`), once every 350–400ms, for up to 60 seconds.
- Pocket mode polls the main thread every 100ms while waiting for the user (`PocketGuardManager.kt:149-157`), creating a new `MainScreen` each time.
- Reflection lookups in the helper are redone every time (`A/cap/phone/shell/ShellTaskOps.kt:38-60`, `ShellService.kt:271-336`), and they are on the 100ms polling path.
- A background thread calls `runBlocking(Dispatchers.Main.immediate)` to get cookies (`WebStack.kt:48` etc.); if the main thread is waiting on that download, this is a deadlock pattern.
- Non-streaming Markdown is parsed synchronously during composition, with no cross-item cache (`A/ui/MarkdownText.kt:150`). The share needs to be confirmed with a trace.
- `MikaApp` has about 60 `by lazy` services; whoever touches one first pays the disk-read cost. Use `StartupTimer` to identify the heaviest main-thread first accesses and warm them up in the background.
- A new Regex is created every time on hot paths: `A/cap/phone/a11y/MainScreenSpill.kt:139-140`, `C/miniapp/Feeds.kt:123`, etc.
- 36 instances of `ApplySharedPref` (synchronous `commit()`), 16 in `FeatureFlags.kt`; check each one to see whether it is intentional.

### 5.3 Diagnosability

**OPT-11 Swallowed exceptions**
- About 56 instances of `runCatching { shell.xxx }.getOrDefault(...)` (`ScreenSpill.kt` 17, `AndroidScreen.kt` 12, `AppOpening.kt` 10). The helper process dying, the system refusing, and the thing genuinely not existing are indistinguishable, so the model gets the wrong reason. Change to `shellCall(name, default) { }`, mapping a Binder disconnect to an explicit `helper_lost`.
- The storage layer has about 420 lines of `runCatching`; when the disk is full this shows up as "the title is gone, the pin is gone" with no trace; in suspend functions it swallows coroutine cancellation. Add `runCatchingLogged` and `runSuspendCatching`.
- Channel push failures are not logged (`A/channel/ChannelOwnerSender.kt:86-91` etc.).
- Auxiliary model call failures are all silent nulls; handled with CASE-21.

**OPT-12 Minor items**
- The "thinking" placeholder is only kept in memory (`A/channel/ChannelPlaceholders.kt:14`); if the process is killed midway, that placeholder stays in the conversation forever.
- Throwaway coroutine scopes: `A/ui/viewer/FileViewerScreen.kt:476`, `A/cap/web/cdp/NetworkTracker.kt:123`, etc.; use an app-level scope consistently.
- Lint findings that are real issues: `UnspecifiedRegisterReceiverFlag` (`A/cap/phone/setup/BuiltinShellRecovery.kt:151`; targetSdk is already 35, whether it will throw is to be confirmed); 2 `StaticFieldLeak`; 26 `PrivateResource` (`state_on` / `state_off` have the same names as Compose private strings, unintentionally overriding the screen reading's on/off state description; just rename the keys).

### 5.4 Tests

Overall very healthy; test names mostly describe general rules (fewer than 0.3% contain specific brands, apps, or model names).

- **A single class, `SplashAdTest`, accounts for 26% of core test time** (50.6 seconds). `SplashAdSkipper` uses a real clock (`C/cap/phone/SplashAd.kt:139,189,229`, verified), so the loop spins under virtual time. Injecting a `TimeSource` is enough.
- **1,005 device tests are only compiled, not run**. Of these, 75 Compose tests only use `createComposeRule` and could theoretically be moved down to Robolectric (adding one test dependency); feasibility to be verified.
- **Duplicated test doubles**: core's testFixtures has no fake model, while the app has 5 nearly identical `FakeModel`s and 17 `FakePort`s. Move `FakeModel` and `FakeScreen` into testFixtures.
- **557 lines of compiler warnings, 80% of them the same opt-in warning**. Add a compiler argument to the test source set so that the roughly 100 lines of real warnings become visible.
- **Tests tied to special cases**: `FinancialJobTitleTest` (with CASE-16), `ExecutionWindowTest.kt:14` etc. (with GEN-18), `LeakedToolMarkupTest` (with CASE-9).
- **Guard tests worth adding**: "every top-level package in app and core is in the architecture document's directory table"; "every `test_*.py` in the repository is covered by `check.sh`" (`tools/models/test_refresh_catalog.py` is currently not run by anyone, and `companions/mika-feishu/tests` is not included locally).
- Oversized test files: `ChatViewModelTest.kt` 4225 lines, `LearnRunnerTest.kt` 3384, `ProviderStoreTest.kt` 2144. Low priority.

### 5.5 Splitting large files (none of these touch the UI)

- `A/chat/ConversationStore.kt` (1209 lines): usage statistics, current conversation pointer, summary index, a dozen or so side attachments, branches, call records, and turn add/delete/update. Split into several classes, still forwarded externally by the facade, with the same single lock.
- `MikaRoot` in `A/ui/MainActivity.kt`: one Composable of about 600 lines with dozens of `remember`s; any state change recomposes the entire root. Gather state into a few holders and split by route.
- `A/task/TaskRun.kt` (908 lines): manual screen control, MCP endpoint assembly, media sharing, audio port migration, plus more than 40 one-line forwards.
- `C/agent/AgentLoop.kt`: about 40 constructor parameters, some existing only for tests and evaluation. Consolidate into three or four config objects.
- `A/calls/VolcRealtimeClient.kt` (879 lines): split along with GEN-19.
- `A/cap/phone/shell/ShellCallAudio.kt` (1075 lines): diagnostics, policy, conversation pump, routing.
- `A/selfcheck/AndroidSelfCheck.kt` (953 lines): 11 checks plus the screen-off flow; one file per item.
- `A/browser/UserBrowser.kt` (1008 lines), `A/cap/web/WebScreen.kt` (972 lines): the latter already has a splitting pattern such as `WebTypingOps`; continue splitting in the same way.
- `A/cap/phone/a11y/AndroidScreen.kt` (762 lines): the companion piles up about 60 duration constants and a dozen or so hints for the model.

## 6. Suggested order

### First batch: small changes with certain benefits

1. GEN-20 Connect the WebSockets for real-time calls and streaming recognition to the proxy.
2. The items in §4.2 that can be safely deleted immediately; archive `feat-annotated-quote`; add Skydive, tailscale, and `tools/` to the docs.
3. CASE-20 Unify JSON parsing into `ModelJson`.
4. CASE-10 Add pricing for fallback models; CASE-11 memoize `stream_options`; OPT-9 reuse the search client.
5. GEN-28 the parameter count on Android 10; GEN-7 the two ASCII digit restrictions; GEN-9 the back key direction; currency recognition in GEN-2 (three places share `\p{Sc}`).
6. GEN-16 Remove the 12306 special case (keep the tag whitelist); GEN-17 the two Chinese e-commerce rules.
7. OPT-2 Split Lint into jobs; inject a clock into `SplashAdSkipper`; add the opt-in argument to the test source set; wire `test_refresh_catalog.py` into the checks.
8. CASE-22 Replace `take` with `takeWhole` and add a rule; CASE-25 consolidate MIME into a single point.
9. The three correctness issues added by codex in §7 (Skydive scroll turning into a tap, inconsistent backup export/import limits, backup replacement failure losing old files); first confirm whether each can be reproduced.

### Second batch: structural changes that solve a class of problems

1. GEN-1 the lexicon and normalization functions, first covering the GEN-2 payment gate and GEN-3 duplicate-tap protection, then rolling out to GEN-5, GEN-6, and GEN-8.
2. CASE-2 shared HTTP executor for channels → CASE-3 ledger → CASE-1 inbound pipeline → CASE-4 send templates.
3. CASE-7, CASE-8, CASE-9, CASE-12 shared mechanisms for model adapters.
4. CASE-23 MediaStore writes, CASE-24 file names, CASE-21 `RoleCall`.
5. OPT-7 conversation read cache and lock; OPT-8 streaming backup; CASE-30 side attachment registry.
6. CASE-16 Judge the payment gate by element role; CASE-17 deduplicate prompts.
7. OPT-11 unified wrapper for swallowed exceptions.
8. CASE-14 settings page navigators; GEN-30 desktop package.

### Third batch: large changes that need a decision first

1. DEAD-1 Whether to delete or keep the finalization verification chain.
2. DEAD-2 Whether to delete or keep the active learning management operations.
3. DEAD-3 Retire the old voice path; the cutoff version line for the migration code in §4.4.
4. GEN-19 Change the real-time call interface to neutral types and extract a base class.
5. CASE-13 Skydive reuses the main path's screen operations.
6. CASE-29 Split trigger definition and state.
7. GEN-4 Let the model judge memory edits for languages outside the table (keep the negation check; needs evaluation); GEN-13 change role prompts to English (requires regenerating golden samples).
8. OPT-1 Enable R8.
9. GEN-29 Add x86_64 to the sandbox.
10. The six SpeedFlags items, `persona`, "unpair", `CallAudioPreflight`, and the other items in §4.3.

## 7. Omissions added by codex review

This section was read out of the call chains during codex review and was not covered in the original investigation. I checked items 1, 2, 3, and 7 against the code; the rest were not checked one by one. None have been reproduced on a real device or in tests, and the frequency is unknown.

1. **Skydive scrolling may turn into a tap** (code verified). `C/cap/phone/skydive/SkydiveDriver.kt:86-94` clamps the scroll endpoint to within the screen, and `:160-165` calls `tapXY` directly when the start and end points map to the same point. If the cursor is at the top edge of the screen and scrolls outward, a non-zero scroll command becomes a tap. Fix: send no action when the start and end points coincide.
2. **A backup that can be exported may not be importable**. The cumulative size exported by `A/backup/BackupEngine.kt:232-239,296-313` does not count the manifest, but `:548-551` on import counts the manifest toward the same 128 MiB limit. A valid export package close to the limit will be rejected by its own import logic.
3. **Backup replacement failure may lose old files** (code verified). `BackupEngine.kt:399-411` deletes the old target before `renameTo`; if the rename fails, it only clears the staging file, does not restore the old target, and does not roll back previously replaced files. Fix: rename the old file to a backup first, and delete it only after all replacements succeed.
4. **Chunked sending partially succeeds but the whole message is recorded as failed**. `C/cap/telegram/TelegramApi.kt:242-258` sends chunk by chunk and still throws when an earlier chunk has been sent and a later chunk is rejected; `A/telegram/TelegramChannel.kt:80-85` and `C/run/Outbox.kt:55-64` can only record the whole message as Failed and cannot express "partially delivered". CASE-2's unified HTTP classification cannot solve this.
5. **The Discord heartbeat issue can be narrowed down one more step** (continues CASE-6). Heartbeat sending in `C/cap/discord/DiscordGateway.kt:108-138,183-189` has its own coroutine, but clearing the ACK flag and message callbacks share one serial consumption loop. `A/discord/DiscordRuntime.kt:92-99` waits there for catch-up or download; when the wait crosses a heartbeat period, even if the ACK is already in the queue, it may be judged as a missed ACK and disconnect.
6. **The local change check happens after the extra tap** (continues GEN-3). `A/cap/phone/a11y/AndroidScreen.kt:429,443-456` takes a local signature of the tap position in advance, but only calls `spotSettled` after `awaitChange` returns, and by then `ChangeWait.kt:64-68` may already have performed the extra tap. When there is only a local change and the coarse-grained detection does not notice it, this existing evidence is too late to prevent the duplicate action.
7. **The R8 risk list missed `HelperMain`** (code verified). Already merged into OPT-1.
8. **The front desk assistant also reads result attachments entirely into memory**. `A/frontdesk/DeskResultFiles.kt:19-26` calls `readBytes()` on each text attachment and converts it to a string, and `C/frontdesk/DeskToolExecutor.kt:58-68` concatenates all the content into the same result; `C/cap/sandbox/ShareRules.kt:11,29-30` allows a single shared file up to 100 MiB. This is the same class as OPT-8.
