# Phone seats: chat is unlimited, only concurrent phone-operating tasks are limited

Date: 2026-11-28 · Related: #839

## Why

The release build currently locks everything else out while one task runs: you can't get into other conversations from the sidebar, the new-conversation button doesn't respond, and sending a message in another conversation has to wait for the previous task to finish. The root cause is that the limit is attached at the wrong layer —
what is actually limited is the resource for operating the phone (virtual displays, focus, memory), yet the quota is currently counted per "task", so chat-only, web-browsing and sandbox tasks also take up the single slot.

Goal: chatting, switching conversations, viewing and creating are always available, and tasks in different conversations can run at the same time; only "operating the phone app at the same time" is limited by device capability, and when there aren't enough seats the task waits at the step where it uses the phone, saying clearly what it is waiting for.

## How it works today (confirmed by reading the code)

- The phone is connected only when it's needed: a task doesn't connect the phone when it starts; it connects the built-in assistant and creates a virtual display the first time it needs to operate an app (`LazyPhoneScreen` / `LazyAgentDisplay` in `task/RunPhoneStage.kt`). Tasks that never touch the phone never create a display, start to finish.
- The phone layer already has resource-level waiting and mutual exclusion: when creating the second display fails, the task enters `Held(queued(WAITING_DISPLAY))` and waits for another display to be released before retrying; two tasks can't open the same app at the same time (`TaskRegistry.reserve`); clipboard lock, main-screen takeover queue (`ResourceScheduler`).
- Two "per-task" gates:
  1. Registry quota: `running.size < limit().max` in `TaskRegistry.tryStart`; `TaskService.limit()` is always 1 while the `parallelTasks` switch is off. The switch can only be turned on in developer options in debug and performance builds.
  2. Chat page serial mode: when `ChatSession.parallel()` is false, `ChatViewModel` applies the service's task state to the current page regardless of conversation (`taskState.collect { … live.onState(s) }`), so while busy it can only lock switching and creating (`canSwitch()`). When parallel is on, it takes the per-conversation follow path (`shownTask` + `ChatLiveFollow.follow/unpark/parkLive`), which supports switching away, switching back and creating.

## Goals / Non-goals / Anti-goals

Goals
- Tasks in different conversations can start and run at the same time whenever the user wants; switching, viewing and creating in the chat page always work.
- "Operating the phone" is limited by seats, with the seat count determined by device capability; when no seat is free, the task stops at the first place it needs the phone and waits, and the UI and notification state "waiting for another task to finish with the phone".
- Release and debug builds behave the same; remove the `parallelTasks` experimental switch.

Non-goals
- Running two things at once in the same conversation (still one at a time; later requests queue as before).
- Changing the mutual exclusion rule for tasks in the same workspace (same project) (`sameWorkspaceActive`).
- Lending out the seat of a task that is waiting on a person (decided: it stays held, see below).
- One-off patches such as "read-only browsing while busy" — they're no longer needed once this design is done; PR #928 (tapping a greyed-out entry shows a hint) is closed unmerged along with this.

Anti-goals (still a failure even if it technically runs)
- Two tasks fighting over the same display or the same focus, tapping over each other.
- After a task unlocks the phone, it takes a long time to re-lock because other tasks that don't touch the phone are still running.
- A task sits silently stuck in a wait and the user can't tell what it's waiting for.
- Release users see regressions in the existing single-task flow (send message, takeover, confirm, notification) after upgrading.

## Options considered

A. **Attach the seat to the "create virtual display" step (adopted)**: the registry keeps only a loose total cap; the first time the task needs to operate an app and is about to create a display it takes a seat, and if it can't get one it waits. Reuses the existing lazy display creation and the `WAITING_DISPLAY` wait; the UI uniformly takes the parallel path.
The change is concentrated and the behavior is intuitive; the cost is that the parallel UI path becomes the default for every user, so it needs careful on-device regression testing.

B. Decide before registering whether a task "will use the phone" and only then decide whether it takes a slot: at task start you don't know whether it will use the phone (the model decides midway), so a wrong guess either wrongly blocks chat or over-admits. Not adopted.

C. Keep the existing per-task quota and just raise the default cap in release builds: chat-only work would still be blocked by phone-operating tasks, and devices below Android 14 would still run one at a time, so the problem isn't solved. Not adopted.

## Design (decided parts)

**Registry**
- `limit()` no longer looks at `parallelTasks`: the total cap is a constant, say 4 (2 on low-memory devices), only there to keep memory and request volume from running away; on reaching the cap tasks go into the capacity queue as before, with the status "concurrent tasks are full, waiting for one of them to finish".
- The same-conversation and same-workspace rules are unchanged.

**Phone seats**
- Seat count = device capability: 1 below Android 14 or on a low-memory device (virtual displays have no independent focus / memory is tight); otherwise the "phone tasks at once" setting, 1–3, default 2. That is, the current `ParallelCapability.detect`, with its meaning changed from "task count" to "seat count".
- **When the seat is taken: at the step where the task first touches the phone** (implementer's decision: raised during the builder's review). `AndroidSelfPort` only navigates inside Claire's own UI and posts notifications, never touches the phone screen, and doesn't hold a seat (confirmed by reading the code when writing the plan). Any tool that connects to the phone through `LazyPhoneScreen` counts — opening apps, system commands, event tools — that is, the seat is taken before the first step of `connectPhone`, before the phone gate (`TaskGate`'s `onPhone` branch, including unattended unlock) and before the virtual display is created. That way unlocking, actions on the main screen and display creation all happen inside the seat, and on Android 14 and below (one seat) two tasks can't operate the main screen at the same time. Cost: a task that only runs a single system command also holds a seat until it finishes; accepted.
- Checking and taking happen under the same lock in the registry (the same way `reserve(pkg)` is written), so two tasks can't pass the check at the same time. Seats are recorded in the registry (who holds one, who is waiting) instead of being inferred from `displayId >= 0`.
- No seat available: publish `Held(queued(…))`, with copy naming which conversation holds it, e.g. `Waiting for “<conversation title>” to finish with the phone`; tapping the notification, the capsule or this row in the chat page jumps to that conversation (implementer's decision: the wait has no time limit, so the user needs to know where to go and deal with it). Suspend and wait; when a seat is freed, wake waiters in arrival order, and once acquired continue as usual. The wait has no timeout (consistent with takeover waits) and can be interrupted normally by cancellation or pause.
- **The seat is held until the task ends** (user's decision): when a task stops to wait for the user's answer or for a takeover it doesn't release the seat — the apps open on its display and its progress are all on that display. When the display is released (the task wraps up) the seat is released with it.
- Second display creation fails: no more process-level permanent latch (`secondDisplayFailed`). This time it waits for another display to be released and retries, per the existing logic; later tasks still try according to the seat count, and wait again each time an attempt fails.

**Re-locking only looks at phone-using tasks** (implementer's decision: raised during the builder's review)
- Today, after a task unlocks the phone, re-locking waits for "all tasks" in the registry to end (`runsRemain` in `TaskRelockOps`). With one task at a time the two were equivalent; after parallelism, keeping it as-is means one long chat task keeps the phone unlocked, which is a security regression.
- Change it to look only at tasks that hold a seat or are waiting for one: once they have all ended, re-lock as usual. Chat-only tasks don't extend the unlock time.
- Screen-on (`KeepAwake`) is already taken and released by each task itself, holding on a little longer only when handing off to the next task in the capacity queue; it never extends across tasks, so it's unchanged (confirmed by reading the code when writing the plan).

**Every other place that depends on the switch goes "parallel"**
- `TaskRun.parallel` is always true: check whether another task is using the phone before opening an app (`checkOtherTasks`), refresh the notification when the takeover queue changes, and use each run's own ID for result notifications instead of the shared `ID_RESULT`.
- Chat page: `ChatSession.parallel()` is always true and the serial branches are deleted — the serial paths of `switchTo`/`openConversation`/new conversation/`act`, the "wait for the previous task to finish before starting" block in `ChatSendOps`, and the collect in `ChatViewModel` that applies state regardless of conversation; `canSwitch()` is always true, and the sidebar and top bar no longer have greyed-out entries.
- Settings: remove "run different conversations concurrently" from developer options; change "concurrent tasks" on the "Task running" page to "phone tasks at once", shown in all builds, still stating the reason and locked to 1 when the device capability isn't enough. Delete the `parallelTasks` field from `FeatureFlags` (ignore it when reading old storage).

## Left to the implementer

- The exact total cap value (4 / 2 on low memory is a suggestion).
- How seat waiting is implemented (lock + condition wait, or the existing polling `delay` approach) and the details of wake-up order, as long as it is first come first served and cancellable.
- How picture-in-picture, the capsule and the notification each display while waiting for a seat — reusing the existing `Held(queued(…))` presentation is enough.
- Adjusting the relevant tests after the serial paths are deleted.

## Risks and validation

- The biggest risk is that the parallel UI path was previously used only in debug and performance builds and is now the default for everyone. Acceptance must cover on a real device: the complete single-task flow (send message, ask and answer, confirm, takeover, cancel, notification, picture-in-picture) has no regressions; two conversations, one chatting and one operating the phone, run at the same time; when both need the phone, the second stops at `Waiting for “…” to finish with the phone` and continues automatically once the first wraps up; the same holds on a device with one seat; and on the lock screen a phone task unlocks the phone and re-locks after it wraps up even if another chat task is still running.
- The test device on hand is Android 14, so the one-seat path has to be simulated by setting seats to 1 in settings; there's no real device below Android 14, so unit tests cover `detect` and seat allocation.
