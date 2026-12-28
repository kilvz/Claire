# Design spec: fall back to direct main-screen control when no virtual screen is available

Date: 2026-12-17
Status: pending (direction B chosen, not implemented for now)

## Intent and rationale

Phone operation currently depends heavily on "Claire's own hidden virtual screen": the app is launched on the virtual screen, accessibility reads the virtual screen's windows, and input is injected into the virtual screen. This virtual screen is only available on Android 12 (API 31) and above, and only when the shell can create a display as a non-root user (it requires trusted-display capabilities such as `ADD_TRUSTED_DISPLAY` and `OWN_DISPLAY_GROUP`). The result is:

- The app itself supports Android 10 (`minSdk 29`) as its minimum, but **Android 10 / 11 cannot run phone tasks at all** — `connectPhone` directly throws `TOO_OLD`.
- Even on Android 12+, under **Shizuku root mode**, UserService runs as uid 0 and still cannot create a virtual screen.

This feature removes the premise that "phone operation requires a virtual screen": the virtual screen is demoted to "use it if available, otherwise go straight to the main screen", so these devices can run phone tasks too.

## Goals

- F1 (option B): **any "virtual screen creation failure" automatically falls back to main-screen control** instead of exiting with an error. Trigger scenarios include but are not limited to: ① SDK < 31; ② `ShellService.createDisplay` returns -1 both times (trusted / non-trusted); ③ root-Shizuku cannot create a display.
- In main-screen mode, launch the target app on the **main screen (default display `Display.DEFAULT_DISPLAY`)**, have accessibility read the main screen's windows and inject input into the main screen, and complete the task like traditional "auto-tapping the screen".
- Devices with a virtual screen behave unchanged (continue using the hidden virtual screen), with no regressions.

## Non-goals

- Do not remove the two switches "work on the virtual screen while locked / turn on screen and unlock" in this version (that is a separate matter; see the in-conversation analysis).
- Do not change the virtual screen mode's "hidden, non-intrusive, works with the screen off" experience — that is the primary path.
- Do not aim for main-screen mode to also "work with the screen off": when the main screen is off/locked, injected input is dropped by the system; the boundary of this path is screen on + unlocked.
- Do not do runtime dynamic switching for "the virtual screen works intermittently on the same device"; the fallback decision is made once at the moment of connecting the phone / creating the display.

## Anti-goals

- Do not silently take over the interface the user is currently using in main-screen mode: the fallback path must either clearly inform the user or follow the existing "move back / takeover" semantics.
- Do not apply virtual-screen-specific features (PIP preview, frame echo, the hidden virtual screen's mute / re-lock guard) to the main screen as-is — these semantics do not hold on the main screen and must be defined separately.
- Do not let main-screen mode surprise the user in terms of visibility: before starting, it must be clear that this is a mode that "will occupy your screen".

## Constraints

- Generic AOSP, no brand-specific special cases; keep the existing style of probing hidden APIs by capability and degrading on failure.
- Accessibility screen reading and input injection are already "parameterized by displayId" (see below); reuse them as much as possible rather than building a separate set.
- New strings must cover the existing 11 languages (or at least zh + en, with the rest left to the translation pipeline).

## Design

### Key touchpoints in the current implementation

- `Prerequisites.kt:73` `MIN_SDK = 31`; `Prerequisites.kt:95` reports `SystemTooOld` when below this.
- `RunPhoneStage.kt:131` `if (SDK_INT < MIN_SDK) throw PhoneUnavailable(TOO_OLD)` — this is the version gate.
- `RunPhoneStage.kt:158-169` `LazyAgentDisplay` lazily creates the virtual screen; on failure it retries or waits for `otherRunHasDisplay` to release the display.
- `ShellService.kt:97-114` `createDisplay`: first `trusted = true`, on failure drop the trusted flag and try `trusted = false`, and return -1 if both fail.
- `ShellDisplayOps.kt:16` `createVirtualDisplay`; `ShellDisplayOps.kt:47` comment "only launch on the virtual screen it created itself, so passing the wrong display id (such as the main screen) will not disturb the user" — launching on the main screen is currently **deliberately blocked**.
- `BuiltinShellManager.kt:234` root-Shizuku (uid 0) cannot create a virtual screen; `:416` `MIN_SDK = S`.
- `AndroidScreen.kt:64-72` reads the accessibility windows of the "Agent virtual screen" and operates on that screen.
- `ShellInputOps.kt` `injectTo(event, displayId, targetUid)` — input is already parameterized by display id.
- `ScreenInspect.kt:126` "`getWindowsOnAllDisplays` is available from Android 11; earlier versions only have the default display" — reading main-screen windows with plain `getWindows()` works on all versions.

### The two paths

1. **Virtual screen path (current)**: `AgentDisplay` / `LazyAgentDisplay` creates the display → `AndroidScreen` target = virtual screen `displayId` → launch the app with `ActivityOptions.setLaunchDisplayId(virtual screen)` → both screen reading and injection point to the virtual screen.
2. **Main-screen path (new)**: do not create a virtual screen → `AndroidScreen` target = `Display.DEFAULT_DISPLAY` → launch the app without `setLaunchDisplayId` (lands on the main screen) → screen reading uses `getWindows()`, injection points to the default display.

### Change sketch (to be refined during implementation)

- **Decision point**: unify the `SDK < MIN_SDK` gate in `connectPhone` and the `LazyAgentDisplay` display-creation failure (returns -1) into a single "screen target" decision: use the virtual screen or the main screen. root-Shizuku goes through the same decision (display creation always fails).
- **Screen target abstraction**: introduce a `screenTarget: Int` (virtual screen id or `Display.DEFAULT_DISPLAY`) for `AndroidScreen` / launch / injection, replacing the places currently hard-bound to the virtual screen id. `LazyAgentDisplay` only creates a display in virtual screen mode.
- **Launch side**: `ShellDisplayOps` currently rejects main-screen launches; main-screen mode must allow them (allow `startActivityAsUser` without `setLaunchDisplayId`, or with an explicit `setLaunchDisplayId(0)`), while keeping the check that does not interrupt the user when they are already using this app on the main screen.
- **Screen reading side**: main-screen mode uses the default display's windows; fall back to `getWindows()` when `getWindowsOnAllDisplays` is unavailable.
- **Main-screen-specific semantics**: the existing "moved to the main screen by the user / takeover / PIP / frame preview / mute and re-lock guard" all assume the task is on the virtual screen. In main-screen mode these must either be disabled or redefined on the basis that "the task is already on the main screen" — for example, the "moved away" check no longer holds (the target is already on the main screen), and "mute" must avoid muting audio the user is currently listening to.
- **Screen-on / unlock prerequisite**: before each step that touches the screen in main-screen mode, ensure the main screen is on and unlocked (otherwise injected input is dropped). This can reuse `TaskGate`'s lock-screen gate + the physical unlock chain, i.e. main-screen mode naturally falls back to the old "turn on screen and unlock" path.

## Verification

- JVM: `:core:test :app:testDebugUnitTest` all green; add unit tests for the decision / screen target (SDK decision, display-creation failure fallback, root fallback, launch / screen-reading target selection).
- Real device (user must be present): ① run a phone task end to end on an Android 11 or 10 device (open app → operate → wrap up), with the screen on throughout; ② an Android 12+ root-Shizuku device falls back to the main screen; ③ regression-verify that a device with a virtual screen uses the virtual screen and behaves unchanged. Fill the real-device results back into this document.

## Risks and mitigations

| Risk | Mitigation |
|---|---|
| Main-screen mode occupies the user's screen and causes surprise | Before starting in fallback mode, clearly warn that it "will occupy your screen"; no silent takeover |
| Main-screen mode conflicts with the "work with the screen off" semantics | Define the boundary clearly: main-screen mode requires screen on + unlocked and does not demand screen-off operation; only the virtual screen path supports screen-off operation |
| Large change surface, easy to regress the virtual screen path | Consolidate behind the "screen target" abstraction, choosing between the virtual screen id and `Display.DEFAULT_DISPLAY`; when a virtual screen exists, use the original logic and do not touch main-screen launching |
| Semantics such as "moved to the main screen / takeover / PIP / frame" do not hold on the main screen | Define separately or disable; do not replicate virtual-screen-specific hiding/echo in main-screen mode |
| Screen reading / injection capability differences on older Android (10/11) | Screen reading falls back to `getWindows()`, injection keeps using the Shizuku shell (works from Android 5+); probe each capability individually |
