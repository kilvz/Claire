# Phone Seats Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Tasks in different conversations can start and run at the same time whenever the user wants; only "operating the phone at the same time" is limited by device capability (seats), and when no seat is free the task waits at the first step that connects the phone, stating which conversation it is waiting for.

**Architecture:** The quota in the registry `TaskCenter` changes from "by device capability" to a loose constant total; a new `PhoneSeats` (owned by the registry) manages holding seats and first-come-first-served waiting; a task takes a seat at the first step of `connectPhone` and releases it via `onEnded` when wrapping up. Re-locking only looks at tasks holding a seat or waiting for one. Every `parallel` branch in the chat page and in the services goes parallel; the serial paths and the `parallelTasks` switch are deleted.

**Tech Stack:** Kotlin, kotlinx.coroutines (`CompletableDeferred`), Jetpack Compose, JUnit4 (local unit tests in `app/src/test`).

**Spec:** `docs/design/specs/2026-11-28-phone-seats-design.md`

## Global Constraints

- Total cap: `4` on ordinary devices, `2` on low-memory devices (`ActivityManager.isLowRamDevice`).
- Seat count = `ParallelCapability.detect(sdk, lowRam, userMax)`: `sdk < 34` → 1; low memory → 1; otherwise `userMax.coerceIn(1, 3)`, default `2`. The `secondDisplayFailed` parameter is gone.
- One item at a time per conversation, and mutual exclusion within the same workspace (`sameWorkspaceActive`), are unchanged.
- A seat is held until the task wraps up (it isn't released while waiting for the user's answer or for a takeover).
- Waiting for a seat has no timeout; first come first served; it can be cancelled and interrupted by pause.
- Copy for waiting on a seat: `Waiting for “%1$s” to finish with the phone`; when the conversation title isn't available, `Waiting for another task to finish with the phone`.
- Settings item renamed: `Phone tasks at once`, subtitle `Tasks that operate apps each use a virtual screen; chat and web-only tasks don't count`. Shown in all builds.
- All new and changed strings must exist in all 13 languages the files already have under `res/values*/` (following the approach in `strings_pause.xml`).
- Code comments, UI text, docs and commit messages are in English; commit message format `feat(task): <problem> → <fix> (#<pr>)`.
- New code goes into existing packages under `task/`; no new top-level packages.
- Branch: create `feat/phone-seats` from `main`; this plan and the design doc go in with the first commit.

## Review Focus

1. A task waiting for a seat is cancelled (tapping stop, WeChat "stop") → it's removed from the wait queue and the ones behind it still get a seat as usual; the seat must not be handed to an already-cancelled waiter, which would leak it. (Task 1 test `cancelledWaiterDoesNotSwallowSeat`)
2. The same task's first phone connection fails (`PhoneUnavailable`, e.g. the assistant isn't connected) and the next step retries `connectPhone` → when it already holds a seat it returns immediately and must not deadlock waiting on itself. (Task 1 test `holderTakingAgainReturnsImmediately`)
3. A phone task unlocks and wraps up while another chat-only task is still running → re-lock as usual. (Task 2 test `phoneUsersIgnoreChatOnlyRuns`)
4. The user changes seats from 2 to 1 in settings while both tasks currently hold one → don't preempt; a newcomer waits until the holder count drops below 1. (Task 1 test `shrinkingSeatsDoesNotPreemptButGatesNewTakers`)
5. The conversation holding the seat has no title (a new conversation's first message hasn't saved a title yet) → use `Waiting for another task to finish with the phone` and don't show empty quotes. (Task 3 test `seatWaitCopyFallsBackWithoutTitle`)

---

### Task 1: `PhoneSeats` seat allocation

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/task/PhoneSeats.kt`
- Test: `app/src/test/java/com/wangzan101/mika/task/PhoneSeatsTest.kt`

**Interfaces:**
- Produces:
  - `class PhoneSeats(private val count: () -> Int)`
  - `suspend fun take(owner: String, onWait: (holders: List<String>) -> Unit)`: returns immediately if it already holds a seat; takes a free seat immediately if there is one; otherwise calls `onWait(current holders in the order they took their seats)` once and then suspends in the queue, returning when its turn comes. On cancellation it's removed from the queue (handled inside the same lock in `finally`); if the seat has already been handed to it, the seat is passed on to the next waiter.
  - `fun release(owner: String)`: releases the seat (no error if not held), and hands freed seats to waiters first come first served until the holder count reaches `count()`.
  - `fun holders(): List<String>`, `fun waiting(): List<String>`, `fun holds(owner: String): Boolean`
  - All reads and writes happen inside `synchronized(this)`; waking uses one `CompletableDeferred<Unit>` per waiter.

- [ ] **Step 1: Write failing tests** (`runTest` + `launch`, advanced with `advanceUntilIdle()`)

```kotlin
@Test fun takesFreeSeatImmediately()            // count=2: take("a"), take("b") never call onWait; holders()==["a","b"]
@Test fun thirdWaitsUntilRelease()              // count=2: c calls onWait(["a","b"]) then suspends; after release("a") c returns; holders()==["b","c"]
@Test fun waitersAreServedInOrder()             // count=1: b and c wait in turn; release("a") → b gets it, c is still in waiting()
@Test fun holderTakingAgainReturnsImmediately() // count=1: take("a") twice, the second call doesn't call onWait
@Test fun cancelledWaiterDoesNotSwallowSeat()   // count=1: b and c wait; cancel b's job; release("a") → c gets it; waiting() is empty
@Test fun releaseRacingCancelPassesSeatOn()     // count=1: b waits; release("a") and cancel(b) happen in the same dispatch round → holders() ends up empty or ["b"], and take("c") afterwards still gets a seat (no leak)
@Test fun shrinkingSeatsDoesNotPreemptButGatesNewTakers() // when count goes 2→1, a and b both hold; c waits; after release("a") c still waits; after release("b") c gets it
@Test fun releaseOfNonHolderIsNoop()
```

- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests '*PhoneSeatsTest'`; expect a compile failure (`PhoneSeats` doesn't exist).
- [ ] **Step 3:** Implement `PhoneSeats.kt` (file header comment explaining that a seat is the quota for "operating the phone at the same time", see the design doc).
- [ ] **Step 4:** Run the same command again; expect everything to PASS.
- [ ] **Step 5:** Commit (together with this plan and the design doc): `feat(task): add phone seat allocation PhoneSeats, first come first served, cancellable (#839)`

### Task 2: Registry switches to a total cap + seats; re-locking only looks at phone-using tasks

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskRegistry.kt` (`TaskCenter`)
- Modify: `app/src/main/java/com/wangzan101/mika/task/ParallelCapability.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskQueueOps.kt:49-54` (`limit()`)
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskCenterState.kt:83-90`
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskRelockOps.kt:33`
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskService.kt` (delete the `parallel` field, `center` construction)
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskLaunchOps.kt:79,129` (delete the two `parallel = …` lines; rewrite outdated comments such as "the conversation page first waits for the service to be idle")
- Test: `TaskRegistryTest.kt`, `ParallelCapabilityTest.kt`

**Interfaces:**
- Consumes: `PhoneSeats` (Task 1)
- Produces:
  - `TaskCenter`'s constructor gains a parameter `seatCount: () -> Int = { 1 }` and a property `val seats = PhoneSeats(seatCount)`.
  - In `onEnded(run)`, add `seats.release(keyOf(run))` next to `resources.releaseOwner(keyOf(run))`; tasks cancelled while queued (the `queued.removeAll` branch) don't involve seats.
  - `@Synchronized fun phoneUsers(ignore: R? = null): List<R>`: those in `runs()` whose key is in `seats.holders()` or `seats.waiting()` and that aren't `ignore`.
  - `object TaskCapacity { const val TOTAL = 4; const val LOW_RAM = 2; fun max(lowRam: Boolean): Int }`, in `ParallelCapability.kt`.
  - `ParallelCapability.detect(sdk: Int, lowRam: Boolean, userMax: Int): ParallelLimit` (delete the fourth parameter, `SECOND_DISPLAY_FAILED`, and the string `parallel_second_display_failed`).
  - `TaskService.limit(): ParallelLimit = ParallelLimit(TaskCapacity.max(lowRam), null)`; new `TaskService.seatLimit(): ParallelLimit` = `detect(...)` and writes `taskState._parallelLimit`; `center` is passed `seatCount = { seatLimit().max }`.
  - `TaskCenterState` drops `secondDisplayFailed` and `markSecondDisplayFailed()`; `_parallelLimit` stays, with its meaning changed to seat count (update the KDoc).
  - `TaskRelockOps.runsRemain()` becomes `center.phoneUsers(ignore).isNotEmpty()`.

- [ ] **Step 1: Write/change the failing tests**
  - `TaskRegistryTest`: keep the existing quota tests such as `overLimitQueues` (they still use `limit`, which now means the total); add
    - `phoneUsersIgnoreChatOnlyRuns`: a and b are both Started; `seats.take(a.key)`; `phoneUsers()` == `[a]`; `phoneUsers(ignore = a)` is empty.
    - `endingRunReleasesItsSeat`: seatCount=1, a holds a seat and b waits for one (`launch`); after `onEnded(a)` b gets the seat.
  - `ParallelCapabilityTest`: delete the "second display failed" case and switch the rest to three parameters; add `TaskCapacity.max(false) == 4`, `max(true) == 2`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests '*TaskRegistryTest' --tests '*ParallelCapabilityTest'`; expect a compile failure.
- [ ] **Step 3:** Change the code per Interfaces. `TaskRun`'s constructor still takes the `parallel` parameter until Task 3 removes it — in this task `TaskService.center` passes `true`.
- [ ] **Step 4:** The same command PASSes; `./gradlew :app:compileDebugKotlin` passes.
- [ ] **Step 5:** Commit: `feat(task): change the total task cap to a loose constant and record phone seats in the registry; re-locking only waits for phone-using tasks (#839)`

### Task 3: Take a seat on the first phone connection; state who the wait is for

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/TaskState.kt` (`GateReason` gains `ref`)
- Modify: `app/src/main/java/com/wangzan101/mika/task/RunPhoneStage.kt` (take the seat at the start of `connectPhone`; the branch for second display creation failure)
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskRun.kt` (delete the `parallel` constructor parameter and its KDoc)
- Modify: `app/src/main/java/com/wangzan101/mika/task/RunAgentStage.kt:246`, `TaskQueueOps.kt:30` (`parallel` branches go parallel: always refresh, always use `nextResultId()`; delete `ID_RESULT` if it's no longer referenced)
- Create: `app/src/main/java/com/wangzan101/mika/task/SeatWaitCopy.kt`
- Modify: `app/src/main/res/values*/strings_task.xml` (add `task_waiting_seat`, `task_waiting_seat_other`; delete `parallel_second_display_failed`)
- Test: `app/src/test/java/com/wangzan101/mika/task/SeatWaitCopyTest.kt`

**Interfaces:**
- Consumes: `TaskCenter.seats` (Task 2)
- Produces:
  - `GateReason(code, why, resumable, needsYou, val ref: String? = null)`: `ref` is "which conversation tapping jumps to"; currently only seat waiting uses it.
  - `internal fun seatWaitCopy(title: String?): String` (`title.isNullOrBlank()` → `task_waiting_seat_other`, otherwise `task_waiting_seat`).
  - The first line of `connectPhone` (after the SDK check, before `sharedShell.acquire()`):
    `service.center.seats.take(key) { holders -> publish(TaskState.Held(GateReason.queued(seatWaitCopy(title(holderConv))).copy(ref = holderConv))) }`,
    where `holderConv` is the `conversationId` of the task corresponding to `holders.first()` (`service.center.byKey`), and `title` uses `ConversationStore.shared(service).title(id)`. After acquiring the seat, publish the state from before waiting (following the `WAITING_DISPLAY` block, recording `runState._state.value` before taking the seat).
  - The display creation failure branch becomes: `if (!service.otherRunHasDisplay(this)) throw e`, no longer calling `markSecondDisplayFailed()`; everything else (recreating after the `WAITING_DISPLAY` wait) is unchanged.
  - `AndroidScreen(checkOtherTasks = true)`.

- [ ] **Step 1: Write the failing test** `SeatWaitCopyTest`: `seatWaitCopyNamesHolder` ("groceries" → contains "groceries"), `seatWaitCopyFallsBackWithoutTitle` (null and "  " → equal to the other copy). Get strings the way the other `tr()` unit tests in the repo do.
- [ ] **Step 2:** Run `--tests '*SeatWaitCopyTest'`; expect failure.
- [ ] **Step 3:** Implement per Interfaces; `./gradlew :core:test :app:compileDebugKotlin`.
- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest --tests '*SeatWaitCopyTest' --tests '*TaskRegistryTest'` PASSes.
- [ ] **Step 5:** Commit: `feat(task): take a seat before the first phone connection, stop at "Waiting for “conversation” to finish with the phone" when there's no seat, and no longer fall back to one-at-a-time forever when the second display fails to build (#839)`

### Task 4: Tapping the waiting-for-seat hint jumps to the conversation holding the seat

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskNotifications.kt` (the task notification's tap intent)
- Modify: the place in the chat page that renders the task status row (the component under `chat/ui/` that renders the `Held` status row; find it with `grep -rn "GateReason\|\.why" app/src/main/java/com/wangzan101/mika/chat/ui`)
- Modify: the floating capsule tap (`grep -rn "openApp(" app/src/main/java/com/wangzan101/mika` to find the per-conversation open call)

**Interfaces:**
- Consumes: `GateReason.ref` (Task 3)
- Produces: `internal fun TaskState.jumpTarget(own: String): String` = `(this as? TaskState.Held)?.reason?.ref ?: own` (placed alongside `SeatWaitCopy.kt`); all three tap sites use it to decide which conversation to open.

- [ ] **Step 1:** Add `jumpTargetPrefersRef` to `SeatWaitCopyTest` (Held with a ref → ref; Running → own).
- [ ] **Step 2:** Run the tests; expect failure.
- [ ] **Step 3:** Implement `jumpTarget` and wire it into the three tap sites; the chat page row is tappable when `ref != null`, and tapping it calls `switchTo(ref)`.
- [ ] **Step 4:** Tests PASS, `./gradlew :app:compileDebugKotlin` passes.
- [ ] **Step 5:** Commit: `feat(task): tapping "Waiting for “conversation” to finish with the phone" jumps to the conversation holding the phone (#839)`

### Task 5: Keep only the parallel path in the chat page

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatSession.kt:112-127` (delete `parallelOn`, `parallel()`, `refreshParallel()`, `parallelFlag`; `ownTask()` becomes `shownTask.value?.first == _ui.value.conversationId`)
- Modify: `ChatViewModel.kt:102-103` (delete the `parallelFlag` parameter), `:355` (delete the collect that applies state regardless of conversation), `:356` (drop the `session.parallel()` condition), `:427` (delete `canSwitch()` and the callers' grey-out logic; simplify the callers to "always switchable")
- Modify: `ChatConversationOps.kt` (`switchTo` drops the serial fallback; in `openConversation` delete the serial code after `return switchTo(id)`, keeping the leading `deskParent` and `clearUnnumberedMainChoice`; `newConversation` keeps only the parallel branch; `:323` always `store.newConversation()`)
- Modify: `ChatSendOps.kt:307-…` (delete the whole "wait for the previous task to finish" block, and `pendingStart` if it becomes unused), `:428` (`act` keeps only the scoped path; delete the `serial` parameter and update all call sites)
- Modify: `ChatLiveFollow.kt:240` (always `unpark(id)`)
- Modify: `MikaApp.kt:581` (delete `parallelFlag = …`)
- Modify: `res/values*/` delete `chat_wait_previous_task` (if nothing else references it)
- Modify: `DrawerBusyHint.kt`, added by PR #928, isn't on main and isn't involved; `enabled` in the sidebar/top bar that depends on `canSwitch()` becomes always true, or the parameter is deleted (`grep -rn "canSwitch" app/src/main`)
- Test: `ChatViewModelTest.kt`, `DeskChatOpsTest.kt`

**Interfaces:**
- Consumes: none (pure UI)
- Produces: `ChatViewModel`'s constructor loses `parallelFlag`; `act(scoped: (String) -> Unit)`.

- [ ] **Step 1:** Change the tests: delete the cases that only test serial behavior (those with `parallelFlag = { false }` in the constructor, and those asserting "can't switch/create while busy"); keep the cases that had `parallelFlag = { true }` after dropping that parameter. Add `switchingWhileAnotherConversationRunsKeepsItsTask` (skip it if an equivalent parallel case already exists).
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests '*ChatViewModelTest' --tests '*DeskChatOpsTest'`; expect a compile failure.
- [ ] **Step 3:** Delete the serial branches per Files.
- [ ] **Step 4:** The same command PASSes; `./gradlew :app:testDebugUnitTest` PASSes in full.
- [ ] **Step 5:** Commit: `feat(chat): the sidebar and new-conversation button were greyed out and unresponsive while a task ran → keep only the per-conversation task-following path in the chat page so switching, viewing and creating are always available (#839)`

### Task 6: Settings and switches

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/SpeedFlags.kt:10,19,51` (delete `parallelTasks`; the key in old storage is ignored when parsing)
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/DeveloperOptionsScreen.kt:38` (delete the switch row); delete the strings `dev_parallel`, `dev_parallel_sub`
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/SettingsScreen.kt:193,257-262` (`parallel` is always `ParallelSetting(parallelMax, detect(sdk, lowRam, parallelMax))`; delete the second-display check around `runtimeLimit`)
- Modify: `DuringWorkScreen.kt`'s `parallel: ParallelSetting?` to non-null (if this is the only caller)
- Modify: `settings_parallel` and `settings_parallel_sub` in `res/values*/strings_settings.xml` to the copy from Global Constraints; change `parallel_needs_14` and `parallel_low_ram` in `strings_task.xml` to refer to "operating the phone at the same time" (e.g. "Operating the phone at the same time requires Android 14 or newer", "This phone has low memory, so it operates only one app at a time")
- Modify: `FeatureFlags.kt:60` KDoc to the seat meaning
- Test: `DeveloperSwitchesTest.kt`, the `SpeedFlags` parsing test in core (if any)

- [ ] **Step 1:** Change the tests: drop `parallel-tasks` from `DeveloperSwitchesTest`; add `legacyParallelTasksKeyIsIgnored` in core (old JSON containing `"parallelTasks":true` still parses, with the other fields unchanged).
- [ ] **Step 2:** `./gradlew :core:test :app:testDebugUnitTest --tests '*DeveloperSwitchesTest'`; expect failure.
- [ ] **Step 3:** Change per Files. `grep -rn "parallelTasks" app core` should return nothing.
- [ ] **Step 4:** `./gradlew :core:test :app:testDebugUnitTest :app:lintDebug` passes.
- [ ] **Step 5:** Commit: `feat(settings): "concurrent tasks" was only in developer switches → make it "phone tasks at once" in all builds and delete the parallelTasks switch (#839)`

### Task 7: On-device regression and PR

Test device: Android 14 (`svc power stayon true` to keep it on; no lock screen, no PIN entry). After installing the debug build, go through each item in the table below and write the results into the PR description.

- [ ] Complete single-task flow: send a message, model asks a question and gets an answer, confirm, takeover, cancel, result notification, picture-in-picture — same as before the change.
- [ ] Conversation A is operating an app; switch to conversation B and send a chat-only message → both proceed at the same time; switching back to A shows its progress.
- [ ] While a task is running, tap another conversation in the sidebar, create a conversation, create a project, use the top-bar new button → all go through.
- [ ] Set seats to 1 in settings: while A is operating an app, have B open an app too → B shows `Waiting for “A's title” to finish with the phone`; tapping this row jumps to A; B continues automatically after A wraps up.
- [ ] Stop B while it waits for a seat → B stops immediately and A is unaffected.
- [ ] Lock-screen re-lock (the user needs to be present to help unlock and authorize; we don't enter the PIN): if it can't be arranged, state in the PR that it's unverified and rely on the `phoneUsersIgnoreChatOnlyRuns` unit test for coverage.
- [ ] `./gradlew :app:testDebugUnitTest :core:test :app:lintDebug` all green; push `feat/phone-seats`, open a PR, and state in the description: close #928 without merging, the behavior changes for release users, and not verified on real devices below Android 14.
