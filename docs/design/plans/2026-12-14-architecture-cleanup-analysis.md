# Claire comprehensive review: architecture, cleanup, and patch-style implementations (2026-12-14)

Based on commit `6d5885c9a` (0.1.61). This document is a working draft for people and Agents who will do the work later: each item has an ID, location, evidence, fix, risk, and confidence, and can be claimed individually by ID.

## 0. How to use this document

### Scope and three hard constraints

This round is optimization only; the three constraints apply to all items:

- **No new features.**
- **Do not change page UI**: the appearance and interaction of Compose pages stay unchanged. Business logic, duplicated state, and unused Composables mixed into page files may be changed.
- **Do not change external behavior**: tool names and parameters, CLI commands, MCP protocol, relay protocol, readability of on-disk data formats, and the scope of blocking and allowing all stay unchanged.

Some items are high-value but touch the third constraint; they are separately marked "touches external behavior", placed in the fourth batch, and require the maintainer to decide first — do not act on them unilaterally.

### Method and confidence

About 300,000 lines of production code across the repository were reviewed read-only in 8 areas (core main loop, models and providers, capability layer and device adaptation, App backbone, voice and telephony, channels and MCP, learning and mini apps, repository-wide cross-cutting scan). No builds or tests were run, and no real device was used.

"No callers" conclusions come from whole-word searches across app, core's main / test / androidTest, manifests, resource xml, companions, and tools; no compile verification was done. Before deleting, grep once more, and after deleting run the corresponding section of `tools/check.sh`.

Each item's "confidence": high = evidence is conclusive; medium = current state is conclusive, but the fix or impact surface is uncertain; low = only a lead. Items marked "re-verified" were independently checked again during consolidation. Parts marked "unverified" must be investigated before acting.

### Path abbreviations

- `A/` = `app/src/main/java/com/wangzan101/mika/`
- `C/` = `core/src/main/kotlin/com/wangzan101/mika/core/`

Line numbers are based on `6d5885c9a` and will drift later; find by symbol name.

### Project rules to follow when working

- Fix a class of problems, not a patch for an individual case. Each item's "same cause" lists other paths with the same cause, which must be covered together; tests should pin the general rule, not just the case in the report.
- When reporting, state: what the root cause is, and which other paths were covered this time.
- Do not add defensive code, validation, or fallbacks along the way.
- Brand adaptation goes uniformly through the device profile `C/device/DeviceProfile.kt`; unrecognized models fall back to the generic AOSP approach.
- Fully qualified component names registered in the manifest must not be changed; the small packages `a11y/`, `assist/`, `sandbox/`, `shell/`, and `setup/` are entry points kept for this purpose and are not legacy.
- Do not set a file line limit; split only when responsibilities are genuinely mixed.

### Relationship to the 12-07 analysis

[`2026-12-07-project-optimization-analysis.md`](2026-12-07-project-optimization-analysis.md) focuses on feature gaps (release package, model failure paths, device adaptation, diagnosability); this one focuses on architecture, cleanup, and patch-style implementations; the two are complementary. Two items named there that remain unaddressed (`CircuitBreaker`, the wrap-up verification path) have been merged into CLEAN-2 and CLEAN-6 in this document.

## Progress (updated 2026-12-14)

The first and second batches (including 2-E and 2-F) are done, committed on main. The item bodies below are kept as-is for the record; use this section as the source of truth when claiming work, and do not redo completed items.

### Completed

| Item | Commit | Notes |
|---|---|---|
| BUG-1, ARCH-10 | `0d1fd3b43` | Preference ciphertext registration supports the "JSON map" shape and registers image/video Keys; `BackupPrefs.encryptedKeys` becomes the single registry, with `PlainData` and `ENCRYPTED_FILES` derived from it; tests now check that "every key written to preferences with cipher is registered" and that the two backup xml files match; removed the web_fetch registration that had no writer. The system backup xml is not generated from the registry; only a verification test was added |
| BUG-2, ARCH-11, CLEAN-8 | `a4c1e0d2c` | Guard codes consolidated into the `GuardCode` enum (wire values unchanged), with exhaustive matching in `StopRules.guard`; `same_state` and `state_cycle` now get the message "repeatedly returning to the same few screens"; `repeating_action` and its surroundings (including the always-empty `beforeAction` and stop-on-guard-reminder) were removed; the three State names used for interjection coordination were consolidated into constants |
| CLEAN-3 | `a4c1e0d2c` | The entire task-level Token budget chain was removed; `TaskStarted.tokenBudget` is kept to read old records, and the proactive capability's daily budget is unchanged |
| PATCH-1 | `a4c1e0d2c` | Numeric keypad is recognized by structure only; see "Behavior changes" below |
| PATCH-2 | `a4c1e0d2c` | Replay is now determined by `RunSpec.replay`; when an eval forces the web channel it is turned off via `EvalHooks.skipReplay`; 7 eval questions that only said "use the web" in the goal were given `channel` |
| PATCH-11 | `33a8e1887`, `9ffad9b93` | Three places now go through `DeviceProfiles`; guarded by `RepoRulesTest.vendorBuildFieldsOnlyReadThroughDeviceProfiles`; device profile is pre-read in the background at startup |
| PATCH-12 | `ddc483130` | `core/run/ChannelPairing.kt`; also removed unused imports from four channel Runtimes |
| CLEAN-4 | `5ee2db017` | `ShellTransport` was removed entirely; the engine was consolidated to the one path actually in use |
| CLEAN-6 | `43b43b39d`, `a4c1e0d2c`, `9f5c17a69` | `ComponentLib.kt` untouched (pending) |
| CLEAN-7, ARCH-33 | `f0c77909a`, `9ffad9b93` | `persona` untouched (pending); animation disabling keeps only the "restore" side |
| CLEAN-9 | `c34b3ab83` | |
| CLEAN-10 | `251f2cd0a` | `voice-input.md` synced to the current state |
| CLEAN-11 | `f1ea06113` | |
| CLEAN-12 | `9f5c17a69` | |
| CLEAN-13 | `43b43b39d`, `064160edf`, `5e2e07b0b` | Not deleted: `MemoryRuntime.wipeAll` (used by the eval runner), `ToolDispatcher.execute`'s `pass` (a credential only the execution entry point can call), `MiniAppIndex.render`'s `bound` (requires changing ContextBuilder too), `CallAudioPreflight` (pending) |
| CLEAN-14 | `064160edf` | Deleted 29 keys (23 from the list plus 6 that became dead after code deletion) and 39 empty files |
| CLEAN-15 | Last commit | lint baseline 379 items → 333 items |
| CLEAN-16 | `ea1aa5383` | GitHub noreply address kept |
| CLEAN-18 (dead references, plugin examples, attribution) | `ea1aa5383` | The fate of one-off docs and plans is untouched (pending); comments under calls/ with upstream version numbers are porting provenance and are kept |
| CLEAN-19 | `ea1aa5383` | 14 moved to `openspec/changes/archive/2026-12-14-*`; `feat-screen-map` stays in place |
| PATCH-13 | `153d0d920` | The client recognizes only two sets — terminal states and needs-human — and treats the rest as in progress; `RemoteCliContractTest` pins the full `RemoteStatus` set and checks CLI and Feishu; the CLI's api_version check was consolidated into `speaks_api`, and `pyproject.toml` reads its version from `mika_cli.VERSION` |
| PATCH-14 | `2018d878a`, `ee14c5e13` | `build_catalog.py --check` added to CI; `build_logos.py --check` needs network access to fetch unpkg, so it was not added to CI |
| ARCH-26 | `f47bf35b2` | The HTTP client goes through `mcpHandshake`, with the version constant in `McpProtocol.kt`; phone tools moved into `core/remote` (`DeviceTools` etc., `RemoteTool`, `RemoteToolError`); remote goes through the `ProtocolEndpoint` interface, guarded by `PackageDependencyTest.remoteDoesNotKnowMcp` |
| ARCH-31 | `6984eb60e` | Unread fields in the export contract were removed; format→backend is now a single table in `ExportProcessor`; `ExportWarning.Code` is an enum, and `ExportLabels.line/time` are shared in core |
| ARCH-9 | `f339b09a7` | `RunRecordStore`, held as one instance by MikaApp; the static `dirStates` became an instance field |
| ARCH-13 | `ce1ae6c3f` | `media/ChatMedia`, `chat/ChatAssembly`, `StartupChores` (list form; each item still launches separately) |
| CLEAN-22 | `50b7c66aa`, `efb32047d` | Device info goes through `DeviceIdentity` / `DeviceProfiles.identity`; finding a task by conversation now uses `TaskCenterState.run`; three pocket Java files converted to Kotlin; download file names keep only `WebDownloads.cleanName`; `SystemPackages.SYSTEM_UI`. Merging `ON_PHONE_NOTE` touches external copy, so it was not done |
| PATCH-17 | `e4636e499` | Wrap-up now waits on the run flow (the criterion is still `hasActiveRuns`); `AutomaticUpdates`' downloader has no state flow, so polling is kept |
| ARCH-29 | `1c6fbdf3d` | Copy moved into cap, main screen opened by component name, accessibility event subscription dispatch, sandbox no longer recognizes the chat type; guarded by `PackageDependencyTest.appCapabilitiesDoNotKnowFeatures` |
| ARCH-32 | `525c535a1` | `core/model/Pcm16.kt`: WAV header, decoding, volume (scale as a parameter); resampling and sentence-splitting algorithms differ, so they were only moved to one place, not merged |
| CLEAN-20 | `dccfb881a` | All `Log.w/e` replaced with `MikaLog`, guarded by `diag/LogRuleTest` |

### Behavior changes (maintainer should know)

- **PATCH-1 numeric keypad**: the exemption condition is "a full ten-key keypad + a number being edited above it + not on a payment page + no other irreversible control on screen". "A number being edited" includes not only focused or editable input fields but also "a self-drawn box showing digits", because in the real-device data for the original PR #256 the price field was neither editable nor focused. To tighten it, delete `name.any(isDigit)` in `NumericKeypadEditing.editingNumber`.
- **PATCH-2 replay**: when a real user says "use the web...", it now also matches learned routes first.
- **BUG-2 new copy**: `task_fail_guard_circling` "repeatedly returning to the same few screens with no new progress", available in 13 languages; `GuardWhy.Other` and its copy were removed.

- **Download file names** (CLEAN-22): the browser download name limit changed from 100 to 80 characters and invisible characters are removed; `:*?"<>|` in Agent download names are replaced with underscores.
- **WAV decoding** (ARCH-32): corrupt files with extremely large chunk lengths now return null instead of throwing an out-of-bounds exception.
- **Startup cleanup** (ARCH-13): cleanup that used to launch in the later part of onCreate now launches together with the first block, so it starts a bit earlier.

### Newly discovered during the work (not acted on)

- `ActionOutcome.before` (and the same-named fields on `Refused`, `Ran`, `Cancelled`, the `before` parameter of `Refusals.content`, and the checks on it in `BatchRunner` and `AgentLoop`) is always empty after removing `beforeAction`; `ActionExecutor.aimed` still has `val before = emptyList<GuardVerdict>()`.
- No production code passes true for the `autonomous` parameter of `ConfirmDecision`, `ActionExecutor`, or `AgentLoop`.
- Only tests still use: `ProactiveBudget.limitOf`, `RealtimeSelectionController.callFollows`, `WebLogin.logout(host)` (only androidTest remains).
- Production only uses defaults for: `TaskTools(sandboxBudgetMs)`, `limits` in `DeviceWorkspaceImports` / `AndroidDeviceFiles`, `workspaceMax` in `AndroidSandbox`, and `scope` in `VoiceCatalogStore.markVerification` (affects the on-disk format).
- The restore side of `AnimationHold` and `releaseAnimations` are only useful for phones that had animations disabled in the previous version; they can be deleted after one version.
- `feature_flags.xml` and `web_search.xml` contain Keystore ciphertext but are not excluded from system backup, so undecryptable ciphertext is carried along in cloud backups and device migration; these two files also contain ordinary settings, so they cannot be excluded as a whole.
- `volc_credentials_v1` in `CallSettings` only has a path for reading old data; its backup registration was kept per CLEAN-23.
- `licenses_note_calls` on the About page (13 languages) still says "real-time voice via Volcano Engine"; it is UI text and was not changed this round.
- `persona` / `setPersona` in `app/.../chat/ConversationStore.kt` are noted as "no longer used" in `docs/dev/persona.md`; not verified.
- "Web tasks do not enter experience replay" at `docs/dev/roadmap.md:58` no longer matches the state after PATCH-2.

- Other cases of "has state but polls" include `while (otherRunHasDisplay) delay(...)` in `task/RunPhoneStage.kt` and `taskBusy()` in `selfcheck/AndroidSelfCheck.kt`.
- There are also separate file-name sanitizers: `cap/sandbox/Attachments.safeName` and `channel/ChannelImages.safeName`.
- The allowlist filtering in `AndroidSandbox.workspaceEnv`, `NotificationData`, and `ScreenAccessibility` obtains business objects via `(applicationContext as MikaApp)`; package-level rules cannot catch this, so it must be changed to injection at the assembly layer.
- The third resampler in `CallRecorder` and `TtsModel.finalizeStreamingWavHeader`'s own chunk-finding loop were not merged into `Pcm16` (different algorithms or stop conditions).
- The gateway console also uses `statusClass` on conversation turns; turn states (succeeded, unverified) are not in the mapping, so they never get a color.
- `answer` and `screens` in `ExportLabels` have no readers; deleting them requires also removing strings in 13 languages.
- The model-name composition in `cap/phonedata/DeviceData.kt` is inconsistent with `DeviceIdentity.modelName`; it is tool output, so it was not changed.

### Real-device regression (2026-12-15, Honor Android 14, Claire Dev)

- Selected 34 real-device test classes related to these three batches of changes (tasks, mute, confirmation, takeover, reports and timeline, export, switches, self-check, accessibility, sandbox, read-aloud, chat page, small window, browser, backup dialog, pairing page, channel image receiving); 12 of 187 failed; running the same groups on `70e20870f` before the changes, the same 12 failed for the same reasons, all pre-existing: `TaskServiceTest`'s `scheduledPartialOutcomeKeepsOneShotPlan`, `stopLeavesASummaryAsTheAnswer`, `CancelLeakDeviceTest.quickCancelLeavesNoDisplay`, `TakeoverTest.handOverMovesToMainAndBack`, three in `TaskReportScreenTest`, `RunTimelineDeviceTest.opensFromTaskCard`, four in `ChatScreenDeviceTest`.
- Manually ran a real task: cold start, phone assistant handover, opening Settings on the secondary screen, stopping to ask a question, stopping, and the run progress page all worked normally.
- UX issue observed (not changed this round): when a task is at "waiting for your answer", a message sent from the dialog is dispatched by the front desk as a new task, while the original task remains waiting for an answer.

### Not done yet

The third and fourth batches (Section 6) and the pending items in Section 7 have not been touched.

## 1. Overall assessment

The foundation is cleaner than the volume of 2,300+ commits suggests; the following areas need no investment:

- The single execution entry point holds: `ActionPass()` is constructed only at `C/action/ActionExecutor.kt:69` across the repository.
- The core (agent, run, tool, action, safety, etc.) has no hardcoded brand names, package names, or model names; the only place that branches on a tool name is `C/eval/RunFacts.kt:86`.
- The conversation protocol adapters (`OpenAiCompatModel`, `AnthropicModel`, `GeminiModel`, `ResponsesModel`) have no special cases written against model names or provider names; all differences go through `Capabilities`, `ListedModel`, and presets.
- The remote side is well consolidated: LAN, USB, and relay all enter the same `RemoteEndpoints.handle`, and HTTP and MCP share `RemoteTaskService` and `PhoneTools`.
- Speech recognition and read-aloud both go through `VoiceAdapterRegistry`, with no copy-paste among the various adapters; WebSocket appears in only 3 places.
- The user browser reuses `WebTab`, `WebSites`, and `PageScript` from `cap/web`, with no duplicate WebView wrappers.
- Screen reading and phone actions contain no special cases for individual app package names.
- Atomic writes have been unified in `C/workspace/AtomicFiles.kt`.
- Of 5058 string keys, only 23 are unused; drawable, assets, and xml have no orphans; production code has 0 TODO, FIXME, or commented-out code blocks; all 35 dependencies have imports.
- There are no real keys; `*.jks`, `local.properties`, `.env`, and the root `build/` are all untracked.
- Built-in knowledge (apps, sites) has no brand-specific content or hardcoded coordinates.

The debt is concentrated in three categories:

1. **Dual paths left unfinished after major changes**: the provider table layered over old registrations, legacy voice config running in parallel with the voice catalog, the single-task model running in parallel with parallel tasks, and two generations of channel implementations.
2. **Logic and tests left behind after features were retired**: management operations for active learning, wrap-up checks, task token budgets, channel selection, and hardcoded switches.
3. **Word lists and special cases stacked up by language or individual case**: irreversibility checks, memory intents, sensitive words, notification splitting, settings page text, and guessing capabilities by model name.

## 2. Defects that are wrong right now (BUG)

These two are not cleanup items; they are recommended to be fixed first.

### BUG-1 Image and video service keys cannot be decrypted after backup and device change

- **Location**: `A/backup/BackupPrefs.kt:42-80`; `A/settings/MediaServiceKeys.kt:15-39`; `A/settings/ImageModelSettings.kt:174`; `A/settings/VideoSettings.kt:129`.
- **Evidence** (verified): `image_service_keys` and `video_service_keys` are stored in `feature_flags.xml`, with values that are JSON of "service id → Keystore ciphertext". In `BackupPrefs.encryptedKeys`, `feature_flags.xml` only registers two voice keys, so these two items go into the backup package as ciphertext unchanged and cannot be decrypted after a device change. `BackupAliasRegistryTest` only checks whether aliases are registered; the alias `mika-provider-keys` used by these two items is already registered because of provider-keys.json, so the test passes anyway.
- **Root cause**: encrypted prefs keys rely on manual registration, and the test only checks aliases, not keys.
- **Fix**: have each store declare for itself "which prefs key is ciphertext and in what shape (whole value, or each value in a JSON map)", and have backup aggregate from those declarations; change the test to check that "every key written to prefs with cipher is registered". The existing registration only supports whole values (`Exact`, `Prefix`), so a "JSON map" shape needs to be added.
- **Same cause**: `web_fetch.xml` / `mika-web-fetch-key` at `BackupPrefs.kt:51-53` no longer has any writer in the main code and is a stale registration; delete it as well. This and ARCH-10 are two halves of the same thing and can be done together.
- **Risk**: medium; it changes the result after restore (in the correcting direction). **Confidence**: high.

### BUG-2 Two guard stop reasons fall into "Other" with no corresponding text

- **Location**: `C/agent/StopRules.kt:48-58`; `C/safety/guard/OperationGuards.kt:203,211`.
- **Evidence** (verified): the guards actually emit `no_progress`, `same_state`, `state_cycle`, `no_new_state`, `read_loop`, `too_many_failures`, and `sandbox_loop`. The `when` in `StopRules.guard` has no `same_state` or `state_cycle` branch (nor `no_new_state`), so they fall through to `GuardWhy.Other`.
- **Root cause**: guard codes are bare strings, with the emitting side and the mapping side each writing their own, see ARCH-11.
- **Fix**: along with ARCH-11, change guard codes to an enum with wire names, making the `when` an exhaustive match.
- **Risk**: small; it changes the text for these kinds of failures. **Confidence**: high.

## 3. Architecture and design (ARCH)

### ARCH-1 The provider table is not the single source: "which vendor is this address" has 6 sets of matching

- **Location**: `A/settings/ProviderPresets.kt:38`, `A/settings/ProviderKeySites.kt:10`, `C/model/VendorVideos.kt:44,105,172,222`, `A/voice/model/VoiceVendors.kt:232-282`, `C/model/ModelFacts.kt:36`, `A/settings/AllowanceRoute.kt:23`, `C/model/usage/DeepSeekPricing.kt:26`.
- **Evidence**:
  - The MiniMax host list has 4 entries in video (`VendorVideos.kt:105`) and 3 in voice (`VoiceVendors.kt:265`).
  - The URL for applying for a key exists in two copies with different contents: `Vendor.keyUrl` and `ProviderKeySites.byHost` (Bailian, Zhipu, Volcano, and Gemini all disagree), and `A/settings/ui/models/ModelsVendorForm.kt:128` reads both.
  - The DeepSeek `/v1` alias is special-cased only in `AllowanceRoute.kt:23`.
  - The check `host == "api.openai.com"` for "is this official OpenAI" is written separately in 5 places: `C/model/ResponsesModel.kt:155`, `A/settings/ProviderTypes.kt:139`, `C/model/OpenAiVideos.kt:49`, `C/model/OpenAiSpeechModel.kt:110,157`.
- **Root cause**: the provider table added in commit `7e2a24a35` is a "kinship layer" laid over several old registrations; the data never moved.
- **Fix**: have the provider table declare each vendor's official addresses once (including aliases and plan addresses), and have everything else get attributes through `Vendors.of(provider)` (keyUrl, balance, pricing, video, voice). Merge `ProviderKeySites` into the table. Consolidate "is this the vendor's official address" into one function.
- **Risk**: medium; no behavior change. **Confidence**: high.

### ARCH-2 There are two sources of truth for what a provider "can do"

- **Location**: `A/settings/ui/models/ModelsVendors.kt:78` (`keyAbilities`), `A/settings/Vendors.kt:47,53`, `A/settings/VideoSelection.kt:46`, `C/model/ArkSeedance.kt:32`, `C/model/VendorVideos.kt:44`.
- **Evidence**: the provider row text uses `v.abilities.filter(v::sharesKey)` and does not look at `imageFor(p)` or `VideoBackend.serves(baseUrl)`. The image page uses `Vendors.imageFor`, and the video page uses `VideoBackends.forBaseUrl`. Judging from the code, rows for plan addresses such as "Volcano Ark Coding Plan" and "Bailian Token Plan" will say "image · video", but neither page lists them. **Not verified on a real device.**
- **Fix**: add a `Vendors.abilitiesOf(provider)` and have the row text, image page, and video page all go through it. Keep the string ids in `Vendor.video` and the host list in core in one place.
- **Risk**: medium; it corrects one wrong piece of text. **Confidence**: medium.

### ARCH-3 — presets use the Chinese display name as the primary key

- **Location**: `A/settings/Vendors.kt:80-118`, `A/settings/AllowanceRoute.kt:24-28`, `A/settings/ui/models/ModelSetupUiState.kt:122`, `A/settings/ui/models/ModelsCopy.kt:211`.
- **Evidence**: `presets = listOf("Tongyi Qianwen", …)`, `when (label) { "SiliconFlow" -> … }`, `preset == "Cloudflare Workers AI"`. `ProviderPreset` has no id, so changing the display name breaks the association.
- **Fix**: give `ProviderPreset` a stable id, and have the table and all checks reference the id; label is only for display. First check what the "provider presets" rule in `RepoRulesTest` guards.
- **Risk**: small to medium. **Confidence**: high.

ARCH-1, 2, 3 and PATCH-4 are the same thing; suggest merging them into one task: the provider table becomes the single source for "who this is and what it can do".

### ARCH-4 Voice keeps two complete runtime paths: "legacy config / voice catalog"

- **Location**: 27 branches on `.migrated` (count verified). `A/MikaApp.kt:509-524`, `A/voice/VoiceInput.kt:55,103`, `A/task/TaskRun.kt:100,631`, `A/media/AndroidTranscribePort.kt:44`, `A/calls/CallVoiceOps.kt:22-166`, `A/calls/CallWorkRun.kt:96`, `A/voicecall/ui/VoiceCallController.kt:138-148,339`, `A/voice/ui/VoiceModelScreen.kt:61`, `A/voice/ui/SpeechModelScreen.kt:223`, `A/settings/ProviderServices.kt:207`, `A/settings/VoiceSettings.kt:22-48`.
- **Evidence**: `LegacyVoiceMigration` (added 11-22) migrates once at startup; if it fails, the old path is used forever. The entire old path is still present: `A/voice/SpeechChoice.kt` and `SpeechSettings` (334 lines), `VoiceChoice` and the old `readAloud` (`A/media/ReadAloud.kt:13`), `ProviderStore.ttsModel`, `CallVoiceProfiles` and its page, `VoiceModelContent`, and `LiveSpeechSetup`. In `VoiceSettingsState`, `choice.voice/speed` and `voice/speed` are each stored separately. There are two `TtsProtocol` enums with the same name (in the settings package and the voice.model package). The new path also borrows the old shape: the parameters of `CallRealtimeProvider.connect(profile, credentials…)` are ignored on the catalog path, and `CallVoiceOps.kt:177` directly passes an empty `CallVoiceProfile()`.
- **Fix**: treat the old storage only as migration input, and have runtime recognize only the catalog. Change migration failure to "catalog is empty, prompt to retry", then delete the old branches, old pages, and reads/writes of the old storage.
- **Risk**: medium to large. Only affects old installations where migration failed; normal user behavior is unchanged. **Confidence**: high on the current state, medium on whether it can be deleted cleanly in one go. **Needs maintainer decision** (see section 7).

### ARCH-5 The four channels are split into two generations of implementation

- **Location**:
  - Archive: `A/wechat/WechatStore.kt:81-126`, `A/telegram/TelegramStore.kt:87-132` versus `A/discord/DiscordStore.kt:107-123`, `A/slack/SlackStore.kt:116-132`.
  - Images: `A/telegram/TelegramImageFiles.kt:61-184`, `A/wechat/WechatImageFiles.kt:58-129` versus `A/channel/ChannelImages.kt:69` (`StoredRemoteImages`); `A/discord/DiscordImageFiles.kt` versus `A/slack/SlackImageFiles.kt` (only about 20 lines differ after renaming).
  - Sending and receiving: `A/discord/DiscordChannel.kt:54-99,139-167` versus `A/slack/SlackChannel.kt:58-100,164-193`.
- **Evidence**: WeChat and Telegram's `setEnabled` / `setUnlockAllowed` / `canUnlock` / `writeAtomic` are almost line-for-line identical; Discord and Slack use another style and are copies of each other. Each of the four stores has its own `MAX_ACKNOWLEDGED_MESSAGES = 512` and pending / acknowledged ledger. The four stages "unsupported → text only → with image → image receive failed" are written once in each of the four.
- **Fix**: extract `ChannelJournal` (pending + acknowledged + dedup) and `ChannelUnlockGrant` for all four to share; migrate WeChat and Telegram image persistence to `StoredRemoteImages`; consolidate "one normalized message → `PendingChannelMessage`" into `ChannelInbox`, with channels only mapping protocol to normalized messages; extract `send` into a shared skeleton with two hooks, `sendText` / `sendImage`. Estimated deletion of 600–800 lines.
- **Constraint**: the archive file format remains compatible.
- **Risk**: medium. **Confidence**: high.

### ARCH-6 Channel settings pages put the binding flow state machine inside Composables, one copy for each of three channels

- **Location**: `A/discord/ui/DiscordSettings.kt` (527 lines), `A/slack/ui/SlackSettings.kt` (574 lines), `A/telegram/ui/TelegramSettings.kt` (523 lines).
- **Evidence**: after renaming, the diff between Discord and Slack is only 189 lines. Verify token → generate pairing code → `awaitPairing` → toggle / test message / unbind is all `remember` plus `scope.launch` inside the page.
- **Fix**: extract a `ChannelBindingController` (pure logic) plus a shared "bound" section, with no change to the page appearance.
- **Risk**: medium; no UI change. **Confidence**: high.

### ARCH-7 There are four ways to obtain dependencies, and same-named `get(context)` methods have inconsistent instance semantics

- **Location**: `A/MikaApp.kt:85-91` (the class comment says "the rest of the code gets them via constructor parameters"), `A/chat/ConversationStore.kt:1068`, `A/settings/FeatureFlags.kt:418`, `A/voice/SpeechChoice.kt:330`, `A/settings/VideoSettings.kt:131`, `A/settings/ImageModelSettings.kt:176`, `A/settings/NetProxyStore.kt:81`, `A/settings/ProviderStore.kt:255`.
- **Evidence**:
  - Owner interface: ProviderStore, SandboxState, VoiceSettings.
  - Static `instance`: NetProxyStore, DecisionSettings, EnvVarStore, MiniApps.
  - A new copy every time: FeatureFlags, SpeechSettings, VideoSettings, ImageModelSettings, DeviceImportStore. The last three settings classes contain a `MutableStateFlow` internally, and the comment at `MikaApp.kt:249` already notes that "two instances cannot see each other's set".
  - Direct casts: `as MikaApp` appears 137 times across the app; `ConversationStore.shared()` appears 38 times, coexisting with `app.conversations` in 14 places.
  - MikaApp itself also takes detours: `:118` uses `PhoneServices.of(this)`, and `:521` uses `ProviderStore.get(this)`.
- **Fix**: establish one rule. Anything with in-memory state is held as a single instance by MikaApp, and `get()` only looks it up; only pure prefs read/write classes may be created on the fly. Start by cleaning up the "new every time and has a StateFlow" category.
- **Same cause**: ARCH-8 and ARCH-9 are two concrete instances under the same rule.
- **Risk**: medium; no external behavior touched. **Confidence**: high.

### ARCH-8 The scheduled plan store is the only ledger not held by MikaApp

- **Location**: `A/task/TriggerRuntime.kt:44-45,205-212,276-277`; `A/task/FileTriggerStore.kt:23-123`.
- **Evidence**: `store(context)` creates a new `FileTriggerStore` on every call (re-reading two files and computing sha256), relying on `object`-level `@Synchronized` and a static `recovered` flag to hold it together. `runStore` / `outbox` / `followUpQueue` are each a single instance in MikaApp (`MikaApp.kt:268` notes that "the same file cannot have two instances"). `TriggerDefinition` is split into a main file plus a `.conditions` sidecar, reconciled with a hash and `previous`; adding one field requires changes in four places, and there are now 14 fields.
- **Fix**: have MikaApp hold one store and one engine. Merging the sidecar back into a single file is the second step (requires a one-time migration).
- **Unverified**: the sidecar was kept so that "old versions can read the main file"; whether there are still scenarios of restoring a backup to an old version.
- **Risk**: medium; the second step changes the on-disk format. **Confidence**: high on the instance issue, medium on whether the sidecar can be merged.

### ARCH-9 Two `RunStore` classes share a name, and the run record one is created everywhere

- **Location**: `A/record/RunStore.kt:44` (run record) and `C/run/RunStore` (run ledger, `MikaApp.kt:269`); `RunStore(context)` appears 13 times in total: `MikaApp.kt:171,294`, `A/ui/MainActivity.kt:965,972,981`, `A/task/RunPrepStages.kt:75`, `A/task/RunToolStage.kt:230`, `A/capsule/CapsuleController.kt:169`, etc.
- **Evidence**: a static `dirStates` table in the companion lets multiple instances share state; in MikaApp the two classes can only be distinguished by fully qualified name.
- **Fix**: rename the record one (e.g. `RunRecordStore`), and have MikaApp hold a single instance.
- **Risk**: small. **Confidence**: high.

### ARCH-10 Backup and migration lists are maintained by hand in five scattered places

- **Location**: `A/backup/BackupEngine.kt:145-165` (`ENCRYPTED_FILES`), `A/backup/BackupPrefs.kt:42`, `A/backup/PlainData.kt:25-41`, `app/src/main/res/xml/data_extraction_rules.xml` (the cloud backup and device migration sections have identical content), `backup_rules.xml`.
- **Evidence**: plain files rely on traversing filesDir, so a new store won't be missed; but each new encrypted or plaintext-migrated store requires changing 3 to 5 places in sync, and the two xml files have no test checking them.
- **Fix**: a single store registry table (path, alias, whether secret, whether included in system backup), with the code's tables derived from it, plus a test that checks the xml. Do together with BUG-1.
- **Same cause**: `docs/dev/architecture.md` §24 says "replay without the personal assistant", but `excludedDirs` has no such entry; the doc is out of date.
- **Risk**: medium, does not touch external behavior. **Confidence**: high.

### ARCH-11 Guard codes and run state names are bare strings, and the mapping has already drifted

- **Location**: `C/agent/StopRules.kt:49-57`, `C/agent/StuckAdvice.kt:26`, `C/action/ActionExecutor.kt:282,290`, `C/safety/guard/OperationGuards.kt:156-292`, `C/cap/sandbox/SandboxGuard.kt:64`, `A/task/ui/RunTimelineViewModel.kt:344-346`, `A/task/TaskRun.kt:493-495`.
- **Evidence**: see BUG-2. In addition, `RunEvent.State` has 25 names, all literals, and `TaskRun` relies on three strings such as `e.name == "reply_interrupted"` to drive interjection coordination.
- **Fix**: change guard codes to an enum with wire names, and use it for `GuardVerdict.code`; collect the State names used as control flow into constants or subtypes. Wire values stay unchanged.
- **Risk**: medium. **Confidence**: high.

### ARCH-12 The single-task-era "shown task" model coexists with per-conversation task lookup

- **Location**: `A/task/TaskCenterState.kt:70-145`, `A/task/TaskRunState.kt:20-45,97`, `A/chat/ui/ChatActions.kt:20-45`, `A/MikaApp.kt:580-603,616`.
- **Evidence**: 14 `Mirrored` flows plus `shownLock` copy each Run's state into a global copy again. In the global copy, `state` / `takeoverStage` / `sharedFiles` / `audios` / `photos` / `videos` / `miniapps` / `endedRunId` / `activities` / `steers` / `shownTask` are each read in only one place, where MikaApp assembles ChatViewModel, and `frames` / `pipInput` / `pipSoundOn` are read only by MainActivity. The same ChatViewModel also receives the per-conversation entry points `runState` / `runStage` / `runActivities`. Mutable flows such as `_runs` / `_state` in `TaskCenterState` are public.
- **Fix**: in two steps. Step one is CLEAN-9 (remove no-argument actions, small). Step two makes ChatViewModel derive only from `runs` for the conversation on screen, removing the mirroring and `shownLock`.
- **Risk**: step two is large, schedule separately. **Confidence**: medium.

### ARCH-13 Besides being a container, MikaApp also holds business logic and wiring

- **Location**: `A/MikaApp.kt:486-557` (workspace audio, video playback, read-aloud, cover); `:565-724` (ChatViewModel with about 60 parameters and 160 lines of wiring, including the front desk brain and title logic); `:757-855` (about 15 startup cleanups, each launched once).
- **Fix**: move media playback into a class in chat or media; move chat wiring into a wiring function under `chat/`; collect startup cleanups into a single list. Pure move.
- **Risk**: small. **Confidence**: high.

### ARCH-14 AgentLoop does more than scheduling

- **Location**: `C/agent/AgentLoop.kt:594-665` (`handleAnswer`), `:783-822` (`handleTool`).
- **Evidence**: the "have we nudged yet" state and its ordering — `emptyNudged` / `leakNudged` / `followUpNudged` / `resultReadNudged` / `languageNudged` / `gapsNudged` / `endQuestioned` / `changeWentThrough` / `paymentHandedOver` / `progressOnlyTurns>=3` — all live in the loop, and `TurnPolicy` only assembles the text. Two other English nudges are written directly in the loop (`:545`, `:644`) and do not go through `Feedback`.
- **Fix**: collect them into a chain of "gates before handing over the answer", each gate carrying its own one-shot state, with the loop only iterating; move the two inline nudges into `feedback/loop.md`.
- **Risk**: medium; order-sensitive, covered by the existing snapshot tests. **Confidence**: medium.

### ARCH-15 Leaked tool calls appearing as text have two implementations and two marker tables

- **Location**: `C/model/LeakedToolMarkup.kt` (called only from `OpenAiCompatModel.kt:377,470,492`) and `C/agent/LeakedToolCall.kt:12-18` (called from `AgentLoop.kt:621`).
- **Evidence**: the former restores or strips DeepSeek DSML and Qwen `<tool_call>`; the latter keeps a separate list of markers such as `<|python_tag|>` and `[TOOL_CALLS]` as a fallback. Only the compatibility interface goes through restoration.
- **Fix**: merge into a single "leaked format" table in the model layer (marker plus optional parser), handled uniformly by the adapter; if it cannot be restored, set a flag on `ModelReply` and have the loop only read the flag.
- **Risk**: medium. Other interfaces will also start restoring, which is a behavior enhancement and **touches external behavior**, so put it in the fourth batch. **Confidence**: medium.

### ARCH-16 User-facing copy has two localization mechanisms

- **Location**: `C/agent/StopSummary.kt:43-55,81-97,112-125,303 onward` (`StopPhrases`), versus `C/agent/FailureCode.kt` + `FailureTexts`; `C/agent/AgentLoop.kt:851,854`.
- **Evidence**: the architecture doc says "core does not choose the language for the UI", and failure copy is injected by the App. But `StopSummary` in core carries its own multilingual phrase table and `isZh` branches, and uses `rolePrompt.replace("Example:\nAlready stopped…")` to replace the example in the prompt by matching a Chinese literal (which silently breaks as soon as the prompt file changes). `VERIFYING_NOTE = "Verifying result"` and `UNCONFIRMED_NOTE = "Unconfirmed:"` are the same kind of thing.
- **Fix**: route the stop summary phrases through the same injection point as `FailureTexts`; make the example a `{{example}}` placeholder in the prompt. The copy stays unchanged.
- **Risk**: medium. **Confidence**: high.

### ARCH-17 The generic realtime voice interface keeps Volc naming, and the OpenAI dialect is stuffed into the same class

- **Location**: `A/calls/VolcRealtimeClient.kt` (869 lines, `openAi` appears 44 times); `CallVoiceProtocol` (`A/calls/CallVoiceProfiles.kt:18`) versus `RealtimeProtocol` (`A/voice/model/VoiceCatalog.kt:112`).
- **Evidence**: `VolcRealtimeEvent`, `VolcRealtimeCredentials`, and `VolcRealtimeException` are used as generic types by 23 files including cascade, voicecall, and briefing; there are two copies of the protocol enum.
- **Fix**: Rename the event, credentials, and exception to neutral names and merge them into a single protocol enum; split OpenAI's frame parsing and sending into a separate session implementation of the same interface.
- **Risk**: medium, pure refactor, lots of tests. **Confidence**: high.

### ARCH-18 "Voice task briefing" bypasses the unified realtime entry point

- **Location**: `A/calls/briefing/VoiceBriefingController.kt:93,279`, `A/calls/ui/CallVoiceBriefingHost.kt:43`, `A/calls/briefing/AndroidVoiceBriefingAudio.kt:58-90`, compared with `A/voicecall/VoiceCallAudio.kt:95-150`.
- **Evidence**: briefing calls `VolcRealtimeClient(endpoint).connect` directly and does not go through `CallRealtimeProvider` / `RealtimeSelectionController`, so it cannot use the standard engine (cascade) or the catalog's credential resolution. It also carries its own `AudioRecord`, focus, and AEC, a separate set from `VoiceCallAudio` (which goes through `PcmRecorder`).
- **Fix**: briefing takes `CallRealtimeSession` instead, and reuses `VoiceCallAudio` for audio.
- **Risk**: medium, touches the audio behavior of task briefing, needs on-device verification. **Confidence**: high for the current state.

### ARCH-19 The "realtime event → playback queue / transcript / tool" loop is written three times

- **Location**: `A/calls/CallPcmBridge.kt:140-260`, `A/voicecall/VoiceCallSession.kt:381-465`, `A/calls/briefing/VoiceBriefingController.kt:165-200`.
- **Evidence**: all three have an assistant text buffer with a cap, `queue.invalidate()` on interruption, and the `UserTranscript` final / currentTurn determination. "OpenAI's function_call may arrive before the transcript, hold for 3 seconds" exists only in `VoiceCallSession.kt:382-400,590`; the call side handles the same timing problem through different logic.
- **Fix**: Extract a shared turn state machine; the three places only hook up their own side effects (farewell, front desk gate, authorization); provider-specific timing waits like `HELD_CALL_MS` sink down to the session layer.
- **Risk**: medium. **Confidence**: medium.

### ARCH-20 There are three sets of video "submit → poll → fetch result"; image generation and video use two registration modes

- **Location**: `C/model/AsyncVideoModel.kt:27` (new base class, used by 5 vendors), `C/model/OpenAiVideos.kt:170-254`, `C/model/ArkSeedanceModel.kt` (around :230); `A/settings/ImageModelSettings.kt:24-52,109-123`, `C/model/VendorImages.kt:32-45`, `C/model/VideoBackend.kt:28`.
- **Evidence**: each of the three has its own `transient()`, `MAX_POLL_ERRORS = 5`, and polling loop. Video uses the `VideoBackend` registry in core; image generation maps the app's `ImageProtocol` enum one-to-one to core's `ImageDialect` enum, then has 4 `when(dialect)` sites, and the image generation capabilities of OpenAI / Gemini are additionally written separately in the app's `ImageModelSettings.capabilities()`.
- **Fix**: Add optional "cancel task" and "download requires auth" hooks to the base class, and migrate OpenAI and Ark onto it. Build image generation as an `ImageBackend` registry modeled on `VideoBackend`, and merge the two enums into one.
- **Risk**: medium, pure refactor. **Confidence**: high for polling, medium for the image generation registry.

### ARCH-21 Account login has three representations

- **Location**: `A/settings/ProviderConnections.kt:87`, `A/settings/ProviderTypes.kt:150`, `A/settings/ProviderServices.kt:330-335`, `A/settings/ui/models/ModelsAccounts.kt:62`, `A/settings/ui/models/ModelSetupSignInOps.kt:179`.
- **Evidence**: ChatGPT is `Kind.ChatGpt`, xAI is `Kind.Xai`, OpenRouter is `OpenAiCompat` plus `signIn="openrouter"`. `Kind` mixes protocol and login method together, and the whole app references these two Kinds in 56 places. `tokensFor` / `accountTokensFor` and `signOutAccount` / `signOutOpenRouter` each run as parallel pairs.
- **Fix**: Put an `auth` on `Provider` (ApiKey / some kind of account login), let `Kind` represent only the protocol, and collapse the predicates into `provider.isAccountLogin`.
- **Risk**: large, touches storage reads and writes. **Confidence**: medium. Put in the fourth batch.

### ARCH-22 Four HTTP error mappings share the same skeleton but diverge in the details

- **Location**: `C/model/ModelHttp.kt:31,125`, `C/model/AnthropicModel.kt:186`, `C/model/ResponsesModel.kt:249`.
- **Evidence**: Gemini's "context too long" has its own weaker check (`ModelHttp.kt:138`) instead of using the shared `saysContextTooLong`.
- **Fix**: Add per-protocol pre-hooks to the common skeleton, and route context-too-long uniformly through `saysContextTooLong`.
- **Same cause**: on the voice side, the provider error-code mapping in `A/voice/vendors/VendorTts.kt:123,146` and `VendorStt.kt:117,182` is duplicated; it can be consolidated into `VendorHttp` as one per-vendor mapping.
- **Risk**: small. **Confidence**: medium.

### ARCH-23 Seven single-file JSON stores are each written separately, with three different policies for broken files

- **Location**: `A/memory/EncryptedMemoryFile.kt`, `TaskMemoryFile.kt`, `FileProfileBackend.kt`; `A/proactive/TopicPoolFile.kt`, `ContactPoolFile.kt`, `DigestFile.kt`, `NoticeJournalFile.kt`; `A/knowledge/FileScreenMapStore.kt:26-29` (hand-writes tmp + `Files.move` instead of using `AtomicFiles`).
- **Evidence**: apart from the name, TopicPoolFile and ContactPoolFile differ only in the version number; the two memory files are identical line for line. Broken-file policies: memory saves aside based on an exception blacklist, proactive uses the `StoreCodec` whitelist, Digest deletes outright, and Profile does nothing and just throws. `EncryptedMemoryFile` now writes plaintext, so its name is outdated.
- **Fix**: Extract a `JsonFileStore<T>(file, cipher, serializer, version, onBroken)`, take the `StoreCodec` policy as the standard, and turn the seven places into declarations.
- **Risk**: medium, the broken-file behavior of memory / profile will be unified. **Confidence**: high.

### ARCH-24 One notification listener, two separately implemented ingestion paths

- **Location**: `A/proactive/NoticeListenerService.kt:46-50`, `A/proactive/NoticeMapper.kt:66-106`, `A/miniapp/NoticeFeedDispatcher.kt:100-108,258-279`.
- **Evidence**: the mini app data source pulls the title and body from extras itself, dedupes itself (`SEEN_MAX`), truncates itself, and recognizes "its own package" with `== packageName`; the proactive capability uses `NoticeMapper` + `NoticeFilter.sanitize` and recognizes itself with `startsWith("com.wangzan101.mika")` (variants like .dev get different verdicts on the two sides). Bind / unbind coordination is scattered across `ProactiveRuntime.kt:440-461`, `NoticeFeedListener`, and `ListenerReconnect`.
- **Fix**: the listener service does "sbn → sanitized NoticeRecord" once, and both consumers subscribe to the same copy; collapse "whether to stay connected" into a single decision.
- **Risk**: medium. The body the mini app receives will go through sanitization, **slightly touching external behavior**. **Confidence**: medium.

### ARCH-25 The read-only projection of phone conversations has two interfaces

- **Location**: `A/task/PhoneHistory.kt` (`/api/v1/history/conversations…`, used by the CLI desktop page) versus `A/chat/RemoteConversationReader.kt` + `C/remote/CompanionApi.kt` (`/api/v1/conversations`, `/running`, used by the relay web page).
- **Evidence**: the two each do their own paging, truncation, and field naming, and authorization goes its own way too: the former checks the "allow viewing history" switch, the latter only checks whether companion was injected. The comment at `C/remote/RemoteEndpoints.kt:35` says the relay "never local history", but the relay reads conversations precisely through companion. `CompanionApi.kt:102-126` also re-copies `RemoteTaskApi`'s `query` / `method` / `invalid` / Accept validation.
- **Fix**: keep both routes (the external protocol is unchanged), but merge the underlying reader and truncation rules into one; lift the HTTP helpers to a shared place; fix that comment.
- **Unverified**: whether the authorization difference between the two is intentional.
- **Risk**: medium. **Confidence**: medium.

### ARCH-26 There are two MCP client handshakes; `core/remote` and `core/mcp` depend on each other

- **Location**: `C/cap/mcp/McpHandshake.kt:25` versus `C/cap/mcp/HttpMcpClient.kt:181-330`; `PROTOCOL_VERSION = "2025-03-26"` is written once each in `HttpMcpClient.kt:165` and `StdioMcpClient.kt:111`. `C/remote/RemoteTaskApi.kt:28,39,93` depends on `mcp.PhoneTools` and `McpTaskTools.ToolError`; `C/mcp/McpTaskTools.kt` depends on `remote.RemoteTaskService`.
- **Fix**: `HttpMcpClient` also goes through `mcpHandshake(request, notify)`, and the protocol version constant moves to `McpProtocol.kt`. `PhoneTools`, `Tool`, and `ToolError` are protocol-agnostic, so move them into `remote`, leaving only the JSON-RPC adapter in `mcp`.
- **Risk**: small to medium. **Confidence**: medium-high.

### ARCH-27 Writing calendar events has two implementations with inconsistent semantics

- **Location**: `A/cap/phonedata/CalendarData.kt:75-126` (`save`); `A/cap/phone/a11y/CalendarBulkWriter.kt:19-78` (`insert`, called from `AndroidScreen.kt:319`).
- **Evidence**: both write "pick a writable calendar + assemble Events fields" again. For all-day events, one stores `utcMidnight` and the other stores `beginMs` directly. One falls back to invisible calendars when picking a calendar, the other only accepts visible ones.
- **Fix**: Extract a small calendar-writing module (calendar selection, all-day rules, default duration) shared by both sides. The cap directories don't reference each other, so it has to go in a common location.
- **Risk**: medium, after unification one of the paths will change behavior, **slightly touching external behavior** (in the corrective direction). **Confidence**: high.

### ARCH-28 Settings-page auto-tap: two Navigators each carry the same set of helper functions

- **Location**: `A/cap/phone/setup/DeveloperOptionsNavigator.kt:210-307`; `WirelessPairingNavigator.kt:156-277`.
- **Evidence**: Finding the settings package, `Resources?.strings`, `findOffSwitch`, `findRow`, `matchesHeading`, `matches`, `runAction`, the dialog id table, and `systemPromptPackages` / `consentPackages` are each written twice. The "Developer options" heading table exists in three copies (`DeveloperOptionsNavigator.kt:36`, `WirelessPairingNavigator.kt:35`, `DeveloperOptionsProfiles.kt:67`).
- **Fix**: Extract a `SettingsPageDriver` (find package, read resource strings, find row / switch, detect dialog, scroll); the two Navigators keep only their own flows; consolidate the label tables into one. Do together with PATCH-8.
- **Risk**: small. **Confidence**: high.

### ARCH-29 The capability layer depends back on the UI and other business domains

- **Location**: `A/cap/phone/setup/PairingNotifier.kt:18-19`, `PairingCoordinator.kt:16-17` (depend on `settings.ui.PhoneSetupCopy`, `ui.MainActivity`); `A/cap/phone/a11y/ScreenAccessibility.kt:15,107` (directly calls `calls.onCallerLabelEvent`); `A/cap/sandbox/SandboxUsage.kt:3-4`, `WorkspaceKey.kt:3` (depend on `chat.*`).
- **Evidence**: `PackageDependencyTest` only covers core; on the app side there is no constraint on cap's references to UI, calls, and chat.
- **Fix**: Move the copy object out of `settings/ui`; change the accessibility event to subscribe-and-dispatch, with calls registering itself.
- **Risk**: small. **Confidence**: high.

### ARCH-30 Touch and input channel fallback order is defined ad hoc in each place

- **Location**: `A/cap/phone/a11y/TouchInjector.kt:73-93`; `TextInput.kt:52-260`.
- **Evidence**: `touch` is accessibility gesture → assistant point-by-point injection (only when a rhythm is set) → `injectTap`. `drag` reverses the order when a rhythm is set (assistant first, then accessibility), and uses only accessibility when no rhythm is set. Text input has five channels, and the conditions for switching channels are scattered across the ifs in `typeField` / `typeAt` / `typeUnseen`.
- **Fix**: Turn "channel + whether switching is allowed only when it is certain nothing was sent" into an ordered policy table. Structural cleanup only, no behavior change.
- **Risk**: medium, easy to affect on-device behavior. **Confidence**: medium (the text input part was not read line by line).

### ARCH-31 A batch of unread abstractions in the export contract; duplication between the Markdown and HTML backends

- **Location**: `C/export/ExportContracts.kt:26-65`, `C/export/ExportBackend.kt:42-61`; `C/export/markdown/MarkdownExportBackend.kt:61-71,170`, `A/export/html/HtmlExportBackend.kt:191-199`.
- **Evidence**: The 11 `ExportCapability` values are declared by three backends, and nothing anywhere reads `descriptor.capabilities`. All three call sites of `ExportPresentation` (theme / pageSize / imageQuality) pass defaults, and the backends don't read them. `presentationKeys`, `maxBlocksPerVolume`, `nameKey`, `defaultKind`, and `includeSystemPrompt` exist only as declarations across the whole repo. The warning-code → copy `when` (5 string codes) and the time format are each copied once per backend.
- **Fix**: Delete the fields nobody reads, and reduce the Registry to a "format → backend" map; change `ExportWarning.code` to an enum, and put `ExportLabels.line(warning)` and the time format in core for shared use.
- **Risk**: small. **Confidence**: high.

### ARCH-32 PCM helpers are scattered

- **Location**: WAV header in 4 places (`A/voice/Pcm16.kt:55`, `C/model/TtsModel.kt:116`, `A/calls/CallRecorder.kt:276`, `A/cap/phone/shell/ShellSystemAudio.kt:111`); WAV decoding in 2 places (`Wav.decode`, `Pcm16.parseWav`); RMS in 4 places with different full scales (`Pcm16.kt:47` divides by 32768, `PcmRecorder.kt:104` divides by 8000, `VoiceCallSession.kt:551,558`); resampling in 2 places (`Pcm16.resample`, `A/calls/OpenAiCallProtocol.kt:163`); sentence splitting in 2 places (`A/media/ReadAloud.kt:81`, `A/calls/cascade/SentenceSplitter.kt`).
- **Fix**: Consolidate into `Pcm16` (can be moved down to core). Leave the volume scales ununified for now; unifying them would change how the waveform looks.
- **Risk**: small. **Confidence**: high.

### ARCH-33 `FeatureFlags` doesn't live up to its name

- **Location**: `A/settings/FeatureFlags.kt:125-129,138-304`.
- **Evidence**: The same `callbackFlow { OnSharedPreferenceChangeListener… }` block is written 9 times, even though the `booleanChanges` helper already exists. `setAppPaceOverrides` hand-builds JSON while reading uses kotlinx. The class mixes in theme, skin, logo, and capsule position; the `feature_flags` prefs file is also shared by VoiceSettings, SpeechSettings, ImageModelSettings, and VideoSettings.
- **Fix**: Extract a generic `changes(keys, read)`; split appearance and capsule into their own classes, keeping the prefs file name unchanged. Do together with CLEAN-7.
- **Risk**: small. **Confidence**: high.

### ARCH-34 `assistant/` and `assist/` are the same feature split into two packages

- **Location**: `A/assist/` (4 system components, 87 lines); `A/assistant/` (conversation, panel, role).
- **Evidence**: Both packages belong to the "default digital assistant" and have nothing to do with the retired personal assistant.
- **Fix**: Can be left alone. If merging, merge into one package and keep the component class names from `assist/`. Low priority.
- **Risk**: small. **Confidence**: high.

## 4. Code cleanup (CLEAN)

### CLEAN-1 The whole set of management operations left behind in proactive learning after the UI was removed

- **Location**:
  - `A/proactive/LearnTopicOps.kt:21`（`deleteTopic`）、`:50`（`mergeTopic`）、`:129`（`deleteSensitive`）、`:132`（`clearApp`）、`:135`（`deleteContact`）、`:148-158`（`setContactRelation`、`allowDeletedTopics`、`allowDeletedContacts`）
  - `A/proactive/LearnDigestOps.kt:126`（`deleteNote`）、`:189`（`digestToday`）、`:198`（`deleteDay`）、`:282,294`（`digestWeek`、`digestMonth`）、`:307`（`deleteSpan`）
  - `A/proactive/LearnJournalOps.kt:127`（`rawFor`）
  - `A/proactive/LearnRunner.kt:120-144` (seven StateFlows: `digestDays` / `Weeks` / `Months` / `Removed` / `RemovedDays` / `topicsBlocked` / `digestNotes`)
  - `C/proactive/TopicPool.kt:363` (`mergeCandidates`), `ContactIdStrategy.Key` in `C/proactive/ContactIdentity.kt`
- **Evidence**: No callers in main; only `LearnRunnerTest.kt` (3384 lines, roughly 80–130 references) uses them. The "What Claire knows" page was retired in `29109aac4`, and architecture doc §21 states that topics, contacts, and digests are not in the UI.
- **Same cause**: `sensitive = { false }` at `A/proactive/ProactiveRuntime.kt:133` and `digest = { true }` at `:136` are hardcoded, so the entire `allowSensitive` / `includeSensitive` / `PURGE_SENSITIVE` branch is never reached.
- **Fix**: Delete the operations with no callers and their tests; drop the parameter from the sensitive switch and hardcode it as "not done".
- **Unverified**: After deletion, which marks in `purge` / `LearnPurges` still have a real source.
- **Risk**: Medium (large volume), no behavior change. **Confidence**: High. **Needs maintainer confirmation that this UI will not be brought back**.

### CLEAN-2 The entire final-check path is unreachable in the product

- **Location**: `C/safety/verify/Verifier.kt` (317 lines), `C/agent/AnswerReview.kt:59-85`, `C/agent/AgentLoopFinish.kt:105-119`, `TurnPolicy.unconfirmed`, `core/src/main/resources/prompts/roles/verifier.md`, `RunEvent.Verifier` / `AnswerCheck` / `Unconfirmed`.
- **Evidence** (re-verified): `A/task/RunAgentStage.kt:113` and `A/task/RunToolStage.kt:127` both hardcode `reviewFinalAnswer = false`; `Verifier(` is never constructed anywhere in main code; yet the default at `C/agent/AgentLoop.kt:177` is true, so tests by default take a path the product doesn't have.
- **Keep**: `Grounding.check` is still used by `C/eval/Checks.kt`; `EvidenceLedger` is still in use; the event types in old records must remain deserializable.
- **Fix**: Pick one of two. If it won't be turned back on, delete Verifier, the review branch, and the related reminders, keeping only `sourcesOnly` and Grounding; if it stays, change the core default to false.
- **Risk**: Medium — a lot gets deleted, but product behavior is unchanged. **Confidence**: High. **Needs the maintainer's decision**.

### CLEAN-3 The entire task-level token budget chain is unreachable in production

- **Location**: `C/run/RunContracts.kt:26`, `C/model/usage/RunUsageTally.kt:17,48`, `C/model/ModelError.kt:15`, `C/agent/StopRules.kt:42`, `C/agent/ModelCaller.kt:153,245`, `C/agent/AgentLoop.kt:271`, `C/model/usage/TokenBudgetLimits.kt`.
- **Evidence** (re-verified): Nothing in main code ever assigns a non-null value to `RunSpec.tokenBudget`; `docs/dev/ui.md:198` states "tasks have no budget". `proactiveDailyTokenBudget()` at `A/settings/FeatureFlags.kt:82` is a constant, and `FeatureFlagsTokenBudgetTest` only tests that constant.
- **Keep**: `TaskStarted.tokenBudget` is a field read from old records; the proactive capability's daily budget (`ProactiveBudget`) is still in use — don't delete it by mistake.
- **Fix**: Delete down to the point where `RunUsageTally` only tracks cost.
- **Risk**: Medium — touches the agent package, no behavior change. **Confidence**: High.

### CLEAN-4 The built-in phone assistant's channel selection is retired, but the branches remain

- **Location**: `A/cap/phone/setup/BuiltinShellManager.kt:81-89,134,235-242,429`; about 15 `ShellTransport.Shizuku` / `WirelessDebugging` branches and `selectTransport` (:282) in `C/device/shell/BuiltinShellEngine.kt:145-418`; `C/device/shell/BuiltinShell.kt:136-139`; `A/cap/phone/setup/BuiltinShellRecovery.kt:181`; `A/settings/Prerequisites.kt:47`.
- **Evidence**: In production `transport()` always returns `Auto` (comment: "no longer selectable in settings"); `selectTransport` is only called by tests; the `_transport` flow is always Auto; `KEY_TRANSPORT` is written but never read. The selection UI was removed in `954babb5d`.
- **Fix**: Remove the enum's selection semantics and leave the engine with only the Auto logic (Shizuku ready first → root → wireless debugging), along with the prefs key and the corresponding tests.
- **Risk**: Medium (many engine branches), no external behavior change. **Confidence**: High.

### CLEAN-5 "Unpair" has no production entry point

- **Location**: `C/device/shell/BuiltinShellEngine.kt:680` (`unpair`); `C/device/shell/BuiltinShell.kt:152`; `C/device/shell/RecoveryPermissions.kt:201` (`revokeAll`); `docs/dev/capabilities.md:79,96,107`.
- **Evidence**: `unpair` exists only as a definition in main code; `revokeAll` is only called by tests, and its call site was removed in `94a0e1cc8`. The docs still say "unpairing revokes the items already in effect".
- **Fix**: If it is confirmed to be an intentional retirement, delete the two methods, their tests, and the doc paragraph. If the entry point was lost, that's a functional regression — handle it separately, not in this round.
- **Risk**: Low. **Confidence**: High. **Needs maintainer confirmation**.

### CLEAN-6 Whole blocks in core that only tests use

| Location | Notes |
|---|---|
| `C/model/CircuitBreaker.kt` (about 145 lines) | Nobody fetches `CircuitBreaker.shared`; only `KeyPoolManagerTest:225-263` tests it (re-verified) |
| `C/model/KeyPoolManager.kt:207,217,229` | `hasAvailableKey`、`allKeys`、`activeKeyCount` |
| `C/learn/replay/RouteShare.kt` (115 lines), `RouteImport.kt` (85 lines) | Route export/import; there is no entry point on the app side, and the corresponding `strings_routes_share.xml` is already empty |
| `C/mcp/McpServer.kt:81` `class McpServer` | The comment calls it a "local transport stub"; only `McpServerTest` uses it |
| `C/mcp/McpTaskTools.kt:270-280` | Six aliases such as `DEFAULT_WAIT_S`, `newConversation` / `isConversation`, and the `(tasks, pollMs, device)` secondary constructor |
| `C/run/ChildRuns.kt:28` `MemoryChildRunStore` | A test double living in main; can be moved to testFixtures |
| `C/screen/map/ScreenNode.kt:54` `ScreenNodeCodec` | |
| `C/screen/uistate/Interfaces.kt:346` `actionAfter` | |
| `C/cap/sandbox/Sha256.kt` | The whole file is used only by `Sha256Test` |
| `C/agent/StopRules.kt:63` `userReason` | |
| `C/trigger/ExecutionWindow.kt:71` `isWithinExecutionWindow` | |
| `C/run/Outbox.kt:67` `pendingRecovery` | |
| `C/agent/ContextBuilder.kt:27` `clipKnowledge` | |
| `C/learn/knowledge/KnowledgeStore.kt:64` `packageFor` | |
| `C/miniapp/ComponentLib.kt` | Only used by tests to check skill examples; whether to keep it depends on whether it's intentional |

Before deleting, confirm each one isn't reserved for an upcoming feature. The whole `C/eval/` package (1278 lines) is not imported by main code, but the androidTest eval runner uses it — that's normal, leave it alone.

- **Risk**: Low. **Confidence**: High.

### CLEAN-7 Hardcoded switches and dead branches

11 functions in `A/settings/FeatureFlags.kt:51-99` are constants (re-verified):

| Switch | Value | Call sites and knock-on effects |
|---|---|---|
| `animationsOffInTasks()` | always false | `A/task/RunPhoneStage.kt:150` never executes; this also affects the "turn animations off" side of `A/task/AnimationHold.kt` (77 lines) and `TaskRecovery.holdAnimations` (`A/task/TaskRecovery.kt:211`). Keep the "restore" side for one more version, so phones whose animations were turned off by the previous version still get restored |
| `triggerRunMinutes()` | always null | The `withTimeout` branch at `A/task/TaskLaunchOps.kt:251-256` and the string `task_trigger_time_limit` are dead |
| `taskStepLimit()` | always null | `A/task/RunPrepStages.kt:215` |
| `keepScreenOn()` | always true | the else branch at `A/task/TaskRun.kt:791` |
| `muteTarget()` | always true | `A/task/PhoneRuntime.kt:286` |
| `pipOperate()` | always true | `A/ui/MainActivity.kt:789` |
| `parallelMax()`, `sandboxBudgetMinutes()`, `attachmentMaxMb()`, `workspaceMaxGb()`, `proactiveDailyTokenBudget()` | constants | move them to their respective modules as constants; `workspaceMaxGb()` is only used by `workspaceMaxBytes()` in the same file, so merge it in |

- **Same cause**:
  - `persona()` (`FeatureFlags.kt:222-227`): `setPersona` is only called by tests; nothing in production can turn it off. Only old installs that were manually turned off before will read false, so decide what to do with those users before deleting.
  - `SPEED_UPGRADES` v2 through v5 (`FeatureFlags.kt:375-383`) are fully covered by v6 (v6 sets all six items to true, and the pending upgrade is done in one fold), so keep only the v6 entry.
  - The settings described in `openspec/changes/feat-774-sandbox-budget-setting` and `feat-774-sandbox-storage-settings` are now hardcoded, so their content no longer matches reality.
  - `FeatureFlagsFixedDefaultsTest` and `FeatureFlagsTokenBudgetTest` pin these constants specifically; handle them at the same time.
- **Not dead switches**: the 6 `SpeedFlags` items are used by the evaluation runner for comparison; `deepLinks` is off by default and can only be enabled in debug builds, consistent with the "deep links deferred" decision.
- **Fix**: delete the accessors and dead branches.
- **Risk**: low. **Confidence**: high.

### CLEAN-8 The `repeating_action` guard has no emitter, but its surroundings are still there

- **Location**: `C/safety/guard/OperationGuards.kt:290,302-303` (`GuardScope.loop` / `loopWarnedAt`), `C/safety/guard/GuardRules.kt:35` (`repeatLadder`), `C/agent/StopRules.kt:51`, `C/agent/FailureCode.kt:99,184`, `core/src/main/resources/prompts/feedback/tools.md:42`, `A/task/TaskFailureCopy.kt:77`, `A/task/ui/RunTimelineViewModel.kt:344`.
- **Evidence** (re-verified): there is no `verdict("repeating_action"…)` anywhere in the repository. `repeatLadder` is only used by `GuardRulesTest`, and `loopWarnedAt` is never read or written. The architecture doc §3 still says that "repeating the same action" will be stopped.
- **Fix**: delete the whole chain and update the docs; if old run records contain this code, the translation on the detail page can be kept. If the emitter was deleted by mistake, that is a separate matter — check git log first to confirm. Do together with ARCH-11.
- **Risk**: low. **Confidence**: high.

### CLEAN-9 The ten no-argument methods of `TaskActions`

- **Location**: `A/chat/ui/ChatActions.kt:20-45`; the implementation at `A/MikaApp.kt:580-603`.
- **Evidence**: `cancel()` / `resume()` / `takeOver()` / `handBack()` / `finishedMyself()` / `skip()` / `answer()` / `approve()` / `approveForTask()` / `decline()` are abstract methods of the interface, and the `xxxIn(conversationId)` versions fall back to them by default. `A/chat/ui/ChatSendOps.kt:556-584` goes entirely through `xxxIn`, so the no-argument versions are left only in the interface's default fallbacks, the MikaApp implementation, and test fakes.
- **Fix**: make `xxxIn` abstract methods and delete the no-argument versions; update the test fakes accordingly. This is the first step of ARCH-12.
- **Risk**: low. **Confidence**: high.

### CLEAN-10 Leftovers from the voice pack "import from file / copy download URL" feature

- **Location**: `A/voice/ondevice/VoicePackInstaller.kt:67-80,111,172-199,221-309` (`ImportInput`, `ImportResult`, `import`, `importInto`, `isZip`, `downloadUrls`); `docs/dev/voice-input.md:104,113`.
- **Evidence**: the UI and `VoicePackOps` were deleted in `72ca48545`; now only `VoicePackInstallerTest` calls them.
- **Fix**: delete them along with the tests and the doc section; if `packFileName` is only used by import, delete it too.
- **Unverified**: the `AudioCapability(saveEnabled, askBeforeSave)` parameters in core are still there; whether constants are now passed needs to be confirmed.
- **Risk**: low. **Confidence**: high.

### CLEAN-11 On the image page, "services you added yourself" only has read and delete left

- **Location**: `A/settings/ImageModelSettings.kt:96`, `A/settings/ui/models/ImageModelScreen.kt:73,75`.
- **Evidence**: `ImageModelSettings.addService` has no callers in main code; only `ImageModelSettingsTest` and `MediaServiceScreenTest:90` use it. The video `addService` is still used by Kling (`VideoModelScreen.kt:193`), so do not delete it by mistake.
- **Fix**: delete `addService` and the corresponding tests; keep reading and deleting old data.
- **Risk**: low. **Confidence**: high.

### CLEAN-12 The `files/personal/` user notes path is dead

- **Location**: `A/task/RunPrepStages.kt:56-57`; `C/learn/knowledge/KnowledgeStore.kt:139`; `A/chat/PersonalHistoryImport.kt:23-32`.
- **Evidence**: every task start reads `files/personal/{apps,sites}`, but nothing in the repository writes them; `PersonalHistoryImport` also recursively deletes the whole `files/personal/` on every launch.
- **Fix**: delete `loadNotes` and the `userNotes` path in `KnowledgeStore`. `PersonalHistoryImport` itself is a migration added only on 12-11, so keep it.
- **Risk**: low. **Confidence**: high.

### CLEAN-13 Miscellaneous dead code

**Used by neither production nor tests:**

| Location | Declaration |
|---|---|
| `A/calls/ui/CallVoiceSetup.kt:294` | `callAudioSummary` |
| `A/calls/CallRuntime.kt:305` | `callVoiceFollows` |
| `A/voice/ui/VoiceSetup.kt:338` | `voiceServiceCount` |
| `A/ui/components/Rows.kt:583` | `PickRow` (only mentioned in the KDoc at `LiveSpeechSetup.kt:149`) |
| `A/memory/ui/MemoryScreen.kt:214` | `private SwitchRow` |
| `A/capsule/region/RegionRedaction.kt:112` | `mosaicBlock` (old rectangular mosaic, superseded by the stroke version) |
| `A/capsule/region/RegionGeometry.kt:24,53-54` | `intersects`、`contentW`、`contentH` |
| `A/capsule/region/RegionCaptureOverlay.kt:108` | `textPlace` |
| `A/assistant/AssistantRole.kt:28` | `shellReady` |
| `A/settings/ui/StatusCopy.kt:74` | `accessibilityValue` |
| `A/cap/phone/a11y/OverlayHost.kt:478` | `hiddenWhile` (still referenced by two KDocs) |
| `A/terminal/TerminalSession.kt:91` | `echoInput = false` |
| `C/action/Origin.kt:111` | `typealias Invoker = Origin` |
| `C/learn/skills/SkillFetch.kt:52` | `latestCommit` |
| `C/cap/discord/DiscordApi.kt:167` | `createDm` |

**Used only by tests (app):**

| Location | Declaration |
|---|---|
| `A/settings/ProviderRoleOps.kt:107` | `setMainFallback` (the comment says "keep the old method signature fully compatible"; 27 references in tests — change them to call the generic function) |
| `A/settings/ProviderModelFactory.kt:227` | `modelForConfig` |
| `A/settings/ProviderTypes.kt:163` | `MAX_MAIN_FALLBACKS` |
| `A/settings/ModelOptions.kt:28` | `canSee` |
| `A/capsule/region/RegionRedaction.kt:122,370` | `mosaicPixels`、`cropPixels` |
| `A/voice/model/LegacyVoiceMigration.kt:253` | `toLegacySelection` |
| `A/calls/RealtimeSelectionController.kt:123-127` | `isAudioVerified`、`markAudioVerified` |
| `A/voice/ui/VoiceCatalogViewModel.kt:181,214` | `updateEndpoint`、`probeAsync` |
| `A/task/ui/TaskReportScreen.kt:35` | `TaskReportEntries` |
| `A/chat/ui/ChatEvidence.kt:24` | `evidenceSource` |
| `A/memory/MemoryRuntime.kt:117` | `wipeAll` |
| `A/cap/phone/setup/ShizukuController.kt:223` | `stopHelperAsync` |
| `A/cap/sandbox/RootfsInstaller.kt:168` | `clearWorkspaces` |
| `A/cap/web/WebTabPool.kt:266` | `clearSiteData` (only used by androidTest) |

**Copy constants with no references:** `A/settings/ui/models/ModelsCopy.kt:62,63,66,326,363` (`KEY_SAVED`, `KEY_NONE`, `NEW_KEY_HINT`, `SPEECH_LABEL`, `IMAGE_LABEL`), `A/settings/ui/models/ModelSetupScreen.kt:683` (`KEY_HINT`), `A/capsule/CapsuleContent.kt:105` (`CapsuleCopy.TALK`), `A/capsule/ui/CapsuleSettingsScreen.kt:50-56` (`SUBTITLE`, `IDLE_OPACITY_DETAIL`, `CARD_SIZE_DETAIL`). The string keys referenced by these constants will also become unused once they are deleted; check them as well.

**Minor issues:**

- `A/settings/ui/models/ModelSetupForm.kt:107`：`if (!f.urlEditable) 0.dp else 0.dp`。
- Dangling KDoc (no declaration below it): `A/MikaApp.kt:412,444,451` (`:451` is the "long-term personal main conversation" left over from the personal assistant), `A/settings/ProviderServices.kt:225`.
- The "WeChat channel" comment at `A/MikaApp.kt:822` now corresponds to the generic `channels`.
- 6 occurrences of `@Suppress("UNUSED_PARAMETER")`: `A/settings/ProviderServices.kt:116,123` (`source`), `VoiceCallFeed.kt:62`, `Surfaces.kt:282` (`icon`), `MiniAppIndex.kt:36` (`bound`), `ToolDispatcher.kt:234`.
- `C/proactive/ContactIdentity.kt:12`: a field marked "no longer used" in a comment.
- The four channel runtimes still have unused imports left over from before the base class was extracted: `channelTaskGateway`, `startChannelService`, `MemoryOwnerIdentity`, and `MutableStateFlow` appear only on import lines in all four; the same goes for `ChannelNetworkWatch` in three and `kotlin.math.min` in two. Locations: `A/telegram/TelegramRuntime.kt:3-40`, `A/discord/DiscordRuntime.kt`, `A/slack/SlackRuntime.kt`, `A/wechat/WechatRuntime.kt`.
- All four set `remoteUnlock = true`, so this switch at `A/channel/RemoteChannels.kt:20,66` makes no distinction.
- `ERR_PERMISSIONS` around `A/plugin/PluginManifest.kt:71` is never produced anywhere; it is only matched at `A/plugin/ui/PluginsScreen.kt:248`.
- `A/cap/sandbox/SkillsSync.kt:62-63`: a migration line that clears the old `skills.sha256` marker.

**For the maintainer to decide:** `A/cap/phone/shell/CallAudioPreflight.kt:14` is a `@Keep` app_process manual diagnostic entry point that nothing in the repository (including docs and CLI) calls.

**Not dead code — do not delete:** `A/shell/ScreenInspectMain.kt` is launched by `companions/mika/scripts/mika_cli.py` via a class name string; the `NioFdSys` comment states it is only for JVM tests; `SANDBOX_PACKAGES` is read by `tools/sandbox/build-runtime.py`.

- **Risk**: low. **Confidence**: high.

### CLEAN-14 Unreferenced strings and empty files

- **23 unreferenced keys** (about 300 lines including 12 translations):
  - `personal_replay_close / empty / live / live_screen / loading / pause / play / recorded_screen / return_live / title` (starting at `strings.xml:151`; missed when the personal assistant was retired in `292839981`)
  - `appaccess_allowed`、`desk_card_steps`、`device_access_save`、`mcp_request_received`、`memory_fact`、`model_reasoning_inherit`、`no_thanks`、`notice_hint_open`、`settings_saved_data`、`settings_status`、`skin_pick`、`vendor_signin_sub`、`voice_hub_services_sub`
- **39 empty string files**: `strings_phonedata.xml`, `strings_routes_share.xml`, and `strings_workflows.xml` have no entries at all — 3 in each of the 13 language directories.
- **Note**: `tools/i18n/translations.py check` only ensures each language is aligned with the default language; it does not check for "present in the default language but unused in code". Production code has no `getIdentifier` and does not build keys by concatenation, so judging by name is safe.
- **Fix**: delete the keys and empty files, then run `python3 tools/i18n/translations.py check`. Consider adding an "unreferenced keys" check to this script to prevent accumulation.
- **Risk**: none. **Confidence**: high.

### CLEAN-15 `lint-baseline.xml` is out of date

- **Location**: `app/lint-baseline.xml`, 381 entries in total.
- **Evidence**: 4 entries point to deleted files (`proactive/ProactiveLearnScreen.kt` ×2, `strings_checklists.xml`, `strings_pause.xml`); 16 entries carry a personal worktree path (from `:1189`, `$HOME/coding-projects/Claire/.claude/worktrees/agent-a3702b…`); `:139,150` keep entries for deleted code; among the 3 UnusedResources entries, `mcp_servers_help` now has references.
- **Fix**: regenerate the baseline after completing CLEAN-14.
- **Risk**: none. **Confidence**: high.

### CLEAN-16 Private traces in the docs

Not in the code; they are all in the docs and tests:

| Location | Content |
|---|---|
| `docs/design/plans/2026-11-22-voice-model-integration.md:15` | A `.claude/worktrees/…` path under the personal home directory |
| Same file `:561` | Test device adb serial number (appears twice) |
| `docs/design/plans/2026-11-23-front-desk-handoff.md:7,36,77,79` | Personal home directory, `.claude` plugin cache path, memory directory path; the whole file is a handoff note for an agent |
| `docs/design/plans/2026-11-25-*.md`, 6 files in total | Email addresses of 4 external contributors in `Co-authored-by` lines (about 13 lines) |
| `app/src/test/java/com/wangzan101/mika/settings/ui/models/ModelSetupViewModelTest.kt:320,418` | `192.168.2.231:8091`, looks like a real LAN machine; replace with an example address |
| `app/lint-baseline.xml` from `:1189` | See CLEAN-15 |

Not an issue: the xAI OAuth client id at `C/model/oauth/XaiAuth.kt:173` is a public client id; `res/drawable-nodpi/wechat_qr.jpg` is the QR code on the about page; `app/signing/mika.lineage` is an intentionally tracked signing lineage proof and contains no private key.

- **Risk**: none. **Confidence**: high.

### CLEAN-17 Large files and unreferenced media

- `docs/media`: 108 files, 23.6MB; 12 of them are not referenced by any .md / .html / .kt, totaling 13.8MB: `wechat-group.gif`, `xhs-summary.gif`, `amazon-cart.gif`, `boss-greet.gif`, `google-flights.gif`, `hacker-news.gif`, `wechat-send-side.gif`, `conversation-usage.png`, `food-order.jpg`, `job-greet.jpg`, `music-vip.jpg`, `star-banner-v2.png`. **Only in-repo references were checked**; if an external issue or release note references them via raw links, deleting them will break those links.
- `docs/design/prototypes`: 111 files, 18.4MB. `2026-11-25-empty-chat-greeting.html` alone is 11MB (images embedded); `2026-11-25-empty-chat-ideas.html` 1.4MB, `2026-12-12-visual-pass.html` 1.1MB, `readme-draft/hero/hero.mp4` 1.7MB. Of the 107 files outside readme-draft, 100 are not referenced anywhere.
- `openspec/changes/fix-workspace-ref-percent-decode/evidence/*.png`: two files, 1.2MB in total.
- The source of `libmikarun.so` under `app/src/main/jniLibs` is in `app/src/main/cpp/mikarun/mikarun.c`, but there is no NDK build in gradle; it was compiled by hand and committed. Just recorded; not recommended to touch in this round.
- `.git` is 372MB after packing, mainly from `rootfs.tar.xz` (57.8MB, 6 historical versions) and `sherpa-onnx-2.0.3-static.aar` (38.1MB). Slimming it down requires rewriting history; not recommended to touch in this round.
- **Needs maintainer decision**: which files to delete and how many prototypes to keep.

### CLEAN-18 Outdated docs

- **One-off docs under `docs/dev`** (all still listed in the indexes of `docs/dev/README.md` and `.en.md`):
  - `triage-2026-11-18.md` (222 lines, a triage snapshot of the 95 open issues at the time)
  - `triage-2026-11-29.md` (72 lines, based on v0.1.51)
  - `miniapps-acceptance-2026-12-01.md` (241 lines)
  - `remote-device-access-check.md` (55 lines, a one-time verification record from 10-31, 0.1.16)
  - `flashphone-v1.1.6-v1.1.12.md` (97 lines, a one-off porting record for PR #670; the file name goes up to v1.1.12, the content up to v1.1.13, and the v1.1.14–16 ports are only recorded in `licenses/THIRD_PARTY_NOTICES.md:16-38`)
  - **Not outdated, leave alone**: `chatgpt-signin-check.md` is the usage guide for `core/src/chatgptCheck`, and `core/build.gradle.kts` references it.
- **`docs/design/plans`**: 27 of the 29 files are not linked anywhere, and all describe features already completed; together they contain 1000+ unchecked `- [ ]` items. The same applies to the 3 files in `docs/design/acceptance` and the 17 in `specs`.
- **Broken references**:
  - `docs/dev/architecture.md:648`: `ModelSetupViewModel.PROBE_CANDIDATES`, `ModelSetupUi.probeBeforePick` — neither exists in the code anymore.
  - `docs/dev/architecture.md:675`: `ChatTokens.cost`; the object is now called `ChatTokensCopy`.
  - `docs/dev/persona.md:111`: `RunSpec.disabledCapabilities`, no longer exists.
  - `docs/dev/architecture.md` §3 still says repeating the same action will be stopped (see CLEAN-8); §24 says "replay without the personal assistant" (see ARCH-10).
  - `docs/dev/voice-input.md:22` still describes the old model of a "streaming read-aloud toggle"; for `:104,113` see CLEAN-10.
  - `docs/dev/capabilities.md:79,96,107` see CLEAN-5.
- **Plugin examples are stuck at "P1a only accepts skills"**: `plugins/examples/README.md:8,35,39`, `plugins/examples/com.example.feishu/README.md:5`, `A/plugin/PluginManifest.kt:8,27` (comments). The official `plugins/mika.translate/manifest.json` already has `tools` and `run-scripts`; the README still says "waiting for PR #160 to merge", while `companions/mika-feishu` has long been in the repo; the script in the example `manifest.full.json` is `send.py`, which the current `script_not_sh` rule rejects.
- **Attribution**: `licenses/THIRD_PARTY_NOTICES.md:39` says "real-time voice via Volcano Engine", but now there are also OpenAI and cascade. Three comments in the code carry upstream version numbers: `A/calls/CallStandbyRecoveryJob.kt:17`, `CallStandbyService.kt:153`, `CallStateOps.kt:155`.
- **Risk**: none. **Confidence**: high. **Whether the one-off docs and plans should be deleted or archived needs a maintainer decision**.

### CLEAN-19 openspec not archived

There are 15 directories under `openspec/changes/`, with no `archive/`; all were brought in by the same commit `7ff1703f6` (11-25).

| Change | Status | Evidence |
|---|---|---|
| computer-link-port | Merged | `A/mcp/McpRuntime.kt:132` `setPort` |
| feat-574-per-app-pace | Merged | `493fa7967` (#673) |
| feat-774-sandbox-budget-setting | Merged, now hardcoded | `6789ff59c` (#780); see CLEAN-7 |
| feat-774-sandbox-storage-settings | Merged, now hardcoded | `148078c90` (#797); see CLEAN-7 |
| feat-do-each-loop | Merged | `f82f3fd82`, `40f8aa832` |
| fix-314-cli-version-mismatch-errors | Merged | `eea52de1e` (#707) |
| fix-323-capsule-open-stall | Merged | `594856a98` (#621); two on-device assertion tasks are still marked "blocked" |
| fix-361-user-ca-trust | Merged | `0745d7afd`; `network_security_config.xml` already contains `src="user"` |
| fix-589-pip-sound-toggle | Merged | `143e65765` |
| fix-638-locked-pause-stuck | Merged | `8c07c5540` |
| fix-ja-step-reason-hidden | Merged | `d34b9f702` (#771) |
| fix-keypool-auth-exhaustion | Merged | `C/model/KeyPoolManager.kt`, followed by `952db7f0f` and others |
| fix-voicecall-feed-step-loss | Merged | `adf9c5a9e` |
| fix-workspace-ref-percent-decode | Merged | `55849966b` |
| feat-screen-map | Partially merged, **unverified** | Tasks 1–6, 8, 9 have code and commits; Task 7 replay image hookup and Task 10 merge gate were not verified item by item |

- **Fix**: archive the first 14; confirm Task 7 and Task 10 of feat-screen-map separately.
- **Confidence**: high (medium for screen-map).

### CLEAN-20 Two logging paths

- **Evidence**: in the app main code there are 41 bare `Log.*` calls and 41 `MikaLog.*` calls; the bare ones are concentrated in the task core: 8 in `A/task/TriggerRuntime.kt`, 4 in `RemoteTaskHub.kt`, 4 in `PhoneRuntime.kt`, 3 in `TaskRun.kt`. These warnings do not make it into the diagnostics bundle.
- **Fix**: replace w and e uniformly with `MikaLog`.
- **Risk**: low. **Confidence**: high.

### CLEAN-21 Tests left in old package locations

- **Evidence**: 20 of the 22 files in `app/src/test/.../ui/` and about 10 of the 33 in `androidTest/.../ui/` reference nothing from the `ui` package; they test code in settings, chat, skills, teach, selfcheck, about. For example `JevSettingsTest`, `OpenRouterSignInTest`, `WebSearchCopyTest`, `SkillPreviewTest`, `TeachEntryTest`, `LicensesTest`, `SavedTasksDeviceTest`, `ProjectDrawerUiTest`.
- **Fix**: move them back to their respective feature packages. Purely positional, optional, low priority.

### CLEAN-22 Miscellaneous duplication

- The literal `"com.android.systemui"` is written in 8 places (`DeviceUnlockInput.kt:168`, `ScreenAccessibility.kt:302`, `AndroidDeviceAccess.kt:310`, `ScreenSpill.kt:78`, `MainSplashSkip.kt:38`, `UserAppHandoff.kt:31`, two Navigators); consolidate into one constant.
- Device info is assembled three times: `A/ui/MainActivity.kt:907`, `A/about/DiagnosticsCollector.kt:76`, `A/selfcheck/AndroidSelfCheck.kt:109`.
- The same lookup is written out in several places: `A/MikaApp.kt:363,398`, and both `liveRun` and `frames` in `A/ui/MainActivity.kt` hand-write `taskState.runs.value.firstOrNull { it.conversationId == id }`, while `TaskCenterState.run(id)` already exists.
- `PocketDetector.java`, `GuardLifecycle.java`, `CompletionLockGate.java` under `A/pocket/` are the only three Java files in the whole repo's main code (brought in by contributor PR #679, each about 20 lines of pure logic, not an externally copied library). Convert them to Kotlin and extract the 500 / 2000 millisecond durations into named constants.
- The private `ON_PHONE_NOTE` at `C/mcp/McpTaskTools.kt:276` and `C/remote/RemoteTasks.kt:83` are two copies of the same sentence. Merging would change the prompt text returned by MCP, **touches user-facing copy**, so the maintainer decides.
- Two download filename sanitization rules are chained: `A/browser/BrowserDownloads.kt:203-232` (`DownloadNames`, 100-character limit), `A/cap/web/WebDownloads.kt:406-438` (80 chars, truncated by bytes), `A/browser/PageDownloads.kt:42-43` (runs both in sequence). Keep one set. **Not verified**: whether `A/browser/*Downloads*` (about 500 lines) and `cap/web/WebDownloads.kt` still have mergeable duplication for downloads with cookies.

### CLEAN-23 Migration and compatibility code: record only, do not delete this round

The project's first commit is 2026-10-29, about 6 weeks ago; this code is all very new, and deleting it would affect upgrades from older versions:

- `A/voice/model/LegacyVoiceMigration.kt` (371 lines) + `LegacyVoiceSnapshot.kt` (11-22)
- `A/backup/PlainData.migrate`、`A/chat/PersonalHistoryImport.kt`、`dropOldCutTitles`（12-11）
- `A/settings/ProviderPersistence.kt:88,105,154`（`migrateRoles`、`migrate`、`repairStaleContextDefaults`）
- `A/settings/WebSearchSettings.kt:68-80,131`
- `A/settings/VoiceSettings.kt:74` (`reconcileTtsChoice`, called on every provider change)
- `C/tool/LegacyNames.kt` (115 lines), `C/assembly/TaskTools.kt:300-334` (three generations of tool renames)
- `C/run/record/LegacyEvents.kt`、`C/run/trace/TraceFiles.kt:130-182`
- `C/eval/RunFacts.kt:75-89`（`LEGACY_FINISH`）、`C/eval/RecordedEvidence.kt:44`
- The `RETIRED` list at `C/agent/SpeedFlags.kt:28`
- `C/cap/mcp/LegacySseMcpClient.kt` (280 lines) is the old MCP transport protocol; it is a feature, not legacy

Recommend defining a "no direct upgrade below a certain version" cutoff and then deleting them together, rather than piecemeal.

## 5. Patch-style implementations (PATCH)

### PATCH-1 Numeric keypad exemption only recognizes one panel of one app

- **Location**: `C/safety/gate/NumericKeypadEditing.kt:14,51-53`.
- **Evidence** (re-verified): `priceFieldNames = listOf(...)` (the Chinese labels for "price settings", "original price settings" and "stock settings") requires all three labels to appear above the keyboard at the same time to exempt "OK / Delete". There is also a set of coordinate magic numbers 30 / 60 / 200 / 500.
- **Fix**: judge by structure only (a complete numeric keypad, plus a focused numeric input above it, and not on a payment page), and drop the label list.
- **Risk**: low to medium. Numeric keypads in other apps will also no longer be wrongly blocked; this is a relaxation and **touches user-facing behavior**. **Confidence**: high.

### PATCH-2 Main loop skips replay based on an eval-only Chinese prefix

- **Location**: `C/agent/AgentLoop.kt:516,909` (`WEB_CHANNEL_PREFIX`, the Chinese prefix meaning "use the web page"); the prefix comes from `C/eval/EvalTask.kt:181`.
- **Evidence** (re-verified): product code uses `task.trimStart().startsWith(...)` with the Chinese prefix meaning "use the web page" to decide not to replay. Real users saying the Chinese for "use a browser..." or speaking English never match.
- **Fix**: carry the channel constraint in a `RunSpec` or eval hook field, or let the route matcher decide on its own that "the route only has a phone approach".
- **Risk**: low. **Confidence**: high.

### PATCH-3 Scheduled execution window hardcoded to DeepSeek only

- **Location**: `C/trigger/ExecutionWindow.kt:28-39`, `C/general/ScheduleTask.kt:67-70,260,286`, `C/trigger/Triggers.kt`, `C/trigger/PlanEditor.kt`, `A/task/ui/PlanEditorDialog.kt`.
- **Evidence**: the enum value is `DeepSeekOffPeak` and the tool parameter is `deepseek_off_peak`, regardless of which provider's model the task actually uses.
- **Fix**: register off-peak windows on the provider table, name the window type `off_peak`, resolve it by the task's provider, and map old values on read.
- **Same cause**: task cost is implemented only for DeepSeek (`C/model/usage/DeepSeekPricing.kt`, field named `deepSeekCost`); item 2.9 of the 12-07 analysis already called this out.
- **Risk**: medium; touches tool parameters and stored plans, **touches user-facing behavior**. **Confidence**: medium.

### PATCH-4 The Cloudflare special case leaks through 7 places

- **Location**: `C/model/ModelCatalog.kt:161,326-348`, `A/settings/ProviderTypes.kt:127`, `A/settings/ui/models/ModelSetupFormOps.kt:58-70`, `A/settings/ui/models/ModelSetupUiState.kt:85,122-135,169,183`, `A/settings/ui/models/ModelsVendorForm.kt:93`, `A/settings/ui/models/ModelsCopy.kt:211`, `A/settings/ProviderPresets.kt:49`.
- **Evidence**: the `isCloudflareWorkersAi` condition is "contains `/accounts/` and (contains `api.cloudflare.com` or contains `/ai`)", so any relay address whose path contains `/accounts/…/ai` is treated as Cloudflare for model listing.
- **Fix**: presets declare "address template parameters" (parameter name, input field copy, rules for extracting from pasted content) and "how to list models"; the form, validation and display name all follow the declaration. Do together with ARCH-1.
- **Risk**: medium. **Confidence**: high.

### PATCH-5 Irreversible detection is Chinese/English keyword lists stacked with exceptions

- **Location**: `C/safety/gate/IrreversibleDetector.kt:43-133,356-377`.
- **Evidence**: a dozen-plus word lists (STRONG / EXACT_PAY / CONTACT_WORDS / APPLY_WORDS / CONTACT_ENGLISH…), then stacked with "exceptions to the exceptions": `FINANCIAL_JOB` plus `JOB_ACTION_CUES` plus `JOB_PAYMENT_DETAILS` specifically for job titles like the Chinese for "payment product manager", `PAYMENT_ADS` specifically for the Chinese phrase "supports Huabei payment", and likewise `ORDER_CONTEXT` and `STATUS_SUFFIXES`. Only Chinese (with traditional folding) and English; the UI has 13 languages, and "send / pay" on Japanese, Korean, Russian, Spanish and other UIs is not recognized at all.
- **Fix**: split the word lists into data by language (one block per language), turn exceptions into structural rules (whether it is clickable, whether it is in a list row, whether an amount due is on the same screen), and stop adding word-based counter-example lists. At minimum, merge the job-title group into the general rule "list row or title text is not an action button".
- **Same cause**: `ClickFallback` in PATCH-9 carries its own parallel confirmation word list.
- **Risk**: large. It governs approval and outward-facing pacing, **touches user-facing behavior**, and must be done in steps. **Confidence**: medium.

### PATCH-6 Two word lists for the same judgment, with inconsistent conclusions

- **Sensitive information**: `C/learn/memory/SensitiveFilter.kt:11-13` (simplified Chinese + English, 11 call sites: memory, skills, teaching, App knowledge) versus `C/proactive/LearnText.kt:55-87` (traditional Chinese, Japanese, Korean, Spanish, Russian, Indonesian, Arabic and Persian word lists, plus a 40-word `NOT_AUTH` exclusion list, used only in notifications). The same sentence, the Japanese for "verification code 482913", is blocked in notifications but let through in memory and skills.
  - **Fix**: merge the word lists into one place, `SensitiveFilter`, and leave only notification-specific handling in `LearnText`.
  - **Risk**: medium; memory / skills will block verification codes in other languages more often, **touches user-facing behavior**. **Confidence**: high.
- **Memory deletion intent**: `C/learn/memory/MemoryExtractor.kt:107-108` (`FORGET`, a regex of the Chinese words for "forget", "don't note it", "delete" and "no need to remember" plus `forget`; and `ONE_OFF`) versus `C/general/MemoryRequests.kt` (684 lines, including Japanese, Korean, Russian, Spanish and Portuguese phrasings for deletion, modification and negation). Saying "forget" in Japanese or Korean is recognized in `MemoryEdit` but always rejected in automatic extraction.
  - **Fix**: extraction switches to `MemoryRequests.requested("delete", …)`; merge `ONE_OFF` into the same word list, or have the model output a "one-off" field in the op.
  - **Risk**: small to medium; behavior changes toward consistency, **touches user-facing behavior**. **Confidence**: high.

### PATCH-7 Whether the user "actually said it" for memory relies on regexes in 13 languages; the Chinese place-name heuristic is stacked with exceptions

- **Location**: the whole of `C/general/MemoryRequests.kt`, 684 lines (called at `C/general/MemoryTools.kt:134,196` and `C/learn/memory/MemoryExtractor.kt:70`); `C/learn/memory/UserUtterances.kt:154-174`.
- **Evidence**: one set of save / update / delete / negation / hypothetical / rhetorical-question regexes per language, containing many counter-examples of the "change the day / change doesn't count" and "deposit / inventory doesn't count" kind. The `PLACE` regex is 24 Chinese suffix characters, stacked with about 60 `ORDINARY_ENDINGS` and 15 `ORDINARY_STARTS` exceptions; the comments themselves list cases that still misjudge, and it only works for Chinese.
- **Fix**: keep only the structural rule (the quote must come from the user's own words in this turn — already present), hand intent judgment to the model and rely on the existing result notice and undo as a fallback; for place names, have the model quote them verbatim in the quote and then do a substring check, dropping the suffix table.
- **Risk**: medium; it loosens interception, **touches user-facing behavior**, and needs the maintainer's decision. **Confidence**: medium.

### PATCH-8 Setup guidance page text only covers Chinese, English and traditional Chinese; recognized brands' new versions don't take the generic path

- **Location**: `A/cap/phone/setup/DeveloperOptionsProfiles.kt:32-70,82-113`; `DeveloperOptionsNavigator.kt:32-37`; `WirelessPairingNavigator.kt:35-38`.
- **Evidence**: the generic approach (reading the system settings' own strings by resource name) already exists, but HyperOS / MIUI's "OS version", One UI's "Software information" and ColorOS's "Version" have no resource-name fallback, so under the other 10 UI languages they can never be tapped. `forProfile` returns null (go straight to manual) for recognized brands with an unverified major version, while unrecognized brands are tried as AOSP.
- **Fix**: each profile should rely primarily on resource names or view ids, with hardcoded text only as a supplement; unverified versions fall back to trying AOSP once, then manual on failure (already covered by `MAX_IDLE_CHECKS`). Do together with ARCH-28.
- **Risk**: medium. The second half changes guidance behavior on some device models, **touches user-facing behavior**, needs the maintainer's decision, and needs on-device verification. **Confidence**: high.

### PATCH-9 Screen reading and clicking each keep their own Chinese/English word lists

- **Location**: `A/cap/phone/a11y/ClickFallback.kt:18-35` (its own confirmation words, outward-facing id words and toggle words, parallel to `IrreversibleDetector`); `A/cap/phone/a11y/AndroidScreen.kt:745` (`SEARCH_WORDS`); `C/screen/uistate/BackAffordance.kt:16`; `C/screen/uistate/LimitNotice.kt:18`; splash ads see below.
- **Splash ads**: `C/cap/phone/SplashAd.kt:37-42` (the `SKIP_WORD` and `SKIP_ID` regexes used for judgment) versus `A/cap/phone/a11y/SplashScan.kt:104-107` (the `TEXTS`, `MORE_TEXTS` and `IDS` used for lookup). Lookup words and judgment words are two separate copies that must be aligned by hand. `IDS` contains `tt_splash_skip_btn` and `ksad_splash_skip_view`, dedicated ids from two ad SDKs, while the project already has a generic mechanism for remembering ids per App (`SplashMemory` / `SplashButtons`).
- **Evidence**: there are at least five word lists of the "recognize intent from UI text" kind, all Chinese/English only (some with traditional Chinese). `ContextEditMenu.kt` uses the system resource `android.R.string.paste` to recognize "paste", which is an existing generic approach.
- **Fix**: centralize the word lists in one place in core, preferring system resources, view ids and view roles where available; merge `ClickFallback`'s outward-facing words into the same copy in `IrreversibleDetector`; export the splash ad lookup words and id patterns from a single point in `SplashAd`, keeping the SDK-specific ids as the initial seed for `SplashMemory`.
- **Risk**: medium. **Confidence**: medium.

### PATCH-10 Guessing capabilities from model-name substrings or host names

- **Voice (5 places)**: `A/voice/Transcriber.kt:159` (`gpt-transcribe`), `A/voice/BailianProtocol.kt:40` (`qwen-audio`), `A/voice/vendors/VendorStt.kt:141` (`qwen3-asr`), `A/voice/model/VoiceVoices.kt:38` (`seed-tts-1`), `A/calls/OpenAiCallProtocol.kt:68` (only sends the transcription model when `host == "api.openai.com"`, which also leads `A/calls/VolcRealtimeClient.kt:125` to set the connect timeout to 60 seconds for non-official addresses).
  - **Fix**: express them as fields on `SttBinding` / `TtsBinding` / `RealtimeBinding` (language field name, whether intermediate results are needed, voice table id, transcription model, connect timeout), filled in by `VoiceVendors` at registration time, with the protocol layer only reading the fields.
- **Media models**: `C/model/VendorImages.kt:38,42`, `C/model/VendorVideos.kt:49-52,68,121,225,271`, `C/model/OpenAiVideos.kt:55`, `C/model/ArkSeedance.kt:39-45`. `startsWith("wan2.7")`, `"edit" in m`, `"i2v" in model`, `"pro" in model`, `"flash" in model`, `startsWith("T2V-01")` — while the `models` list is already a hardcoded official list.
  - **Fix**: give each backend a "model → capability" table in the same place as `models`; unrecognized models fall back to the common capabilities (that fallback already exists).
- **Risk**: small to medium; does not change user-facing behavior. **Confidence**: high for voice, medium for media.

### PATCH-11 4 brand checks bypass the device profile entry point

- **Location** (re-verified):
  - `A/voice/SystemSpeech.kt:151-155`: passes only manufacturer and uses the `INCREMENTAL` regex `^OS\d+\.` to detect HyperOS itself, even though `SystemSkin.HyperOS` already exists.
  - `A/calls/CallAudioConflicts.kt:15-18`: carries its own `Vendor{GENERIC, XIAOMI}` enum and does not pass `Build.PRODUCT`.
  - `A/cap/phone/setup/ShellGrantHints.kt:17`: does not pass `product`.
  - `A/cap/phone/shell/ShellCallAudio.kt:911` and `A/calls/TelecomMuteLease.kt:63`: the same check done two ways. The former runs in the shell process, so reading directly is justified; add product and note it in a comment.
- **Evidence**: the last three do not pass `product`, so the official emulator is classified differently from `DeviceProfiles.family`. `RepoRulesTest.kt:148-155` only checks quoted brand strings, not direct reads of `Build.MANUFACTURER|BRAND`.
- **Fix**: use `DeviceProfiles.family` / `current.skin` uniformly inside the App process; turn the call-conflict hint into a property on `VendorFamily`; add a rule test that "`Build.MANUFACTURER` / `Build.BRAND` appear only in `DeviceProfiles.kt` and diagnostics".
- **Risk**: small. **Confidence**: high.

### PATCH-12 Pairing command string matching is written in four places

- **Location**: `A/discord/DiscordChannel.kt:203-206`, `A/slack/SlackChannel.kt:204-208` (`isPairingCommand`); `C/cap/discord/DiscordApi.kt:414-419`, `C/cap/slack/SlackApi.kt:370-375` (`extractPairCode`); a dozen-plus `"!pair ${code}"` literals in the UI (`A/discord/ui/DiscordSettings.kt:267-318`, `A/slack/ui/SlackSettings.kt:323-359`).
- **Same cause**: `A/telegram/TelegramChannel.kt:265` special-cases `/start`; pairing code generation exists in three copies (`TelegramRuntime.kt:118`, `DiscordRuntime.kt:125`, `SlackRuntime.kt:140`) with the same alphabet, but Telegram's generation algorithm and code length differ from the other two.
- **Fix**: one `ChannelPairing` containing generation, the command prefix constant, `parse` and `isPairingCommand`, shared by all four places. Each channel's code length and command text stay unchanged.
- **Risk**: small. **Confidence**: high.

### PATCH-13 Status enums are hand-copied as closed sets in each client, and drift has already caused a bug

- **Location**: `companions/mika/scripts/mika_cli.py:44-46`, `companions/mika-feishu/src/mika_feishu/bridge.py:15-16`, `companions/relay/web/console.js:34,86`, `companions/mika/scripts/mika_desk/desk.js:72,223`; the source is `C/remote/RemoteTasks.kt:73-81`.
- **Evidence**: `0781855f8` "Feishu companion missed the queued status, causing… a stuck conversation". The `api_version != 1` check is also copied in three places (`mika_cli.py:158,329`, `mika_feishu/api.py:111`). The CLI version number is written separately in `mika_cli.py:27` and `pyproject.toml:7`.
- **Fix**: clients hardcode only two sets, "terminal states" and "needs human handling", and treat all other unknown states as in progress; add a contract test on `RemoteStatus` pinning the full set (`cliContractTest` already has a place for it).
- **Risk**: small; does not change the protocol. **Confidence**: medium-high.

### PATCH-14 The MCP service catalog generation check is not in CI

- **Location**: `tools/check.sh:15-24` only runs `tools/mcp/tests`, not `tools/mcp/build_catalog.py --check` and `build_logos.py --check` (i18n has the corresponding `translations.py check`).
- **Evidence**: both were run manually and currently pass with no drift; nobody is just watching over them.
- **Fix**: add two lines to the `cli()` section.
- **Risk**: small. **Confidence**: high.

### PATCH-15 Notification splitting hardcoded per App

- **Location**: `C/proactive/NoticeShapes.kt:25-33` (4 QQ package names + WeChat, the "[3 items]" count suffix and the "someone: " sender prefix); `C/proactive/ContactIdentity.kt:37-39,59` (regexes for "(N new messages)" and parenthesized numbers, plus `LEGACY_UNREAD_COUNT`).
- **Evidence**: the comments state that two of the four formats "have never been seen on a real device and are guesses", and that the approach is "add one whenever you see one"; unread counts are only recognized in Chinese.
- **Fix**: go by structure, not package name. For all non-conversation-style notifications, uniformly do "strip trailing count from the title" and "body is `name: text` and the same key appears multiple times"; or hand this step to the existing summarization model to output sender / group.
- **Risk**: medium; changes contact merging results, **touches user-facing behavior**. **Confidence**: medium.

### PATCH-16 Domain-specific case sentences in the base prompt

- **Location**: `core/src/main/resources/prompts/system/principles.md`.
- **Evidence**: one line listing the Chinese words for "boost, bargain, group-buy" invites; "the Chinese words for buy, place an order, purchase, pay or check out mean the whole purchase" duplicates the earlier "buying includes payment" and lists only Chinese words; shopping rules such as delivery addresses, verbal promises from customer service and post-coupon prices are carried by every task.
- **Fix**: move the shopping and delivery rules into a skill or on-demand knowledge; merge the duplicate line.
- **Risk**: small to medium; changes model behavior, **touches user-facing behavior**, and must pass evaluation. **Confidence**: medium.

### PATCH-17 Polling when a state flow exists

- **Location**: `A/task/RunTeardown.kt:150` (`while (service.hasActiveRuns()) delay(500)`); `A/about/AutomaticUpdates.kt:56-63` (checks the download stage once per second).
- **Fix**: the former should wait for `taskState.runs` to become empty; the latter should subscribe if the downloader has a state flow (**not verified** whether it does).
- **Risk**: small. **Confidence**: medium.

### PATCH-18 Telegram albums are assembled by "wait 500ms then fetch, at most 3 rounds"

- **Location**: `A/telegram/TelegramChannel.kt:104-110,142-171,347-350` (`ALBUM_SETTLE_MS` / `ALBUM_SETTLE_ROUNDS`).
- **Note**: the Bot API does not say how many items an album has; that is a protocol limitation, not a casual patch. But the same thing is stacked in two layers: delayed re-fetch and full-page staging.
- **Fix**: unify into one rule — "albums always go into staging and are released only when the next poll brings no new members" — and drop the timed re-fetch.
- **Risk**: medium; touches image-receiving timing and needs on-device regression. **Confidence**: medium.

### PATCH-19 Call audio self-healing criteria are stacked 5 layers deep: record only, no change this round

- **Location**: `A/cap/phone/shell/ShellCallAudio.kt:908-934`; `A/calls/CallMediaOps.kt:152,287`.
- **Evidence**: rebuild after 600ms of zero writes (`ZERO_REBUILD_MS`, with a comment noting "the old 1.5s direct hand-back to the system still serves as fallback"), playback head frozen for 1s, track backlog for 2s, capture 2s / 5s with noise-floor-only rebuild (at most 4 times), muted by the system for 2s. On the app side there are also 1.5s / 350ms watchdogs and a 1s / 3.5s goodbye tail.
- **Assessment**: the path is generic AOSP (the DIRECT / REDIRECT backends are tried in order by capability), not hardcoded per device model. The problem is that thresholds are set independently and old and new criteria coexist.
- **Fix**: consolidate into one "symptom → action" policy table and remove the old fallbacks that the new criteria supersede. Must first use on-device diagnostic data to confirm which ones never trigger.
- **Risk**: large; directly affects call reliability. **Confidence**: medium.

## 6. Suggested batches

Tasks within a batch are independent of each other and can be assigned to different people or Agents; items in the same batch marked "do together" touch the same set of files and must be placed in one task.

### Batch 1: pure deletions, zero behavior risk

| Task | Items | Check sections |
|---|---|---|
| 1-A Resources and baseline | CLEAN-14, CLEAN-15 | `cli`, `app` |
| 1-B Docs and private traces | CLEAN-16, CLEAN-18 (dead references, plugin examples, attribution), CLEAN-19 | `cli` |
| 1-C Fake switches | CLEAN-7 (except `persona`), ARCH-33 | `app` |
| 1-D core dead code | CLEAN-6, CLEAN-8, the core part of CLEAN-13 | `core` |
| 1-E app dead code | CLEAN-9, CLEAN-10, CLEAN-11, CLEAN-12, the app part of CLEAN-13 | `app` |
| 1-F Task budget chain | CLEAN-3 | `core`, `app` |
| 1-G Channel selection | CLEAN-4 | `core`, `app` |

Both 1-C and 1-E touch `FeatureFlags.kt` and files under `task/`; sequence them or merge them into one task.

### Batch 2: case-by-case patches for two defects and small changes

| Task | Items |
|---|---|
| 2-A Backup registration | BUG-1, ARCH-10 |
| 2-B Guard code enum | BUG-2, ARCH-11 |
| 2-C Branding entry points | PATCH-11 |
| 2-D Evaluation prefix | PATCH-2 |
| 2-E Channel pairing and status | PATCH-12, PATCH-13, PATCH-14 |
| 2-F Small refactors | ARCH-9, ARCH-13, ARCH-26, ARCH-29, ARCH-31, ARCH-32, CLEAN-20, CLEAN-22, PATCH-17 |

### Batch 3: structural consolidation

| Task | Items |
|---|---|
| 3-A Provider table becomes the single source of truth | ARCH-1, ARCH-2, ARCH-3, PATCH-4, PATCH-10 (media model part) |
| 3-B Shared channel layer | ARCH-5, ARCH-6 |
| 3-C Dependency resolution rules | ARCH-7, ARCH-8 (step one) |
| 3-D Unified storage | ARCH-23 |
| 3-E Media adaptation | ARCH-20, ARCH-22 |
| 3-F Settings page driven | ARCH-28 (the second half of PATCH-8 awaits the maintainer's decision) |
| 3-G Real-time voice | ARCH-17, ARCH-18, ARCH-19, PATCH-10 (voice part) |
| 3-H Main loop | ARCH-14, ARCH-16 |
| 3-I Other | ARCH-25, ARCH-30 |

### Batch 4: needs the maintainer's decision or a separate project

- **Blocked on a decision**: ARCH-4 (legacy voice path), CLEAN-1 (proactive learning operations), CLEAN-2 (wrap-up check), CLEAN-5 (unpair), the `persona` part of CLEAN-7, CLEAN-17 (media and prototypes), the one-off docs and plans in CLEAN-18.
- **Touches external behavior, separate project**: PATCH-1, PATCH-3, PATCH-5, PATCH-6, PATCH-7, PATCH-8 (second half), PATCH-9, PATCH-15, PATCH-16, PATCH-18, ARCH-15, ARCH-24, ARCH-27.
- **High risk, schedule separately**: ARCH-12 (mirror streaming), ARCH-21 (account login representation), step two of ARCH-8 (sidecar merge).
- **Not touched this round**: PATCH-19 (call audio thresholds), CLEAN-23 (migration code), CLEAN-21 (test relocation, optional), ARCH-34.

## 7. Things the maintainer needs to decide

1. **Wrap-up check** (CLEAN-2): delete it, or keep it waiting for a revival? If kept, add it to the roadmap and state the conditions for reviving it.
2. **Legacy voice path** (ARCH-4): for old installs whose migration failed, is it OK to change to "directory is empty, prompt to retry"? This is the prerequisite for removing the 27 branches.
3. **Proactive learning management operations** (CLEAN-1): if we confirm we won't build "what Claire knows"-style screens anymore, delete them.
4. **"Unpair"** (CLEAN-5): there is no entry point in production anymore — was it intentionally retired or was the entry point lost?
5. **`persona` switch** (CLEAN-7): what about old installs where it was manually turned off before? Treat it as on, or wire it up in developer options?
6. **Items that change the interception scope**: PATCH-1 (relax the numeric keyboard), PATCH-5 (irreversibility determination), PATCH-6 (merge sensitive words and memory intent), PATCH-7 (hand memory intent to the model). These go beyond "don't change backend functionality"; whether to do them and how far to go needs a decision.
7. **Setup guidance** (PATCH-8): for a recognized brand with an unverified version, is it OK to change to trying AOSP once first and then falling back to manual?
8. **`docs/design/plans`, prototypes and one-off docs in `docs/dev`** (CLEAN-17, CLEAN-18): delete, archive or keep?
9. **The 12 files in `docs/media`** (CLEAN-17): do any external issues or release notes reference them via raw links?
10. **Cutoff for migration code** (CLEAN-23): pick a version number below which direct upgrades are no longer supported, then clean up all at once afterwards.
11. **`CallAudioPreflight`** (CLEAN-13): keep the manual diagnostics entry point or not?
