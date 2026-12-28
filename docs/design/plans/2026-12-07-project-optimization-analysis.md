# Claire Project Analysis: Optimization Direction and Improvement Plan (2026-12-07)

Scope: Only look at the incomplete, inadequate, and inadequate aspects of the project itself, excluding new functions and directions. Based on commit `b5139e0e3`(0.1.56).

Method: Read the code and open issue in six directions (engineering infrastructure and testing, core runtime, model adaptation, interface and multi-language, peripheral capabilities, storage and backend). The key items have been randomly checked and are consistent with the code. There is no real machine, no running and building; those marked "speculative" need real machine or data confirmation.

Path abbreviation: `A/` = `app/src/main/java/com/wangzan101/mika/`, `C/` = `core/src/main/kotlin/com/wangzan101/mika/core/`.

Workload: small = within half a day, medium = one to three days, large = about a week.

## Overall judgment

There is no need to invest in the parts with a solid foundation:

- The ratio between single measurement and main code is close to 1:1 (core 654 source files vs. 561 test files, app 1040 vs. 627); CI four-way parallelization takes about 10 minutes.
- Complete translations in 13 languages ​​(5077 items, 0 missing), both plural forms and RTL are correct.
- Basically, all writes are performed atomically (`C/workspace/AtomicFiles.kt`), and files with bad reads will be isolated.
- Tablets, folding screens, edge-to-edge, predictive return, and dark modes have all been processed; front-end service types are complete; native libraries are aligned to 16KB.
- Among the four adapters of the dialogue model, there is basically no special judgment according to the model name, and the capabilities are unified `Capabilities`.
- There are no TODO and FIXME in the main code, and there are no placeholder items in the interface.

The shortcomings are concentrated in four places: externally released packages and processes, failure paths for model calls, inconsistencies in peripheral capabilities such as lock screen and injection model adaptation, channels and voice.

## First batch: Urgent, small changes

| # | Problem | Location | Practice | Workload |
|---|---|---|---|---|
| 1 | All tool calls in real-time voice calls are rejected (#1192) | `A/calls/VolcRealtimeClient.kt:479,733,537` | See 6.1 | Medium |
| 2 | OpenAI reading model 2027-01-06 offline (#1097) | `A/voice/model/ProviderVoiceOffers.kt:74`, `VoiceVendors.kt:212` | See 6.2 | Small to medium |
| 3 | The release document has expired. If you follow the instructions, the package with debugging signature will be issued | `.github/CONTRIBUTING.md:79`, `CONTRIBUTING.zh-CN.md:79` | See 1.3 | Small |
| 4 | The output upper limit of the Anthropic protocol is hard-coded when the protocol is not open to thinking 4096 | `C/model/AnthropicModel.kt:64,384` | See 2.1 | Medium |
| 5 | One frame of bad data in the stream ends the entire task | `C/model/ModelError.kt:103` | See 2.2 | Small |
| 6 | Failure to unlock non-WeChat channels prompts "Check WeChat settings" | `A/task/RunPhoneStage.kt:318` | Copywriting with channel name parameters | Small |
| 7 | The backup exceeds 128MB and the entire copy cannot be exported | `A/backup/BackupEngine.kt:122,126` | Exclude `runs/*/screens` and `personal/replays` first | Small |
| 8 | Two APK workflows point to deleted branches; 5 Python tests are not included in CI | `.github/workflows/test-apk.yml`, `mika-test-apk.yml`, `ci.yml:63-73` | Delete one and the other only leaves manual triggering; the test is connected to cli job | small |

## 1. Release package and project infrastructure

### 1.1 Release package is not open R8

- Evidence: There is no `minify`, `shrink`, or `proguard` in `app/build.gradle.kts`. The arm64 release package is 144,424,394 bytes, including dex 58.7MB (uncompressed storage), rootfs 60.7MB, sherpa 9.3MB, and resources.arsc 7.3MB. There are 46,228 classes in dex, and Claire has 23,563 classes.
- Impact: Download and in-app updates are both 144MB; Compose is not optimized for R8.
- Method: `release` opens `isMinifyEnabled` and `isShrinkResources`, and adds `app/proguard-rules.pro` (kotlinx.serialization, protobuf-lite, Shizuku, AIDL, sherpa JNI, ML Kit). First, the real phone returns on the `perf` package. `assemblePerf` was added to CI's app job, and now CI does not compile release variants at all.
- Workload: Medium. How much can be saved is speculation, dex is estimated to be reduced by more than half.

### 1.2 Directly enter large files into git

- Evidence: `app/src/main/assets/runtime/rootfs.tar.xz` has 6 historical versions (31MB increased to 60.7MB); `.git` 470MB; `app/libs/sherpa-onnx-2.0.3-static.aar` 40MB; no LFS. `ci.yml:101`'s comment also says "31MB rootfs".
- Impact: Each time the running environment is rebuilt, another 60MB will be added; `pipx install git+…#subdirectory=companions/mika` will also need to pull these when installing pure Python CLI.
- Method: Download and cache from GitHub Release by `tools/sandbox/sources.lock` or check value when building. The same approach has been adopted for offline voice packages (`tools/voice-models/publish.py`).
- Workload: Medium.

### 1.3 Release process

- `.github/CONTRIBUTING.md:79` and the Chinese version still say "the release package is built with the `perf` build type"; it has actually been changed to `assembleRelease` plus the release key (`docs/dev/release.md`). If you follow the same documentation as before, a debug-signed package will be issued, and old users will not be able to overwrite and upgrade it.
- `release.py` and `test_release.py` used for release are in `.claude/skills/mika-release/`, while `.gitignore` ignores `.claude/`. It only exists on one machine and does not enter CI for testing.
- Method: Move the script and test to `tools/release/`, leaving only the judgment and calling the skill; the steps of `release.md` point to the script; delete the CONTRIBUTING paragraph and change it to a sentence pointing to `release.md`.
- Workload: small.

### 1.4 Installation blocked (#1085, #1051)

- Evidence: The two issue report versions are 0.1.52 and 0.1.53, and there is no label or reply. 0.1.54 and earlier were signed with the debug certificate, and the release key was changed in 0.1.55. The list also declares SMS permissions, accessibility, and notification monitoring. The FAQ and README have no instructions.
- Method: Ask the reporter to try again with 0.1.55 or above to confirm whether the debugging certificate is the main cause; add "Use computer `adb install` when stopped" to the Chinese and English FAQ and release notes templates; appeal to Play Protect with a package signed by the release key (submitted externally, done by the maintainer himself).
- Workload: small. The specific reason for the interception is speculative.

### 1.5 The dependency is old and there is no automatic update.

- Evidence (`gradle/libs.versions.toml`): AGP 8.7.3 (the highest officially supported compileSdk is 35, the project uses 36), Compose BOM 2024.12.01, activity-compose 1.9.3, serialization-json 1.7.3, okhttp 4.12.0, Gradle 8.11.1. There is already a patch for the old BOM in `app/build.gradle.kts`. No dependabot or renovate.
- Method: Manually upgrade AGP, Gradle, and Compose BOM; add `dependabot.yml` (gradle and github-actions, merged weekly, by group). okhttp 5 is released.
- Workload: Medium.

### 1.6 Device test only compiles but does not execute

- Evidence: `ci.yml:101-103` only runs `compileDebugAndroidTestKotlin`. androidTest has a total of 208 files and 31,204 lines, of which about 101 are pure interface tests of the `createComposeRule` class. 199 submissions have been made to androidTest in the last 30 days.
- Method: Add a simulator job (API 34 or 35), only run the Compose test under `*/ui/*`, and use annotations to exclude real machine use cases. Put nightly first or just run it on main.
- Workload: Medium. The first run may expose a batch of invalid use cases (speculation).

### 1.7 CI does not run Lint

- Evidence: There is no `lint` in the four workflows; `app/lint.xml` only has one rule turned off.
- Method: add `:app:lintDebug` to app job, first generate `lint-baseline.xml` frozen stock. detekt and ktlint are not added now.
- Workload: small.

### 1.8 Others

- **Real time test**: `StepTimerTest.kt:16-34`, `LegacySseMcpClientTest.kt:219,251` (sleep 10 seconds), `NoticeFeedDispatcherTest.kt:300`, `RemoteConversationReaderTest.kt:28`. Only change these four places and inject the clock. Small.
- **Packages with fewer tests**: app's `teach` (8 files to 1 test), `skills`, `telegram`, `slack`, `discord`, `assistant` (0); core's `general`, `export`, `assembly`. The three channel packages have the same structure, so write a common set of channel contract tests. middle.
- **No results left in the evaluation**: `eval/README.md` stipulates that the results will not be entered into the warehouse, and no summary of any run can be found in the docs. Add a ledger containing only numbers (date, submission, model, number of passes, time taken, cost) under `eval/`. Small.
- **Supporting program version**: `companions/mika` version is fixed at 0.1.0, written in two places; CLI is only tested on ubuntu plus Python 3.12, but states that it supports 3.10 and Windows; relay has no version and pre-built image. Version changed to single source, CLI testing and feishu's matrix. middle.
- **Issue Template**: Only `device-report.yml`, no bug template and `config.yml`. #1180, #293 Such empty reports cannot be stopped. Small.
- **Warehouse hygiene**: `docs/design/prototypes` 98MB; `openspec/` 109 files, 6.7MB, untouched after 11-25; `docs/dev/` contains one-time documents with dates (two triage, `flashphone-*`, `miniapps-acceptance-*`); `docs/backup-export-import.md`, `docs/granted-folders.md` are not paired in Chinese and English. Small.

## 2. Core runtime

### 2.1 The model "maximum output" is not modeled

- Evidence: `C/model/AnthropicModel.kt:64,383-385`, `DEFAULT_MAX_TOKENS = 4096` when not thinking. `maxOutputTokens` in the task is null, and only the connection test passes the value. `OpenAiCompatModel` and Gemini do not issue caps. Each `models/catalog.json` model has only four fields: c, r, t, and v. `C/agent/AgentLoop.kt:622-628`: The truncated tool call ends the task after 3 consecutive calls.
- Impact: When using the Anthropic protocol and not thinking, long answers and large parameter tool calls (writing files, saving small applications) are truncated and the task fails. Other protocols rely on server defaults, and behavior varies by service provider.
- Method: Add the "Maximum Output" field to the directory, and the four adapters are taken from the same place; the output of `ContextLimits` is reserved with the same number; bypass calls (judgment intention, judgment outcome, summary) are covered together.
- Workload: Medium.

### 2.2 If response parsing fails, no retry or backup will be performed.

- Evidence: `C/model/ModelError.kt:103-108`’s `transient` only includes current limiting, network, disconnection, 5xx, and agent unreachability. `BadResponse` ("The streaming response is not valid JSON" "The streaming response has no content") is not among them. `AgentLoop.kt:559-565` model exceptions will be terminated.
- Method: If the format in the stream is wrong or the empty stream is returned, you can try again. If the retries are exhausted, switch to backup. Non-streaming deterministic format does not match and still does not retry. Change the four adapters together.
- Workload: small.

### 2.3 The content read after compression is lost

- Evidence: `C/agent/ContextCompressor.kt:285-295` only retains one line of action and ending for each step; the text of the `:212` model is not retained. `C/agent/HistoryPruner.kt:38,157` wrote `obsIds`, but it was not consumed anywhere. `SpeedFlags.kt:11`'s `structuredCompaction = false`, and its `FACT_KEYS` also only have currentApp, url, and path.
- Impact: Long tasks such as page-by-page collection, price comparison, and list sorting require either re-reading after compression or compilation based on impressions.
- Method: When folding, leave the key points of each step according to the budget, or provide a read-only tool to retrieve the original text by pressing `obsIds`. `structuredCompaction` is enabled by default after completion, or deleted.
- Workload: Medium.

### 2.4 Parallel tool calls only execute the first one

- Evidence: `C/agent/AgentLoop.kt:119-120`; `C/agent/ReplyCalls.kt:32-40` and the rest return to `parallel_tool_call_skipped`. `parallel_tool_calls` or `disable_parallel_tool_use` cannot be found in core.
- Impact: When the model issues read-only calls in parallel by default, each round of output is wasted and then reissued.
- Method: First send the parameter to turn off parallelism on the supported protocol (small); better yet, read-only calls that do not occupy the screen are executed side by side in the same round (medium).

### 2.5 Inconsistent handling of "Content Rejected"

- Evidence: `GeminiModel.kt:338-343` non-streaming throws `ContentRefused`, `:412-416` falls to `Other` streaming. `OpenAiCompatModel`'s `content_filter` and `AnthropicModel`'s `refusal` all fall to `Other`, and they become empty replies and try again.
- Method: The streaming and non-streaming paths of the four adapters are uniformly mapped to `ContentRefused`.
- Workload: small.

### 2.6 There are two sets of backup implementations

- Evidence: `C/agent/FallbackChatModel.kt:20-74` is used by the front desk, only the next one is replaced, and there is no retry and current limit waiting; `A/frontdesk/DeskModel.kt:40-44` does not even have this layer when there is only one model.
- Impact: The front-end dialogue will report an error once it encounters 429, and the same error in the task will be retried.
- Method: Draw the "temporary error retry and backup" in `ModelCaller` into a shared package.
- Workload: Medium.

### 2.7 There are too many model calls outside the main loop

- Evidence: `AgentLoop.kt:577-592` is judged one more time before calling the non-reference tool, and the main model is asked again without tools during discussion; `A/task/RunTeardown.kt:114-117` is judged for every successful outcome, and pure question and answer is also judged.
- Method: Only decide the ending when the task is done; use the text in the first reply when discussing the change of judgment.
- Effort: light to medium. The proportion of costs has not been quantified.

### 2.8 Dead code and half-wiring

- `C/model/CircuitBreaker.kt` (about line 141) has no reference in the main code.
- After `reviewFinalAnswer = false`, the second half of `C/safety/verify/Verifier.kt` (line 317), `C/agent/AnswerReview.kt` and `AgentLoopFinish.conclude` cannot be found in the product, and `Verifier(` is only constructed in the test. `Grounding` and `EvidenceLedger` are still in use.
- Method: Delete it, or write it into roadmap as an item to be restored and specify the restoration conditions. Small.

### 2.9 Others

- **Illegal tool parameter JSON in history**: Anthropic and Gemini are replaced by `{}`, OpenAI compatible and Responses are returned as they are. On a service provider with strict verification, every subsequent request may get 400 (speculation). Repair it before putting in the adapter. Small.
- **Task cost is only implemented for DeepSeek**: The fields in `C/model/usage/DeepSeekPricing.kt`, `RunEvent.kt:271`, and `RunMetrics.kt:67` are called `deepSeekCost`. Change it to the general "Price List plus Usage". middle.
- **The single-step action of the model has no total time limit**: `actionCapMs = null` of `C/action/Origin.kt:75,80`. Give a loose value and the timeout copy is already there. Small.
- **Recalculate the entire context estimate on each attempt**:`ModelCaller.attemptMember`. System prompts and tool tables are cached by content. Small, time-consuming and unmeasured.
- **If the lightweight model reply is rejected, the entire response will be invalidated**: Adapt according to the rejection rate within the run. Small, first count the rejection rate from the running records.
- **Structure**: `AgentLoop` has more than 40 construction parameters; `A/task/TaskRun.kt:649` has been forced to disassemble the function by the ART validator. Collect parameters into several groups according to responsibilities. middle.

## 3. Adaptation of model and system version

Open issues are classified by root cause:

| root cause | issue | description |
|---|---|---|
| The shell identity was debugged and downgraded by the security switch | #1107, history #622, #789, #278, #430 | Return key failure, recovery permission failure, and write security setting failure are all in the same category |
| Lock screen credential page identification | #1083, history #307, #453, #570, #337, #834, #881, #1055 | Each time you press a system to add a rule |
| The call audio is occupied by the system | #870 | Currently there are only post-event prompts |
| Report insufficient information | #283, #291, #293, #80, #1180 | #1180, #293 are not actually compatibility issues |

### 3.1 Keystroke injection is not recognized when rejected by the system

- Evidence: `A/cap/phone/shell/ShellInputOps.kt:36-45` captures all exceptions and only logs them, without distinguishing between "rejected" and "no window to accept". #789 contains the original text of `SecurityException … requires INJECT_EVENTS`. The `A/cap/phone/a11y/ScreenActions.kt:155-162` return key has only two levels of retreat. `A/cap/phone/setup/ShellGrantHints.kt:17-22` knows the switches of Xiaomi series and OPPO series, but they are only used when restoring permissions fails. `docs/setup-guide.md` does not mention these two switches.
- Impact: Return key, `phone_press_key`, rhythmic sliding, and pasting of self-drawn input boxes are all injected. There are accessibility gestures for tapping and normal swiping, so the self-check only sees back failure.
- Method: The assistant classifies the injection rejection as a single result and brings it back; the self-test and `phone_diagnose` explain it clearly; the assistant checks it once after getting up. If it is rejected, go to the settings page to "turn on the debugging security switch". For brand adaptation, reuse the `ShellGrantHints` watch and add vivo series, etc. If it is not recognized, a general prompt will be given.
- Workload: Medium. The root cause is speculation (the evidence is strong). First turn on and off this option on a Xiaomi machine for comparison. The previous two rounds of fixes based on the "button routing" hypothesis were not resolved.

### 3.2 The lock screen does not support patterns and recognize hard-coded resource names.

- Evidence: `A/device/KeyguardFields.kt:14` only recognizes the `com.android.systemui:id/` prefix; `C/device/DeviceAccess.kt:13`’s `CredentialKind` only recognizes Pin and Password.
- Impact: For mobile phones with pattern lock screen, scheduled tasks and remote tasks will be `unsupported_keyguard` when the screen is locked.
- Method: Fill in the pattern (directly inject a stroke into the pattern area of ​​SystemUI). The recognition is changed from the resource name prefix to a set of common features such as "package, password logo, and numeric keyboard geometry of the lock screen focus window". The resource name is only a bonus. The toggle button on the biometric priority page can be used to give known entrances to the system.
- Workload: Medium to heavy. User #1083 also mentioned that "after the update, the lock screen is no longer unlocked." It may be that he has returned in the near future, so I will follow up separately.

### 3.3 Lock screen operation is not available on Android 12, and there is no explanation on the interface

- Evidence: `A/cap/phone/shell/ShellService.kt:740-752` does not have a trusted screen mark for Android 13 or below; `A/device/AndroidDeviceAccess.kt:55,92,186` returns `api_below_33` after unlocking; `A/device/ui/DeviceAccessSection.kt` and `A/task/ui/ScreenOffSetup.kt` have no version judgment.
- Method: According to the system version, "This phone cannot run automatically when the screen is locked" will be displayed truthfully, and users will not be allowed to save unused credentials; the FAQ will make up for the differences.
- Workload: small.

### 3.4 Vendor identification is scattered and there is no device file layer

- Evidence: `DeveloperOptionsProfiles.kt`, `ShellGrantHints.kt:25`, `A/calls/CallAudioConflicts.kt:15,35`, and `A/voice/SystemSpeech.kt:152` each maintain a list such as `xiaomi/redmi/poco`; there is no device file layer in the core. The header of the self-test report only has the manufacturer, model, and Android version, but does not have the system skin name and version, but `DeveloperOptionsProfiles.kt:97-140` can already read it.
- Method: Put a purely logical `DeviceProfile` (manufacturer family, system skin name, major version) under `C/device/`, and it will not be recognized as `Generic`. The above points have been changed to check it, and a line of ROM is added for self-test and diagnostic information.
- Workload: Medium.

### 3.5 Manufacturer backend control

- Evidence: There is only one general prompt (`capsule_settings_background`) in the entire warehouse; the battery only checks the original whitelist. On a system with its own backend management, if the self-check "Permissions" item passes, processes, startup broadcasts, and alarm clocks may still be blocked.
- How to do it: use the results to infer. When it was started for the first time after booting, it was found that the boot broadcast did not run and the alarm was triggered much later than scheduled. It was judged that "the background is restricted by the system" and gave guidance. According to the manufacturer's jump to the "Auto-start, background running" setting page, the return application information page cannot be opened.
- Workload: Medium.

### 3.6 Self-test

- Three items are missing: injection channel, recovery ability (whether `WRITE_SECURE_SETTINGS` is in effect), and whether the lock screen method is within the supported range.
- Failure details are not enough: actions only report "back failed", and the actual channel is only in the assistant logcat; virtual screen failure only reports the exception class name; the return test follows the Chinese input and is interfered by the input method status.
- When there is no trusted screen (return to ordinary virtual screen), no notification is given: directly write `trusted yes/no` in the self-test "virtual screen" item.
- There are about 130 hidden interfaces in the assistant that reflect their own retreats, and there is no summary: maintain a capability table (available, standby, unavailable), self-test and diagnostic output.
- Workload: small to medium.

### 3.7 Others

- **Virtual screen size is taken as the main screen at the moment of opening the screen**: `A/task/PhoneRuntime.kt:278-281`. When the task starts, the phone is held horizontally, and the vertical screen app on Android 12 and 13 is pulled into a horizontal screen; when the folding screen is unfolded, the large screen layout is used, which is inconsistent with the learned path. The built-in screen size is standardized to be vertical, and large-screen devices use mobile phone proportions by default. , the impact on success rate is speculative.
- **Huawei and Hongmeng 4 do not have wireless debugging entrance**: `DeveloperOptionsProfiles.kt:139` falls into the aosp file, and it takes 45 seconds to activate the card on the computer. If you can't find the switch, immediately start the computer and use Shizuku. Small to medium.
- **The version range of developer option assistance is hard-coded**: `DeveloperOptionsProfiles.kt:108-134`, new major versions automatically lose assistance, and OxygenOS does not have it directly. If it is out of range, first click on the latest version of the file to try. Small.
- **Call audio conflict only recognizes Xiaomi**: `A/calls/CallAudioConflicts.kt:13-16`. When it fails, "uplink device is empty" and "occupied" are divided into two conclusions. The former automatically changes to the redirection mode; the "one-way" judgment is moved forward to the two-way audio confirmation step. middle.
- **Wrong package for non-arm64 devices**: README and release notes put general packages first. Small.

Each brand specifically adapts to the current situation:

| Brand/System | Developer Options Guide | Debugging Security Switch Prompts | Call Audio Prompts | Backstage Guidelines |
|---|---|---|---|---|
| Original Android, Pixel | Yes | Universal | Universal | None |
| Xiaomi, Redmi, POCO | Yes | Yes | Yes | No |
| OPPO, OnePlus, realme | Yes (OxygenOS no) | Yes | Universal | No |
| vivo, iQOO | Yes | No | Universal | No |
| Glory | Yes | None | Universal | None |
| Samsung | Yes | No | Universal | No |
| Huawei, Hongmeng 4 | None | None | Universal | None |
| ZTE, Nubia, Meizu, Motorcycle, Transsion, etc. | None | None | Universal | None |

## 4. Diagnosability, storage and backend

### 4.1 No crash records

- Evidence: `UncaughtExceptionHandler` and `ApplicationExitInfo` cannot be found in the entire warehouse. The automatic pull-up entrances include channel keep-alive, MCP, incoming call standby (all `START_STICKY`), barrier-free rebinding, and assistant pull-up. Only the assistant side has limited flow.
- Method: Install the global handler and write the stack to `files/crash/`; read `getHistoricalProcessExitReasons` at startup and add ANR, native, and low memory; use the same record to count, skip `channels.ensureRunning`, `proactive.start`, and `mcp.ensureRunning` if they crash continuously in a short period of time; and proceed to `DiagnosticsCollector`. This also fills the gap in roadmap known issue number 2.
- Effort: light to medium.

### 4.2 Official version users cannot export failed task records

- Evidence: `A/task/ui/RunTimelineScreen.kt:213` only has "Export usage records"; `mirrorToExternal` is only under DEBUG; `tools/pull-logs.py` can only read the separately installed logs package; diagnostic information only contains summaries of the last three runs.
- Method: "View process" and "Export this record", reuse the desensitization of `RunStore.copyTo` and `C/remote/RunRecordExport.kt`, make a zip and share it with the system.
- Workload: Medium.

### 4.3 Failure is swallowed silently, and the log is only entered into logcat

- Evidence: `runCatching` 1548 places, of which 321 do not see the results; `Log.*` 399 places only enter logcat; there is no file log.
- Method: Do not change one by one. With the addition of in-process ring logs, hundreds of recent warnings and errors regularly fall into `files/logs/` and are brought out with export and diagnosis.
- Workload: small.

### 4.4 Backup

- **128MB upper limit and the entire amount is entered into the memory**: `A/backup/BackupEngine.kt:126,173,196,448`; the import also reads the entire ZIP into a byte array. First exclude large reproducible directories (Item 7 of the first batch), and then change to file-by-file streaming. middle.
- **Import without checking the App version**: `appVersionCode` is recorded in the list, but it is useless when importing. If the version is higher than the current version, it will be rejected and prompted to upgrade first. Small.
- **Scope Gap**: `app_webview` (built-in browser login state), `databases/` are not backed up, and the document is not written. Add an explanation. Small.
- **Encrypted files are registered by two manual tables** (`BackupEngine.kt:96-119`, `BackupPrefs.kt:41-68`). Newly added encrypted storage missing registration will be included in the package in ciphertext. Add a single test to check the Keystore alias collection. Small.
- **Background writing did not stop after recovery**, and old data may be written back (speculation). End the process directly after the import is successful. Small.

### 4.5 As the amount of data increases, it will inevitably become slower.

- **Full rescan of conversation list**: `A/chat/ConversationStore.kt:174-198` reads about 8 side files each time the directory is listed, and each conversation is locked throughout the process; `A/chat/ui/ChatWithDrawer.kt:255` triggers any writing of the conversation. There are `CapsuleThreadOps.kt:37`, `ChatConversationOps.kt:106,269`, `ProjectDeleter.kt:70`, and `ConversationStore.kt:512,603,384,987` for the same reason. Method: Maintain an in-process summary table in the store, and write operations update it in place. middle.
- **The delivery and sub-task ledgers only increase but not decrease**: `A/task/FileOutboxStore.kt:86` and `FileChildRunStore.kt:23` are completely rewritten and fsynced every time the status changes; similar problems have been fixed with `retainRecent` (`FileRunStateStore.kt:128`) when running the ledger. Apply the same function. Small.
- **Single conversation changes the entire read and write each time**: `ConversationStore.kt:900-918,946`; Read and write two handwritten field tables (about 30 fields), no version number. First replace the two handwriting tables with a single codec of `@Serializable`. middle.
- **The running records are only kept according to the "last 30 times"**: `A/record/RunStore.kt:51`. Users who have a lot of messages on the channel will log out within a day, and users who have many mobile tasks may have hundreds of MB. Change to the width plus the upper limit of bytes based on the number of days and times, and use the same set of quotas as Trace. Small.

### 4.6 Others

- **No storage usage overview and unified cleanup entrance**: The upper limit of each workspace in the sandbox is 4GiB, and WebView data can only be cleared in the built-in browser. The "Backup and Data" page adds a list summarized by directory, each with ready-made cleanup actions. middle.
- **Affiliated services will not be automatically restored after the App is updated**: `MY_PACKAGE_REPLACED` is not in the list. Add the same receiver and follow the same path as booting. Small, the actual impact needs to be verified on a real machine.
- **No metrics for cold start**: `A/MikaApp.kt:760-813` There is a series of simultaneous disk reads and decryptions on the main thread. Add the measurement first, and then decide which items to move when the data is available; `sharedDrafts.cleanup()` can directly move into existing IO blocks. Small.
- **There is no CPU lock for off-screen channel monitoring** (speculation): Add it to the real machine verification list first.

Data storage summary table:

| Data | Location | Format | Backup | Cleanup |
|---|---|---|---|---|
| Dialogue | `files/conversations/` | Plain text JSON plus about 12 kinds of side files | Yes | User deleted |
| Service provider and key | `files/settings/` | JSON, key AES-GCM | Yes | None |
| Other Settings | `shared_prefs/` About 40 | XML | Yes | None |
| Memory, image | `files/memory/` | Whole file AES-GCM | Yes | Clear in settings |
| Running records | `files/runs/<id>/` | JSON, JSONL, JPEG | Yes | Last 30 times |
| Running, delivery, subtask ledger | `files/*-v3.json` | JSON entire rewrite | Yes | Leave 500 entries for runs; the other two are none |
| Detailed Trace | `no_backup/harness-traces` | protobuf | No | 100MiB Quota |
| Mini application | `files/miniapps/` | File plus SQLite | Yes | User deletion |
| Computer task receipt | `databases/` | SQLite | No | By time and number of items |
| Sandbox | `files/sandbox/` | Files | No | 4GiB limit per workspace |
| Offline voice package | `files/voice-models/` | Model file | No | Manage in settings |
| WebView data | `app_webview/` | Chromium | No | Built-in browser clearing |

## 5. Interface and multi-language

### 5.1 The reason for task failure is the hard-coded Chinese in the core

- Evidence: `C/agent/StopRules.kt` has multiple `TaskState.Failed("Chinese...")`; `C/model/ModelError.kt` 16 Chinese messages. `A/chat/ui/ChatReduce.kt:111` is put into the failed state as it is, and `ChatCards.kt:178` is displayed directly. `A/task/TaskFailureCopy.kt` only recognizes one `FailureCode.ModelRateLimited`, and the rest `null -> return state`.
- Impact: Under 12 non-Chinese interfaces, failure cards, suspended capsules, and front-end results are all in Chinese.
- Method: Complement each situation of StopRules and ModelError with `FailureCode` enumeration (with parameters), and replace them uniformly in `localizeTaskFailure`.
- Workload: Medium.

### 5.2 AI phone operation feedback and ending reasons

- Evidence: About 208 lines of Chinese under `A/calls/` are in `ok()`, `fail()`, `report()`, `CallProblem()`; `A/calls/ui/CallSettingsScreen.kt:468,339` is displayed directly. Call logs only have 10 constants that change languages. `A/personal/PersonalRuntime.kt:44-83` similar.
- Method: The result contains resource id or enumeration code plus parameters; the code is stored in the record without copywriting, and the old records are saved according to the existing constants.
- Workload: Medium to heavy, mechanical.

### 5.3 Four sets of interface text extraction methods coexist

- Evidence: The right path is `stringResource`, `tr()`; there are also `A/ui/ToolLabels.kt:21` (about 120 "Chinese label corresponding resources"), `localizedCallResult`, and `PersonalSystemText`. The three sets rely on "Chinese original text as key", and core will return to Chinese when changing a punctuation interface.
- Method: Provide stable keys (tool name, enumeration code) on the core side, and search resources by pressing the app key. The original Chinese text is only for the bottom line. Do it with 5.1, 5.2.
- Workload: Medium.

### 5.4 Others

- **Open source license page description written in Chinese**: `A/about/ui/LicensesScreen.kt:36-42`. Move in `strings_about.xml`. Small.
- **The skill reading page has Chinese subtitles and icons**: `A/skills/ui/SkillReadingView.kt:54-60`. Skill drafts are segmented with fixed structure keys. Small to medium.
- **The Chinese prompt word of the call summary is to write the follow-up draft as "WeChat"**: `A/calls/CallSummaryGenerator.kt:97`, the English version is the common saying. Small.
- **Global components are not used in calls and other pages**: 67 places in `MaterialTheme.` for the whole app, 60 places in `calls/ui/`; 25 places in native `AlertDialog` (file library, plug-ins, calls), 138 places in `MikaDialog`; 11 places in native `OutlinedTextField`. Replace uniformly by category. middle.
- **The page is not in the `ui/` subpackage**: three pages in `proactive/`, two in `export/`, 11 under the `teach/TeachChip.kt`, `capsule/` root; Screen files in `DiagnosticsSheet.kt`, `ToolLabels.kt`, `ui/terminal/` and `ui/viewer/` under the `ui/` root. The activity registered in the manifest does not move. Pure move, a PR. Small.
- **`MikaRoot` single function 620 lines** (`A/ui/MainActivity.kt:533-1155`): The assembly of each Route is moved to its corresponding function package. middle.
- **Set the home page to directly read and write storage, 59 callback parameters** (`A/settings/ui/SettingsScreen.kt`): extract status holding classes by group. middle.
- **The "What Claire Knows" page comes with a set of cards and sub-page navigation** (`A/proactive/ProactiveLearnScreen.kt`): The lazy loading grouped cards are mentioned in `ui/components/`. Small to medium.
- **Export pop-up window single function line 445** (`A/export/ExportConversationDialog.kt:129-574`): Process extraction status holding class. Small to medium.
- **Form text in editing is `remember`**: lost after process recycling (speculation). This category is unified into `rememberSaveable`. Small.
- **8 time display hard-coded 24-hour format**: Make the format function of `A/task/ui/PlanTimeFormat.kt` globally shared. Small.
- **16 clickable icon touch areas are less than 40dp**: use `BarIconButton` and `FieldClearButton` uniformly. Small.
- **Four-shaped fixed entrance to the sector** (remainder of #1084): `A/capsule/CapsuleLauncher.kt:73,78`. Relax to 1 to 4. Small to medium.

## 6. Peripheral capabilities such as models, voice, and channels

### 6.1 Real-time voice tool calls are always rejected (#1192)

- Root cause A: `unresolvedAnonymousTurn` is only set to true in `A/calls/VolcRealtimeClient.kt:479,733` and is not cleared; `:537` goes into `hasUnresolvedPriorTurn`. After triggering once, the entire session will not be registered for transcription in every round, and `A/voicecall/VoiceCallRequest.kt:72` will directly reject it.
- Root cause B:`VoiceCallRequest.kt:80` requires that the `words` given by the model is a substring transcribed by the service provider. The real-time model listens to audio. If the number writing and omitted words are different, it will be rejected.
- Similar paths: farewell judgment for operator calls (`A/calls/CallPcmBridge.kt:152`); same gate for front-end actuator (`C/frontdesk/DeskToolExecutor.kt:162,171,177`); unofficial OpenAI compatible address does not deliver the transliteration model (`A/calls/OpenAiCallProtocol.kt:22,46`).
- Method: mark settlement by turns; change `words` check to tolerate rewriting, or directly hand over the entire sentence to the tool for the current turn; use the same implementation for the three gates.
- Workload: Medium.

### 6.2 Voice model offline and manifest bifurcation (#1097)

- Evidence: `A/voice/model/RetiredVoiceModels.kt:9-11` handles the transcription and real-time, and the reading is not included in the table. The default reading is still `gpt-4o-mini-tts` (`ProviderVoiceOffers.kt:74`, `VoiceVendors.kt:212`, `A/voice/ui/VoiceServicesScreen.kt:583`). Gemini reads `gemini-2.5-flash-preview-tts` on `ProviderVoiceOffers.kt:77` and `gemini-3.8-flash-tts` on `VoiceVendors.kt:220`.
- Method: The default model only leaves one definition; the offline table supports "replacement without the same interface, switch to the system to read and prompt".
- Effort: light to medium.

### 6.3 Channels

- **Non-image messages are silently discarded**: All four inbound channels are discarded (`C/cap/wechat/WechatApi.kt:134-141`, etc.); outbound `A/task/ResultDelivery.kt:14` only recognizes image extensions. First, add a unified "Message type not supported, please reply" (small) in `ChannelInbox`; the size of the sent and received files is medium to large.
- **Only "Master initiates, returns result"**: Scheduled tasks do not have channelPeer (`A/task/TaskService.kt:192-200`); the only active exit `wechat_send_owner` is only available on WeChat; channel tasks cannot create scheduled tasks (`A/task/RunToolStage.kt:220-221`). Method: Generalize it to "send to the owner of the bound channel", use scheduled tasks to record the channel that created it, call summary, and proactively remind you to take the same exit. middle.
- **Inconsistent sending semantics**: Discord and Slack count all exceptions as failures, WeChat and Telegram count IO exceptions as uncertain; WeChat does not cut long text, and the other three companies each write a splitter; none of the four companies convert Markdown. The shared layer provides exception mapping, slicers with upper bound parameters, and format conversion. The first two items are small.
- **Messages in Discord and Slack during offline periods will be lost**: There is no interface to pull history. After reconnecting, press the last confirmed message ID to make up for it. middle.
- **The four channels are two sets of copies**: WeChat does not use the shared layer (private network monitoring and backoff limit is 30 seconds, and the other three channels are 60 seconds); Discord and Slack are more than 80% identical line by line; the shared layer `A/channel/` only has about 400 lines. The upper limit of images, handling of bad images, and images in reference messages are different. Merge the long connection base class, and the picture strategy is mentioned once. middle.
- **The source determines the ability into more than a dozen judgments**: 8 of `A/task/RunToolStage.kt` are `origin == RunOrigin.Ui`. A list of "sources to capabilities" is obtained, and which ones are released are determined by the maintainers. middle.

Channel function matrix:

| Function | WeChat | Telegram | Discord | Slack | Feishu (Computer Connector) |
|---|---|---|---|---|---|
| Send and receive text and pictures | Yes | Yes | Yes | Yes | Only text |
| Send and receive files and voice | None | None | None | None | None |
| Offline message collection | Yes | Yes | No | No | Unverified |
| Long message fragmentation | None | Yes | Yes | Yes | Yes |
| Task Progress | None | None | None | None | Partial |
| Commands | Stop only | Stop only | Stop only | Stop only | 5 |

### 6.4 External MCP connection

- **No recovery from failure in the middle**: SSE and stdio do not record "broken" after the read cycle ends, and each subsequent call waits for a full timeout (upper limit 600 seconds, 3600 seconds); Streamable HTTP does not re-handshake after returning 404; OAuth token is only refreshed once at the beginning of the task. The three types of transmissions use the same "connection status plus request headers for each request." middle.
- **The images, audio, and binaries in the tool results are only changed to placeholder text**: `C/cap/mcp/McpProtocol.kt:51-64`. Write to the workspace uniformly and return the path. middle.

### 6.5 Computer connection

- The capabilities of MCP and CLI are not equivalent: CLI has attachment uploading, result file downloading, and record exporting, but MCP does not; MCP has wake-up unlocking, calling, and small application tools, but CLI does not.
- The meaning of the return field of cancellation is opposite: MCP returns `cancelled`, HTTP returns `accepted`.
- Task ownership is tied to the token: after the token is changed on the LAN, all the old tasks will get 404, and the USB will be migrated.
- Exporting a gateway path exceeding 1MiB will result in 502.
- Method: Two adapters are completed item by item facing `RemoteTaskService`, the attribution rules are unified, and the blocks are exported. middle.

### 6.6 Registration of model and voice

- **Two sets of text and voice registration**: The same Key needs to be matched twice. The only bridge, `ProviderVoiceOffers.kt:21-36`, is hardcoded into three different hosts. Changed to data-driven: The voice manufacturer declares which text default host it corresponds to. This is the true root cause of #1118. middle.
- **Inconsistent coverage of failed transfer**: The backup chain is only connected in the task and front desk; there are no one-time call points such as call summary, mini application, teaching Claire, and application classification. Let the return value of `modelFor` have its own backup chain. middle.
- **Real-time speech abstract semi-finished product**: The two dialects of Huoshan and OpenAI share `VolcRealtimeClient` and are distinguished by 34 `openAi` branches; there are two protocol enumerations. Split the event parsing of the OpenAI dialect into independent adaptation. Medium to large.
- **Voice backup**: There is a backup chain for whole segment recognition and reading aloud, but not for streaming recognition and real-time calls.
- **Special judgment based on model name prefix** (all in voice): `Transcriber.kt:159` (`gpt-transcribe`), `BailianProtocol.kt:40` (`qwen-audio`), `VendorStt.kt:141` (`qwen3-asr`), `VoiceVoices.kt:35` (`seed-tts-1`).
- **Manufacturer attributes are scattered everywhere**: Default, `AllowanceRoute`, `ProviderKeySites`, `tools/models/refresh-catalog.py`.

### 6.7 Others

- **The process can only be started manually from the interface**: `TriggerDefinition` has a small application field and no process field. Reuse small applications. middle.
- **Plug-in**: Manifest's `permissions` only verifies but does not link, `annotations`, `maxCostUnits`, and `author` have no reading point; the example `com.example.feishu/manifest.full.json` cannot be installed according to the current verification; the file name `persona.conf` is hard-coded on the details page; upgrading the entire directory replacement will lose the configuration changed by the user. Small to medium.
- **The interface is available but not wired**: `Delivery.Progress` has never been constructed; `ChannelInput.Confirm` and `Stop` have no channels generated; the budget of the MCP connector only deducts non-standard fields; `C/mcp/McpServer.kt` is only used for testing; `GroupLimits` and `raceReadOnly` of the model group are only saved and not executed. Add or delete items one by one.

## 7. Documentation

- **`docs/dev/architecture.md`**: 680 lines, 360,000 bytes, 32 lines exceeding 2000 characters, and the longest line is 13,142 characters; it has been submitted 111 times in the past 30 days. PR diff can't tell what has been changed, and changing the same line in parallel will inevitably conflict. Extra long entries are split into one line, and sections 6, 15, 16, and 19 are split into special documents. `DocsConsistencyTest` reads this file and adjusts it when disassembling. middle.
- **architecture does not match the code**: `:363` writes two connection methods (actually three); `:374` lacks `mika_steer_task`; `:77` exports only Markdown, JSON; `:171` writes four channels sharing the network layer (WeChat is useless); there are no plug-ins, personal assistants, and backup chapters.
- **`docs/features.md`**: Active abilities, personal assistants, plug-ins, Telegram, Discord, Slack, skills, model groups, environment variables, and dialogue exports are not written.
- **`docs/dev/roadmap.md:47`** also lists “chat channels other than WeChat” as future plans. There is no user documentation for the four built-in channels.
- **`docs/models.md`** does not have the user description and voice manufacturer list of the model group; `docs/cli.md` lacks export and page turning parameters.

## Things that need to be determined by the maintainer

- By default, OpenDesign Go and OpenCode Go are aggregation or subscription platforms, and are they consistent with the rule of "do not connect to transit platforms".
- Whether Android 11 is released: The threshold only comes from wireless pairing, and Android 12 is not required for computer, root, and Shizuku startup.
- What capabilities can be used by channels and timing sources?
- Check whether the relevant codes (`Verifier`, `AnswerReview`) have been deleted or left to be restored.
- `openspec/`’s fate.
- Whether the active ability takes the fail transfer of the model group (now only the top member is taken).

## Suggested order

1. First batch of 8 articles.
2. Three things about diagnosability (4.1, 4.2, 4.3): Only after these are completed can other problems be investigated on site.
3. Model failure path (switches of 2.1, 2.2, 2.5, 2.4): There will be less unnecessary failures in long tasks.
4. Two roots for model adaptation (3.1 injection, 3.2 lock screen) plus device file layer (3.4).
5. Release packages (1.1 R8, 1.2 large files out of the warehouse, 1.5 dependencies).
6. Multi-language code-by-code localization (5.1 to 5.3).
7. Channels (6.3) and compression retained content (2.3).
8. Other structural adjustments will be made as the relevant changes occur.
