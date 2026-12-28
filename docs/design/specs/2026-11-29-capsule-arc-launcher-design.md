# Suspension Capsule: Click to open a circle of fan-shaped entrances, which will remind you of emergencies.

Date: 2026-11-29 · Prototype: `docs/design/prototypes/2026-11-29-capsule-launcher.html` (see A sector)

## Why

Now when you click on the capsule, you need to expand a chat card: a sentence at the top and an input box at the bottom. If you want to do other things, you must first recognize the small link in the card. Users feel this style is outdated. The capsule should be Claire's **quick entry** in other apps: click on it, and several frequently used things will be at hand, and you can click on them at once; when there is an emergency, it is no longer an entrance, but a reminder, click on it to deal with it directly.

I have referred to the quarter-arc menu of fork (yangzhanyu1994/Claire): the direction is right, but there are overlapping buttons, rollback after crash, and each button has a floating layer window, which is risky in the barrier-free floating layer. We only use the shape of "fan shape" to determine the entrance and realization.

## What it looks like now (confirmed by reading the code)

- Capsules and cards are both floating windows (`cap/phone/a11y/OverlayHost`) added by accessibility services and do not require the "Show on top of other applications" permission; `CapsuleController` manages two windows: the capsule itself and `panelWindow` (card).
- Gestures (`CapsuleGestures.kt`, DoubleTap.kt, the latter has been deleted with this design):
- Click: Wait until the double-click time limit elapses before clicking, and then `expand()` expand the card. When you are free, it is an idle card. When there is a reminder icon, first write the reminder into today's reminder conversation and then expand it.
- Double-click: `previewScreen()` to take a screenshot of the current screen and put it into the card preview to ask this screen.
- Long press: press and hold to speak (`CapsuleTalkOps.beginTalk`), release to speak.
- Urgent matter: When `CapsuleKind.needsYou` (to take over, to confirm, to answer, to move your hand), the capsule turns orange and expands into a line of words (pill), click it to expand the card, and the card contains that thing.
- Actions already in the card: voice call (`voiceChat`), hidden capsule (`hideCapsule`, which is equivalent to setting the capsule mode to off, how to retrieve it by playing a sentence).
- "Common tasks" in `settings/RecommendedTasks.kt` (`RecommendedTaskStore`): one has a title, prompt words, and can have fields to be filled in (`fillIn`).

## Goal/Do Not Do/Anti-Goal

target
- Click the capsule to fan out a circle of entrances, and click again to get what you want to do.
- When something urgent happens, the capsule is a direct reminder; click it to deal with the matter without going through the fan.
- When there is a task running or has just been completed, there is an additional "View Progress/View Result" in the sector, so there is no need to look for it elsewhere.
- Entrances can be changed and sorted in settings.

Don't do it
- B welt vertical arrangement, C small panel: the user has selected A, no switch is left without doing it.
- The appearance and logic of the cards themselves (chat cards, progress cards, result cards, takeover bars) remain unchanged; the fan shape just changes its way in.
- The forked animated sphere (CapsuleOrb) and task edge light (TaskEdgeLight) are not moved.
- No new permissions, no need to "display on top of other applications".

Anti-target (technically, being able to run is considered a failure)
- Sector buttons are pressed against each other, tap into the app below, or cut off at the edge of the screen.
- When there is an urgent matter, it will be covered by a fan shape or you have to click more to see it.
- Clicking on capsules is noticeably slower than now.
- Users cannot find the capsule after it is hidden.
- Existing abilities disappear: ask this screen, press and hold to talk, voice call, hide, everything you could do before can still be done after upgrading.

## Plan comparison

A. **Sector shape (adopted, selected by the user)**: The entrance is along the side of the capsule, arranged in an arc, with the icon on the arc and the text label on the inside of the screen. It's most like "growing out of a capsule". The thumb of one hand is enough; the trade-off is that the arc will be stretched when there are many entries, which will temporarily cover a piece of content in the middle of the screen.

B. Vertical arrangement on the edge: The entrance is arranged in a vertical row next to the capsule. It’s more compact and neat, but it looks like a normal menu, which users don’t feel comfortable with. Not adopted.

C. Small panel: Click to open a small card with a grid. It is similar to the current cards, which is what users call "outdated". Not adopted.

Another implementation comparison: each button has a floating window (fork's approach) - there are many windows, levels and touches are difficult to manage, fork has had problems with this. Not used; see "Window" below.

## Design (determined part)

**Entrance (after clicking on the capsule, from top to bottom)**

| Location | Entrance | When available | Where to go |
|---|---|---|---|
| 1 | Status: View progress · 〈task name〉 · 3/7 / View results · 〈task name〉 · Completed | There is a task running, or it has just been completed, and the result is still within the stay period | Click on the card that the capsule will expand now (progress/result) |
| 2 | Ask this screen (the most prominent) | Always there | What to do now by double-clicking: take a screenshot and put it into the card preview, waiting for you to say what you want to ask |
| 3 | Speak | Always available (voice input is set to not be displayed when not in use) | Click to start listening, and it will automatically sound after speaking (same as `toggleTalk` currently reading the screen) |
| 4 | Typing | Always there | Now click on the expanded card, and the input box will get focus directly |
| 5 | Frequently used tasks | Always there | A small list of commonly used tasks; click on the ones that are not yet to be filled in and send them out directly, and fill in the cards first if there are those that are to be filled in |
| 6 | Hidden (lightest color) | Always there | Current `hideCapsule`: Capsule mode is set to off, prompting to retrieve it from the quick settings tile or settings |

- 2–5 are the "fixed four" and can be changed in the settings (see below); 1 and 6 cannot be changed.
- **Fixed four persons to whom the card should be sent (determined by the user)**: If there is no task in progress, according to the current situation, the idle card will be sent to follow the conversation. When there is a task in progress (running, waiting for conditions, waiting for you), **open a new dialogue** and proceed at the same time as that task, without interrupting or interrupting it; that task can only be entered from the status entrance. Whether you can use your mobile phone immediately for a new conversation, follow the rules of the mobile phone seat (`docs/design/specs/2026-11-28-phone-seats-design.md`). The same goes for "a common task" in the settings.
- "Typing" opens the chat card and never opens the card on the background webpage (that one has no input box).
- When there are several things in the status entry at the same time, only the one mentioned in the capsule at the moment (the one picked out by `CapsuleModel`) is displayed, which is consistent with what you see when you click on the capsule now.
- The state entrance is expressed as the capsule looks like at the moment (my judgment: during the review, it was pointed out that each existing state must have a way out, and the number of sectors should not exceed 6):
- Running and other conditions (`Running`, `Held`): check the progress · 〈task name〉.
- Completed, Not Completed, Stopped (`Done`, `Failed`, `Cancelled`): View the results · 〈Task Name〉 · 〈Completed / Not Completed / Stopped〉.
- The background web page is running (`KeptPage`): View the background web page.
- There are notifications worth reminding (`Notice`): View reminders · N items. Click on the current path: write it into today's reminder conversation, and then open it.
- Neither: Not displayed.
- The text follows the App language and follows the existing translation process.

**Urgent**
- `needsYou` The time capsule changes into a reminder (orange, one line of text) as it looks now. At this time, click it to directly expand the card of that matter without making a fan shape.
- An emergency occurs when the fan is open: when the fan is closed, the capsule becomes a reminder.

**gesture**
- Single click: Expand the fan immediately without waiting for the double-click time limit; when the fan is open, click on the capsule or outside to close it.
- **Double-click to remove (user determined)**: Ask this screen to be changed to click in the sector after clicking. Remove DoubleTap along with its wait.
- Long press: Press and hold to speak, the same as now (it can be turned off in the settings, and long press will do nothing).
- Dragging, edge semicircle, full screen hiding, quick settings tile: the behavior remains unchanged. When welding the edge into a semicircle, the first click will still only restore the complete capsule.

**Fan-shaped appearance**
- Follow which way the capsule stops: Expand it to the left when it stops on the right side, and mirror when it stops on the left side.
- When the capsule is close to the top or bottom of the screen, the entire arc moves into the screen to ensure that every button is within the screen and does not press the status bar and navigation bar.
- The arc lengths are different when there are 5 and 6 entrances (5 in the prototype have a radius of 124 and a span of 150°, and 6 have a radius of 165 and a span of 160°, converted by dp); there is no overlap between buttons, labels and adjacent buttons.
- When the fan is expanded, the capsule itself moves out of the way (fade out). The same is true when clicking on the entrance to open the card. The capsule comes back after the card is folded.
- There is no mask on the back, and the App below is still visible; there is a short animation effect when expanding/folding, reducing the dynamic effect that appears directly when it is opened.
- Both dark and light colors must be visible (buttons have their own background color, regardless of the content below).

**Window**
- The fan shape is drawn in one floating layer window, not one for each button. The window only covers the area where the fan is located; clicking outside the button in this area will collapse the fan in the same way as clicking outside, and this click will not be passed to the following App.
- The lower sector of screen reading (TalkBack) is a set of buttons, which are read in order from top to bottom. Each button reads the full text of the label (including the task name and progress of the status entry).

**Settings › Suspension Capsule › Entrance after clicking on the capsule** (Add a new page)
- There are four fixed tasks that can be dragged and sorted, and each one can be replaced by one of the candidates: new conversation, voice call, teaching Claire, opening Claire, a certain common task (send that one directly).
- Status entry and hiding are marked as "auto-appear" and cannot be changed or deleted.
- Switch "Long press the capsule to speak directly", which is enabled by default.

## Leave it to implementers

- The fan-shaped motion curve, duration, and specific sizes of buttons and labels are based on Claire’s existing design.
- Whether to use the existing `panelWindow` for the sector window or open a new one, you can decide after reading the code, as long as the above "window" two conditions are met.
- Whether the small list of common tasks uses cards or small pop-up layers next to the fan shape is determined according to the implementation cost, and the appearance refers to the prototype.
- The progress number (3/7) of the status entry will be displayed as long as it can be obtained from the existing `CapsuleRun`. If it cannot be obtained, just write "See progress · <task name>".

## Acceptance

- Unit test: How to spell the entrance list (with or without tasks, running/finishing, voice off, changing entrances), not opening the fan when there is an emergency, and closing the fan when there is an emergency.
- Real phone: left and right sides, top/middle/bottom of the screen, 5 and 6 entrances, dark and light colors, TalkBack, reduce dynamic effects; click on each entry to enter the right one; click on the fan-shaped blank space to close it and do not click on the app below; after hiding, it can be retrieved from the tiles and settings.
