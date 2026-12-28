# Suspension capsule fan-shaped entrance implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Click the capsule to expand a fan-shaped entrance along the edge (status/ask this screen/speak/typing/common tasks/hide). When there is an emergency, click the capsule to deal with it directly; the entrance can be changed and sorted in the settings.

**Architecture:** Added pure logic `CapsuleLauncher` (how to spell the entry, who to send it to, and what string to save as) and `ArcLayout` (where to place the button), both with single tests. `CapsuleController` has one more floating layer window, `arcWindow` draws a fan shape (`CapsuleArc.kt`), click to change to `CapsuleArcOps.kt`; the chat card opened at the entrance is specified with the new field `pinned` (it is a new conversation when there is a task in progress), and is not selected by `CapsuleCards.of`. Double-click (`DoubleTap`) to remove it. Add a page in the settings "Entrance after clicking on the capsule".

**Tech Stack:** Kotlin, Jetpack Compose, barrier-free floating layer (`cap/phone/a11y/OverlayHost`), SharedPreferences (`FeatureFlags`), JUnit4 (`app/src/test` local unit test), `app/src/androidTest` device use cases.

**Spec:** `docs/design/specs/2026-11-29-capsule-arc-launcher-design.md` (Prototype: `docs/design/prototypes/2026-11-29-capsule-launcher.html`, see A sector)

## Global Constraints

- No new permissions are required, no `SYSTEM_ALERT_WINDOW` is used; only one floating layer window (`OverlayHost.open`) is used for the fan shape, not one for each button.
- Double-click to remove: Click to expand the fan shape immediately, not waiting for `ViewConfiguration.getDoubleTapTimeout()`.
- When there is an emergency (`CapsuleKind.needsYou`) or `HandedOver`, click the capsule to take the photo to `expand()`, and the fan shape will not appear; when the fan shape is open, it becomes an emergency and the fan shape is closed.
- Fixed four default sequences: ask this screen, speak, type, and common tasks. Candidates: New dialogue, voice call, teaching Claire, opening Claire, a common task. The status entry and hiding cannot be changed or deleted.
- "Long press the capsule to speak directly" is enabled by default.
- Four fixed persons are sent to: when there is no task in progress (`CapsuleKind.active` does not count), it is the dialogue followed by the idle card (`loadIdle()`); when there is a task in progress, a new dialogue is opened (`CardView.Chat(null, fresh = true)`), and that task is not inserted. Long press to speak will not be affected by this, just proceed as you do now.
- Sector geometry (dp): button diameter 46; radius 124, span 150° for ≤5 inlets; radius 165, span 160° for 6 inlets. The angle of the i-th button (starting from 0, from top to bottom) is `θ = -span/2 + i·span/(n-1)`, the center of the circle is the center of the capsule, the button center is `x = cx ∓ cos θ·R` (stop on the right to decrease, stop on the left to add), `y = cy + sin θ·R`. The label is on the inside of the button, with a spacing of 8.
- Status entry copy (zh/en):
- `Watch progress · %1$s` / `See progress · %1$s` (`Running`, `Held`)
- `See results · %1$s · %2$s` / `See result · %1$s · %2$s` (`Done`, `Failed`, `Cancelled`, %2$s uses existing `capsule_done` / `capsule_failed` / `capsule_stopped`)
- `Look at the background webpage`/`See background page` (`KeptPage`)
- `See reminder · %1$d items` / `See reminders · %1$d` (`Notice`, use plurals)
- Entrance copy: Ask about this screen, Talk, Typing, Type, Common tasks (follow `recommendations_title`), Hide, New chat, Voice call, Teach Claire, Open Claire. Setting page title "Entrance after clicking on the capsule" / `Capsule shortcuts`, switch "Long press the capsule to speak directly" / `Hold capsule to talk`, "Automatically appear" / `Shows up on its own`.
- Add new strings to `res/values*/strings_capsule_launcher.xml`, all 13 languages ​​must be present (follow the method of `strings_capsule.xml`); `python3 tools/i18n/translations.py check` must be passed.
- Code comments and submission information are in Chinese; the submission information format is `feat(capsule): Question → Modification`. Branch `feat/floating-capsule` (already built); design documents, prototypes, and this plan are included with the first commit.
- New codes are put into `capsule/` and `capsule/ui/`, and no new top-level packages are opened.

## Review Focus

1. When the fan is open, the task becomes a task for you to handle (such as asking you to confirm payment) → the fan is closed immediately, and the capsule turns into an orange reminder. Click it to go directly to the card. (Task 4 test `urgentClosesTheArc`)
2. The "a common task" that was changed in the settings was later deleted → that grid returned to the default entrance at this location, with more than one sector and no collapse. (Task 1 test `deletedSavedTaskFallsBackToDefault`)
3. The capsule stops at the top or bottom of the screen, with 6 entrances → Each button is entirely within the range that can be moved, without pressing the status bar or navigation bar, and two adjacent ones do not overlap. (Task 2 tests `sixButtonsStayInsideNearTopAndBottom`, `adjacentButtonsDoNotOverlap`)
4. When there is a task running, click "Type" to send a sentence, then click Capsule → The task of the new dialogue and the original task are both there; the card is connected to the dialogue just sent to see the answer, and the original task has not been interrupted. (Task 5 test `typingDuringARunStartsANewConversation`)
5. Voice input is set to not used → There is no "Speak" in the sector, and the entrance in the settings will not be displayed. The other entrances will be arranged as usual, leaving no space. (Task 1 test `talkIsDroppedWhenVoiceIsOff`)

---

### Task 1: `CapsuleLauncher` entry list and storage method

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/capsule/CapsuleLauncher.kt`
- Test: `app/src/test/java/com/wangzan101/mika/capsule/CapsuleLauncherTest.kt`

**Interfaces:**
- Produces:
  - `enum class LaunchEntry { AskScreen, Talk, Type, Favorites, NewChat, VoiceCall, Teach, OpenMika, Saved }`
- `data class LaunchSlot(val entry: LaunchEntry, val taskId: String? = null)`: When `Saved`, `taskId` is the id of common tasks.
  - `sealed interface ArcItem`：`data class Status(val kind: CapsuleKind, val title: String?, val count: Int = 0) : ArcItem`、`data class Slot(val slot: LaunchSlot, val label: String) : ArcItem`、`data object Hide : ArcItem`。
  - `object CapsuleLauncher`：
- `val DEFAULT: List<LaunchSlot>`: four, see Global Constraints for the order.
- `fun parse(raw: String?): List<LaunchSlot>`, `fun format(slots: List<LaunchSlot>): String`: Save as `AskScreen,Talk,Type,Saved:<id>`; if it cannot be read, it is not 4, or there are duplicates, the whole copy will be returned to `DEFAULT`.
- `fun opensArc(kind: CapsuleKind): Boolean`: `needsYou` and `HandedOver` are false, the rest are true.
- `fun items(view: CapsuleView.Shown, statusTitle: String?, slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean): List<ArcItem>`: Status entry (not available for `Idle`; `count` for `Notice` is `view.count`) + four grids + `Hide`. A certain cell is `Saved` but `saved` does not have this id → replace the cell with `DEFAULT` at this position; `Talk` (including the replaced one) is removed when `canTalk` is false. `Slot.label` is a word for people to read (`Saved` uses a task title).
- `fun target(runs: List<CardRun>, idle: CardView.Chat): CardView.Chat`: One piece of `kind.active` is `CardView.Chat(null, fresh = true)`, otherwise `idle`.

- [ ] **Step 1: Write failed tests**

```kotlin
@Test fun defaultsAreTheFixedFour()          // parse(null) == DEFAULT == [AskScreen, Talk, Type, Favorites]
@Test fun formatRoundTrips() // parse(format(listOf(NewChat, Talk, Saved("t1"), OpenMika))) Return as is
@Test fun brokenStringFallsBackToDefault() // parse("AskScreen,Talk") / parse("Talk,Talk,Type,Favorites") / parse("x,y,z,w") both == DEFAULT
@Test fun urgentDoesNotOpenTheArc()          // opensArc(NeedConfirm/NeedTakeover/NeedAnswer/NeedStep/HandedOver) == false;Running/Done/Notice/KeptPage/Idle == true
@Test fun idleHasNoStatusItem() // view.kind=Idle → items are 4 Slot + Hide, 5 in total
@Test fun runningAddsStatusOnTop() // kind=Running, statusTitle="Book tickets for Saturday" → items[0] == Status(Running, "Book tickets for Saturday"), 6 items in total, and the last one is Hide
@Test fun noticeStatusCarriesCount()         // view.kind=Notice, view.count=3 → items[0] == Status(Notice, null, 3)
@Test fun deletedSavedTaskFallsBackToDefault() // slots[2]=Saved("gone"), there is nothing in saved → The 3rd slot is Type
@Test fun talkIsDroppedWhenVoiceIsOff() // canTalk=false → There is no cell with entry==Talk, 4 in total when Idle
@Test fun targetIsFreshWhileATaskIsActive() // runs one thing Running → Chat(null, fresh=true); only Done → idle as is
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleLauncherTest*'`
Expected: Compilation failed, `CapsuleLauncher` is undefined.

- [ ] **Step 3: Press the Interfaces above to write `CapsuleLauncher.kt`**

- [ ] **Step 4: Run the test to confirm it passed**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleLauncherTest*'`
Expected: PASS

- [ ] **Step 5: Submit** (the first submission, bring design documents, prototypes, and this plan)

```bash
git add app/src/main/java/com/wangzan101/mika/capsule/CapsuleLauncher.kt app/src/test/java/com/wangzan101/mika/capsule/CapsuleLauncherTest.kt docs/design/specs/2026-11-29-capsule-arc-launcher-design.md docs/design/plans/2026-11-29-capsule-arc-launcher.md docs/design/prototypes/2026-11-29-capsule-launcher.html
git commit -m "feat(capsule): Clicking on the capsule can only expand one card → first decide how to spell the fan-shaped entrance and who to send it to"
```

### Task 2: `ArcLayout` sector geometry

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/capsule/ArcLayout.kt`
- Test: `app/src/test/java/com/wangzan101/mika/capsule/ArcLayoutTest.kt`

**Interfaces:**
- Consumes: `DockSide`（`CapsuleDock.kt`）。
- Produces:
- `data class ArcSpot(val x: Int, val y: Int)`: button center, pixels, screen coordinates.
  - `object ArcLayout`：
    - `const val BUTTON_DP = 46`
    - `fun radiusDp(n: Int): Int`（≤5 → 124，6 → 165）、`fun spanDeg(n: Int): Int`（≤5 → 150，6 → 160）
- `fun spots(n: Int, side: DockSide, cx: Int, cy: Int, top: Int, bottom: Int, density: Float): List<ArcSpot>`: Calculate according to the formula of Global Constraints; then translate the whole up and down so that the upper edge of the top button ≥ `top` and the bottom edge of the bottom button ≤ `bottom` (if it cannot fit, `top` shall prevail). `top`/`bottom` are the upper and lower sides of `DockArea` after getting rid of the system bar.

- [ ] **Step 1: Write failed test** (density=3f, screen 1080×2400, swingable range top=120, bottom=2280, capsule center cx=1000)

```kotlin
@Test fun fiveAndSixUseDifferentRadius()       // radiusDp(5)==124, radiusDp(6)==165, spanDeg(5)==150, spanDeg(6)==160
@Test fun rightSideFansLeftward() // side=Right, cy=1200 → all spot.x < cx; the middle one is far left
@Test fun leftSideMirrors() // side=Left, cx=80 → each spot.x - cx == - (same input spot.x on the right - 1000)
@Test fun adjacentButtonsDoNotOverlap() // n=5 and n=6: distance between two adjacent centers >= 46*3
@Test fun sixButtonsStayInsideNearTopAndBottom() // cy=130 and cy=2270, n=6: each spot.y-69 >= 120 and spot.y+69 <= 2280
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*ArcLayoutTest*'`
Expected: Compilation failed.

- [ ] **Step 3: Write `ArcLayout.kt`**

- [ ] **Step 4: Run the test to confirm passing** (same command as above, PASS)

- [ ] **Step 5: Submit**

```bash
git add app/src/main/java/com/wangzan101/mika/capsule/ArcLayout.kt app/src/test/java/com/wangzan101/mika/capsule/ArcLayoutTest.kt
git commit -m "feat(capsule): The fan button will be cut off at the edge of the screen → mirror by pressing the edge and move the whole into the swingable range"
```

### Task 3: Access to portal settings

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/settings/FeatureFlags.kt` (next to the capsule items, about lines 384–440)

**Interfaces:**
- Consumes: `CapsuleLauncher.parse/format`、`LaunchSlot`（Task 1）。
- Produces (on `FeatureFlags`):
- `fun capsuleSlots(): List<LaunchSlot>`, `fun setCapsuleSlots(slots: List<LaunchSlot>)`, `fun capsuleSlotsChanges(): Flow<List<LaunchSlot>>`, key `CAPSULE_SLOTS`.
- `fun capsuleHoldToTalk(): Boolean` (default true), `fun setCapsuleHoldToTalk(on: Boolean)`, `fun capsuleHoldToTalkChanges(): Flow<Boolean>`, key `CAPSULE_HOLD_TO_TALK`, use existing `booleanChanges`.
- The writing method is as follows: `capsuleCardScale` group: `commit()`, `callbackFlow` + `distinctUntilChanged()`.

- [ ] **Step 1: Add these two groups** according to the writing method of `capsuleCardScale` / `capsuleHideAtEdge` (the logic has been tested in Task 1, no separate test is written here)

- [ ] **Step 2: Compile**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 3: Submit**

```bash
git add app/src/main/java/com/wangzan101/mika/settings/FeatureFlags.kt
git commit -m "feat(capsule): There is no place to save the fan-shaped entrance → note the order of the four cells and long press the talk switch"
```

### Task 4: Fan floating layer and click

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/capsule/CapsuleArc.kt` (sector-shaped Compose interface)
- Create: `app/src/main/java/com/wangzan101/mika/capsule/CapsuleArcOps.kt` (open, close, swing window)
- Modify: `CapsuleController.kt` (double-click the section in field, `capsuleWindowVisibility`, class comment), `CapsuleGestures.kt:19-56` (`tapCapsule`, delete `tap`), `CapsuleRender.kt` (`openWindows`, `hide`, `render`). The "Send Screen" custom operation for screen reading on the capsule (`onSendScreen`) is not a double-click, so leave it alone.
- Delete: `app/src/main/java/com/wangzan101/mika/capsule/DoubleTap.kt`, and use cases for testing `DoubleTap` in `ScreenSendTest.kt`
- Test: `app/src/test/java/com/wangzan101/mika/capsule/CapsuleWindowVisibilityTest.kt`, `CapsuleLauncherTest.kt` (plus `urgentClosesTheArc`)
- Test (device): `app/src/androidTest/java/com/wangzan101/mika/capsule/CapsuleArcTest.kt`

**Interfaces:**
- Consumes: `CapsuleLauncher.items/opensArc`（Task 1）、`ArcLayout.spots`（Task 2）、`flags.capsuleSlots()`（Task 3）、`MikaApp.recommendedTasks.tasks`。
- Produces (on `CapsuleController`):
- `internal var arcWindow: OverlayWindow?`, `internal var arcOpen by mutableStateOf(false)`, `internal var arcItems by mutableStateOf<List<ArcItem>>(emptyList())`, `internal var arcPage by mutableStateOf(ArcPage.Fan)`, `enum class ArcPage { Fan, Saved }` (`Saved`’s common task list for Task 5).
- `internal fun CapsuleController.openArc()`, `internal fun CapsuleController.closeArc()`, `internal fun CapsuleController.onArcItem(item: ArcItem)` (only `Status` → `closeArc(); expand()` and `Hide` → `closeArc(); actions.hideCapsule()` are connected in this task; the rest are connected in Task 5).
- Add `fun closesOnChange(open: Boolean, kind: CapsuleKind): Boolean = open && !opensArc(kind)` (pure logic, used in `render`) to `CapsuleLauncher`.
- `capsuleWindowVisibility(expanded: Boolean, cardOut: Boolean, closing: Boolean, arcOpen: Boolean)`: The capsule window is not visible when using `arcOpen`.
- `@Composable internal fun CapsuleController.ArcOverlay()`: Press `arcItems` to draw buttons and labels, the position is from `ArcLayout.spots` minus the upper left corner of the window; the status entrance uses the theme color background (green background when done), "Ask this screen" solid theme color, hidden the lightest; click outside the buttons → `closeArc()`; read each button under the screen `Role.Button`, the full text of the label is `contentDescription`, traverse in list order; `MikaTheme.reduceMotion` does not release the animation.

- [ ] **Step 1: Write failed tests**

```kotlin
// CapsuleWindowVisibilityTest
@Test fun capsuleHidesWhileArcIsOpen()   // capsuleWindowVisibility(false, false, false, arcOpen=true).capsule == false
// CapsuleLauncherTest
@Test fun urgentClosesTheArc()           // closesOnChange(true, NeedConfirm) == true;closesOnChange(true, Running) == false;closesOnChange(false, NeedConfirm) == false
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleWindowVisibilityTest*' --tests '*CapsuleLauncherTest*'`
Expected: Compilation failed.

- [ ] **Step 3: Change `capsuleWindowVisibility`, add `closesOnChange`, and run the test to PASS**

- [ ] **Step 4: Connect the sector window**
- `openWindows`: Add `arcWindow = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), ::closeArc) { ArcOverlay() }` after the card window; if it cannot be added, the whole group will be discarded just like the card window. Usually `setVisible(false)`. `hide()`, when the service is changed (starting with `render`), remove them together, `arcOpen = false`.
- `openArc()`: It is not necessary to read `loadIdle()`; use the `run.goal` line of the one mentioned in the capsule at the moment (`view.runKey` is opposite) to change it into `statusTitle`, spell `arcItems`; press the outer frame of `ArcLayout.spots` (add the label width and leave it on the inside. If the label width is not enough, press 160dp first Leave) the window, `setVisible(true)`, `arcOpen = true`, `syncWindowVisibility()`.
- `closeArc()`: `arcOpen = false`, `arcPage = ArcPage.Fan`, windows `setVisible(false)`, `syncWindowVisibility()`.
- `render`: `if (CapsuleLauncher.closesOnChange(arcOpen, shown.kind)) closeArc()`; when the sector is open, `arcItems` will be replayed according to the new status (for example, the progress has changed and the task is completed).
- `tapCapsule`: The prompt section does not move; then `resetTaps()`, `arcOpen` → `closeArc()`; otherwise `opensArc(v.kind)` → `openArc()`, otherwise `expand()`. Delete `tap(touch)`, `taps`, `tapJob`, `Touch`, `capsuleTouch` (leave `resetTaps()` and change it to only clear the pending status related to long press, or delete it entirely and change the call location, which change is less determined when reading the code).
- Delete `DoubleTap.kt` and its test cases; change the part about double-click in the class comment to talk about fan shape.

- [ ] **Step 5: Device use case `CapsuleArcTest`** (Follow the writing method of `CapsuleContentTest` and directly render the content part of `ArcOverlay`)

```kotlin
@Test fun idleShowsFiveButtonsInOrder() // The screen reading nodes are in order: ask this screen, speak, type, common tasks, hide
@Test fun tappingBlankSpaceCloses() // Click the space between the two buttons → onClose is called once, there is no button callback
@Test fun statusLabelIsReadInFull() // Running + "Book a ticket for Saturday" → There is a node contentDescription == "Watch the progress · Book a ticket for Saturday"
```

- [ ] **Step 6: Run local unit test and compile device use case**

Run: `./gradlew :app:testDebugUnitTest --tests '*Capsule*' :app:assembleDebugAndroidTest`
Expected: PASS，BUILD SUCCESSFUL

- [ ] **Step 7: Submit**

```bash
git add -A app/src/main/java/com/wangzan101/mika/capsule app/src/test/java/com/wangzan101/mika/capsule app/src/androidTest/java/com/wangzan101/mika/capsule
git commit -m "feat(capsule): When ordering a capsule, you have to wait for the double-click time limit before expanding a card → click to expand the fan shape along the edge immediately, and urgent matters can be reached directly"
```

### Task 5: Where does each entry point go?

**Files:**
- Modify: `CapsuleArcOps.kt` (remaining branches of `onArcItem`), `CapsuleArc.kt` (common task list of `ArcPage.Saved`), `CapsuleController.kt` (field `pinned`), `CapsuleRender.kt:38` (`card = …`), `CapsuleRender.kt` `resetCard`, `CapsuleInputOps.kt` (`previewScreen`, `submit`), `CapsuleTalkOps.kt` (`sendSpoken`)
- Test: `app/src/test/java/com/wangzan101/mika/capsule/CapsuleLauncherTest.kt`

**Interfaces:**
- Consumes: `CapsuleLauncher.target`（Task 1）、`arcPage`/`closeArc`（Task 4）、`MikaApp.recommendedTasks.tasks`、`actions.voiceChat/teach/hideCapsule`、`open(null)`。
- Produces:
- `internal var pinned: CardView.Chat?`: The chat card specified by the entrance. `render` is followed by `card = if (expanded) pinned ?: CapsuleCards.of(...) else null`; `resetCard()` is cleared; `startIn` is followed by clearing (the card is followed by `follow` to see the answer).
- Add `fun savedAction(task: RecommendedTask): SavedAction`, `enum class SavedAction { Send, Fill }` to `CapsuleLauncher`: `fillIn` is true and it is `Fill`.
- `internal var talkInto: CardView.Chat?`: Where to send the paragraph starting from the fan-shaped "Speak" after finishing speaking; it is null when long pressing to speak.
- `internal fun CapsuleController.previewScreen(into: CardView.Chat? = null)`, `internal fun CapsuleController.sendSpoken(text: String, into: CardView.Chat? = null)`: Use it when given `into`, no longer choose `CapsuleCards.of`.
  - `internal suspend fun CapsuleController.launchTarget(): CardView.Chat = CapsuleLauncher.target(model.cardRuns(), loadIdle())`

- [ ] **Step 1: Write failed tests**

```kotlin
@Test fun savedTaskWithoutBlanksIsSentStraightAway() // savedAction(RecommendedTask("t","Check Express","Check Express", fillIn=false)) == Send
@Test fun savedTaskWithBlanksOpensTheCardToFill()      // fillIn=true → Fill
@Test fun typingDuringARunStartsANewConversation() // The target attribute of target(runs=[Running in c1], idle=Chat("c1", current=true)) == null (open a new one); when runs is empty == "c1"
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleLauncherTest*'`
Expected: Compilation failed.

- [ ] **Step 3: Add `savedAction` and run to PASS**

- [ ] **Step 4: Connect the other branches of `onArcItem`** (`closeArc()` first, `val t = launchTarget()` in `scope.launch`)
- `AskScreen` → `previewScreen(into = t)` (the logic of hiding the floating layer before taking the screenshot remains unchanged; `open()` in `previewScreen` is preset to `pinned = t`).
- `Talk` → Set `talkInto = t`, `beginTalk(byTouch = false)`; clear `sendSpoken(text, into = talkInto)` in `spoken`. Long press to talk is not set to `talkInto`, the same as before.
  - `Type` → `pinned = t; open(); refresh(); openInput()`。
- `NewChat` → Same as `Type`, but `pinned = CardView.Chat(null, fresh = true)`.
- `Favorites` → `arcPage = ArcPage.Saved` (Do not close the fan-shaped window and replace it with a list: for each line of task title, write "Send directly" or "Fill in first and then send" on the right; when there are no common tasks, a line of "No common tasks yet" and the entrance to settings → `open(null)` enter Claire). Click a row: `Send` → `submit(t, CardInputKind.Start, task.prompt, t.target)`, `showNote(CapsuleVoice.sent(CardInputKind.Start, task.title), …)`; `Fill` → `pinned = t; open(); inputUi = inputUi.copy(draft = task.prompt); refresh(); openInput()`.
- `Saved` (the one changed in the settings) → Click the same line as above.
  - `VoiceCall` → `actions.voiceChat()`；`Teach` → `actions.teach()`；`OpenMika` → `open(null)`。
- `submit` branches from `CardInputKind.Start` to `startIn` and then to `pinned = null`.

- [ ] **Step 5: Compile + local unit test**

Run: `./gradlew :app:testDebugUnitTest --tests '*Capsule*' :app:assembleDebug`
Expected: PASS，BUILD SUCCESSFUL

- [ ] **Step 6: Submit**

```bash
git add -A app/src/main/java/com/wangzan101/mika/capsule app/src/test/java/com/wangzan101/mika/capsule
git commit -m "feat(capsule): There is no response when the fan entry point is clicked → Ask this screen, speak, type, common tasks are connected, and a new dialogue will be opened while the task is running"
```

### Task 6: Long press the talk switch and the settings page "Click to open the entrance after the capsule"

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/capsule/ui/CapsuleEntriesScreen.kt`
- Create: `app/src/main/res/values*/strings_capsule_launcher.xml` (13 languages)
- Modify: `CapsuleLayout.kt` `applyDrag()` (long press only hangs when `canTalk() && flags.capsuleHoldToTalk()`), `CapsuleController.start()` (close `capsuleHoldToTalkChanges()` → `applyDrag()`; close `capsuleSlotsChanges()` → re-spell when the fan shape is open)
- Modify: `capsule/ui/CapsuleSettingsScreen.kt` (add a line to enter a new page), `settings/ui/SettingsScreen.kt` (`SettingsPage.CapsuleEntries`), `settings/ui/SettingsSearchIndex.kt`, `settings/ui/SettingsFocusKey.kt`
- Test (device): `app/src/androidTest/java/com/wangzan101/mika/capsule/CapsuleEntriesScreenTest.kt`

**Interfaces:**
- Consumes: `flags.capsuleSlots/setCapsuleSlots/capsuleHoldToTalk/setCapsuleHoldToTalk`（Task 3）、`LaunchEntry`（Task 1）、`MikaApp.recommendedTasks.tasks`。
- Produces: `@Composable fun CapsuleEntriesScreen(onBack: () -> Unit)`：
- The above group of "auto-appear": status entry, hidden, gray text description, cannot be clicked.
- There is a fixed set of four cells in the middle: icon + name + drag handle in each row; long press the handle and drag up and down to change the order (each row has two custom operations of "move up" and "move down" under screen reading); click on a row to pop up candidates (new conversation, voice call, teach Claire, open Claire, each common task, and the four default entrances that are not in the current four cells). If you select it, this cell will be replaced; those that are already in the other cells will not be listed.
- The lower line switches "Long press the capsule to speak directly".
- Save the changes on the spot `setCapsuleSlots`.

- [ ] **Step 1: Write device use case**

```kotlin
@Test fun showsFixedFourInSavedOrder() // Preset slots=[Type, AskScreen, Talk, Favorites] → The four lines are typing, asking this screen, speaking, and common tasks.
@Test fun swappingASlotSavesIt() // Click "Typing" → Select "New Chat" → flags.capsuleSlots()[0] == LaunchSlot(NewChat)
@Test fun moveDownActionReorders() // The custom screen reading operation "move down" acts on the first line → slots and the first two slots are interchanged
@Test fun holdToTalkSwitchSaves() // Click switch → flags.capsuleHoldToTalk() == false
```

- [ ] **Step 2: Write `CapsuleEntriesScreen` and string, access settings**

- [ ] **Step 3: Compile device use cases and run translation check**

Run: `./gradlew :app:assembleDebugAndroidTest && python3 tools/i18n/translations.py check`
Expected: BUILD SUCCESSFUL; translation check has no missing items.

- [ ] **Step 4: Submit**

```bash
git add -A app/src/main/java/com/wangzan101/mika/capsule app/src/main/java/com/wangzan101/mika/settings app/src/main/res app/src/androidTest/java/com/wangzan101/mika/capsule
git commit -m "feat(capsule): The fan-shaped entrance cannot be changed → Add "click to open the entrance after capsule" in the settings, long press and speak to turn it off"
```

### Task 7: Documentation and overall verification

**Files:**
- Modify: `docs/features.md`, `docs/features.en.md` (the capsule section is changed to a fan-shaped entrance), `docs/dev/capsule-controls.md` (double-click the sentence to delete it, and add fan-shaped and entrance settings)

- [ ] **Step 1: Update three documents**

- [ ] **Step 2: Full local verification**

Run:
```bash
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
python3 tools/i18n/translations.py check
```
Expected: All PASS / BUILD SUCCESSFUL.

- [ ] **Step 3: Real device acceptance** (If you can connect to the mobile phone, do it. If you can’t, please indicate that you didn’t do it when you delivered it.)
- The capsules are parked on the right and left, respectively at the top, middle and bottom of the screen: the 5 and 6 entrances are completely within the screen and do not overlap.
- Dark, light; appear directly when the system "Remove Animation" is turned on.
- TalkBack: Read in order from top to bottom, and the status entry reads out the task name.
- Enter each entry point; click on the blank space of the sector to close it, and the app below is not clicked.
- When running a mission, click "Type" to send a sentence: a new dialogue will appear, and the original mission has not been interrupted.
- When the fan is open, it will trigger once and ask you to confirm: when the fan is closed and the capsule turns orange, click it to go directly to the confirmation card.
- After hiding, it can be retrieved from the quick settings tile and settings page.

- [ ] **Step 4: Submit**

```bash
git add docs/features.md docs/features.en.md docs/dev/capsule-controls.md
git commit -m "docs(capsule): The document also says double-click and expand the card → change to fan-shaped entrance and entrance settings"
```
