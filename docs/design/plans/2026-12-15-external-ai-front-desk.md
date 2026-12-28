# Other AIs using Claire: hand the words to the front desk, and give it everything the front desk sees

Status: proposal, pending confirmation. Branch `external-ai-desk`, do not touch main.

## Goal

Using Claire inside AIs like Claude, ChatGPT, and Today feels the same as using it directly in Claire:

- **Handing over a task**: when the user says a sentence in another AI, Claire's front desk receives exactly that sentence; how to understand it, how to dispatch it, and whether to ask first are all decided by the front desk, just like typing in Claire.
- **Knowing what it can and cannot do**: just ask Claire; the front desk already answers this from the capability index; things that can only be done on the phone, like payment and confirmation, are explained by the front desk as usual.
- **Knowing what was done, progress, and results**: whatever the front desk can see (task cards, the last few steps, what it is waiting on you for, results, files), other AIs can see too, using the same text.

**Principle: there is only one front desk.** Another AI is not a second front desk, but another entry to the front desk, alongside the chat page and voice calls. Connect it once, and afterward the external interface does not change as Claire's capabilities change; every improvement to Claire's front desk is automatically used by other AIs.

## Out of scope

- How remote connections come in: USB, Wi-Fi, Tailscale, self-hosted gateway, OAuth authorization, and access tokens all stay unchanged.
- The MCP protocol layer (handshake, version, and error format in `core/mcp/McpRpc.kt`) is unchanged; only the tools mounted on it are replaced.
- The front desk's own behavior (dispatch rules, reporting strategy, task board) is not changed for external use; only an "entry" marker is added.
- Message channels (WeChat, Telegram, Slack, Discord) and scheduled tasks: they currently also bypass the front desk and start tasks directly; they can take the same path later, but are not touched this time—see "Later".

## Current state and problems

### Two sets of conventions

| | Claire front desk (chat page, voice call) | Other AIs (MCP) |
|---|---|---|
| Entry | `DeskRegistry.desk(conversationId)`, one resident front desk per conversation | `McpTaskTools` + `RemoteTaskService`, a separately written set |
| Handing over a task | The user's original words enter the front desk, and the front desk dispatches (original words verbatim, understanding written separately, can continue from the previous item's result) | The other AI writes the goal itself and starts the task directly |
| Rules | One message dispatches only once, the same thing is not dispatched repeatedly, when a question is waiting the next sentence is the answer, and don't say it's done before it's done (`prompts/roles/front_desk.md`) | Three sentences of `INSTRUCTIONS` |
| What it can do | Capability index `DeskToolIndex`, carried every turn | One sentence |
| Progress | Task board `DeskBoard`: status, queue position, recent steps, what it's waiting for (question verbatim and options) | Latest progress sentence, step number |
| Result | Reply, report, closing wrap-up, file card, image, mini app card | A paragraph of text + whether verified |
| Tools | 6 for the front desk | About 25 (tasks 7, files 2, export 1, wake screen and unlock 3, calls 5, mini apps 7) |

### Capabilities are also missing a chunk

What a task can get is determined by its origin (`app/.../task/OriginCapabilities.kt`). What other AIs hand over is `RunOrigin.Mcp`, which only has subagents: it cannot create scheduled tasks, cannot read device files and authorized folders, cannot get notification summaries, cannot push to the owner's message channels, and cannot generate images, audio, or video. Half the reason other AIs "can't feel Claire's full capabilities" is here.

### Seen on a real device (2026-12-15, Honor)

- **The same thing was dispatched 4 times.** The web AI told Claire to go to Soda Music to watch an ad and claim VIP. After the first interruption, the user tapped "Continue from breakpoint" on the phone and claimed it successfully; the web AI couldn't see this and sent it 3 more times in a row, each time hitting "App is in use by another task" and failing after waiting 120 seconds. The front desk's "don't dispatch the same thing repeatedly" doesn't apply here because this path doesn't go through the front desk at all.
- **Words rewritten by the other AI are shown as a bubble sent by the user**, with the source labeled "Handed over from computer" (actually web Claude), and the reply exposes the internal error code `app_in_use_by_other_task`.
- **The task ID requires the other AI to make up a UUID itself** (`request_id`), and the record contains a pattern-made string like `d4e5f6a7-8b9c-…`.

## Proposal

### 1. One entry point: extract a front desk turn from the chat page

The logic for running a front desk turn in the chat page is in `app/.../chat/ui/DeskChatOps.kt`: receive the user's text, build a text front desk from the current model, verify the original words (`DeskWords`), stream the reply, save this turn and the dispatched tasks as a turn with `status = desk`, and dispatch attachments directly (`sendFiles`). The parts unrelated to the UI move to `app/.../frontdesk/` (tentatively called `DeskTurns`), and both the chat page and external entries call it:

- `send(conversationId, text, attachments, via)`: run one front desk turn, save the turn, and return the front desk's reply and the tasks dispatched in this turn.
- The chat page keeps only UI concerns: whether the page is open, cards, and the stop button.

What is taken out is logic: one reply queue per conversation (shared by the chat page and external entries, attached to the conversation, not to the entry), building the front desk from the current model and seeding history, verifying the original words, replying and saving this turn and the dispatched tasks, generating a title, and directly dispatching a sentence with attachments. What stays in the chat page is only UI: whether the page is open, cards, the progress bar, and the stop button. **Move it as-is first, without changing behavior at all**, guard it with the chat page's existing tests, accept it separately, then connect the external entry.

This way the external entry and the chat page go through **the same code**, so the two sides won't each write their own version and slowly drift apart. Voice calls are already connected this way (`voicecall/VoiceDeskBridge.kt`); this time the chat page is also straightened out.

### 2. One piece of text for "what the conversation looks like"

Other AIs need to see what the front desk sees. Don't write a separate format for external use, and don't adapt card by card: every item in the conversation is written as a piece of text, and there are only two sources, both already existing:

- **Saved turns** (`ConversationStore`, each turn has `userText`, `outcome`, `status`, `result`, steps, files…): what was said and the result after completion. The wording follows the history that `core/agent/Conversation.kt` shows the working model ("The user said…", "Claire replied…"), with the Chinese entry following the user's language.
- **Things in progress** (`DeskTaskView` of `FrontDesk.active`): stage, queue position, recent steps, what it's waiting for (question verbatim, options, or the step that must be done on the phone). The wording follows `DeskBoard.render`, which is the passage the front desk itself sees every turn.

This text lives in `core/frontdesk` (tentatively called `DeskTranscript`) and is shared by the front desk background and external entries. **When new cards are added later, as long as they can write themselves as text, external entries will see them automatically**, and the external interface won't need to change.

Files, images, audio/video, and mini app cards: write as one line (name, size, where), with a file ID, and fetch with the file tool; images are returned directly as images by the file tool, so the other AI can see them and show them to the user.

**What the third-party AI gets.** When the front desk replies it has four things on hand; give all of them, placed where they belong:
- This conversation (what each turn said, results, documents) and things in progress: given on every `mika_send` and `mika_read`;
- Capability index (`DeskToolIndex`): put into the server instructions at connection time, generated on the spot from the same source;
- Memory relevant to this sentence and the user's mini app list: returned with the `mika_send` turn, since that is what the front desk relies on when replying to this sentence.

**Don't lose a step, don't fix a number.** The task board no longer lists only the latest 3 entries. The front desk's task board is an appendix at the end of each request and doesn't enter history, so give the whole run every time (discovered while doing step one: if only new items are given by cursor, the front desk can never see earlier steps again on the next turn); the third-party AI carries the `mika_read` cursor and gets "all new progress since last time", so neither side loses a step.

**Mark which entry each turn was spoken from.** In the same conversation, the user may type in Claire, speak in Claude, or speak in ChatGPT; it's the same person, with equal weight, and the latest sentence wins. Saved turns record an entry (`via`), written in the text as "(in Claire)" or "(via Claude)"; the front desk and the third-party AI see the same copy, so neither treats words from elsewhere as unfamiliar content. No separate multi-entry coordination: the same conversation is already answered turn by turn in order, and the chat page and external entries use the same reply queue.

**Give progress as-is.** The front desk knows two copies of progress; give both out as-is, so the third-party AI gets the same as what the front desk itself sees:
- Real-time: the stage, queue position, recent steps, and what it's waiting for (question verbatim, options, or the step that must be done on the phone) of each item in `FrontDesk.active`, which is the copy the chat page progress bar and question card see;
- Saved: the front desk's reply, the full original result text written back to the conversation at wrap-up or the "didn't get it done" sentence, and attached files and images.

The third-party AI cannot speak on its own, so "when it gets things" depends on when it comes to look: while it follows along with `mika_read` in this turn, changes are returned immediately, just like the user watching progress with the chat page open; changes after its turn ends are all received the next time it looks, and in the meantime the phone notifies according to item 7.

### 2.5 No truncation, no hardcoding: long results are a summary + document, and every step taken is there

This item changes Claire itself, and both the chat page and the third-party AI benefit.

**Current state.** The front desk layer has several hardcoded limits, all of which lose information:
- Task results are truncated to 1800 characters when handed to the front desk model (`DESK_RESULT_MAX_CHARS`), marked `[truncated: …]` at the end, and the front desk reads them piece by piece by offset with `read_task_result`; the latest result is truncated to 12000 characters when seeding history (`DESK_SEED_LATEST_MAX_CHARS`).
- Each progress step deletes content inside quotes (app names, contacts, titles) and truncates to 40 characters (`deskLine`, `DESK_LINE_MAX_CHARS`): "Open 'Soda Music'" becomes "Open".
- One thing records at most 60 steps, with earlier ones dropped (`DESK_STEPS_MAX`); the task board lists only the latest 3 entries (`DESK_RECENT_LINES`).
- Long reports are screen after screen of bubbles in the chat.

**Change to.**
- **What people see is a summary; long things are documents.** A task's final answer is a paragraph for people: conclusion, key points, and what the user needs to do. Whether there is a lot of content and whether it should be a separate document is judged by the working model itself; no character-count line and no fallback threshold are set, and this is written into the task's wrap-up rules. Anything made into a document is written as Markdown, and the summary clearly states what is in the document.
- **Documents are stored in Claire with the conversation**: in the conversation they are file cards, they are also listed on the sidebar "Files" page, and they open in Claire's document viewer; only when the user taps share or says "save to phone" are they exported to "Downloads/Claire". The current `share_file` always exports to the public Downloads folder; split it into two steps: a task handing over a document means putting it into this conversation (file card + "Files" page); exporting to the Downloads folder is another step, done only when the user taps share or explicitly says "save to phone".
- **What the front desk gets is the summary and document entries, untruncated.** When the user asks for details in a document, the front desk reads the whole document (replacing the offset-based `read_task_result`); what `result_of` hands to the next task is the document itself (placed in its workspace).
- **Progress is the task's own words**, without deleting content inside quotes or truncating by character count.
- **Every step taken is there.** "What was done" is based on the run record (already persisted, still there after restart), not on the in-memory list truncated to 60 steps; how the task board arranges things is a display matter, and data is not lost.
- Remove `clipForDesk`, `[truncated: …]`, and offset-based reading.

In the chat page, long results change from "screenfuls of bubbles" to "summary + document card"; this is a UI change, so produce a prototype first.

### 3. Only three tools externally

| Tool | What it does |
|---|---|
| `mika_send` | Hand a piece of text to Claire. Parameters: `text` (required); `conversation` (optional, which conversation to continue); `new` (optional, true when the user said to start a new conversation); `attachments` (optional, IDs uploaded by `mika_file`). Wait for this front desk turn to finish before returning (usually a few seconds); if it doesn't finish within the time the caller can wait (the front desk is still replying, or this sentence is queued), first return "received, replying" and a cursor, then continue with `mika_read`, without loss or duplication: conversation ID, what Claire said in this turn, what this conversation is currently working on, and the cursor for where reading got to. |
| `mika_read` | Look at Claire. With `conversation`: return new content after the cursor (what Claire said, reports, changes to things in progress, results, files); if there is no new content, wait. Return immediately when Claire speaks, something is waiting for the user, or at wrap-up; ordinary step-by-step progress does not wake it separately and is given with the next return, without missing a step. How long to wait is decided by the phone, not filled in by the caller (see implementation note "how long to wait"). Without `conversation`: list recent conversations (including those started on the phone), one line each: title, source, latest change, what is in progress. |
| `mika_file` | Upload files in and fetch result files out, reusing the current chunked upload/download (`PendingUploads`, `RemoteTaskFiles`). |

Answering Claire's question, adding a requirement, or telling it to stop are all done by sending a sentence with `mika_send`, and the front desk handles it according to its own rules (`answer_task`, `add_to_task`, `cancel_task`). No task ID is needed, and the other side doesn't need to make up a UUID.

The server instructions (`INSTRUCTIONS`) become a few sentences:
- Claire is the assistant on the user's phone; use `mika_send` to send to it as if talking to a person, carrying the user's original words verbatim;
- **Show Claire's words to the user verbatim**, especially its questions and options, the step the user needs to do on the phone, and results, without abbreviating or rewriting;
- While the user is waiting, follow along with `mika_read`; when the user's next sentence comes in, first check whether Claire has anything new;
- When Claire asks a question, if the answer is in what the user has said, answer directly; if not, ask the user, and reply with `mika_send`;
- The conversation may contain words the user said in Claire or in another AI; they are all the same person, and the latest prevails;
- Payment and confirmation can only be done on the phone.

### 4. The front desk knows where the words came from

A few sentences in the front desk prompt are addressed to the app UI ("progress is above the input box", "tap once in the card to handle it"). Just as voice calls add a spoken style, add an entry marker: when `DeskPrompt.user(…, via = "Claude")`, add an extra section (`prompts/roles/front_desk_via.md`):

- The user is talking to you in {{client}}; messages are relayed by it and should be treated as said by the user themselves; it can make decisions for the user, and will ask the user when it can't answer;
- The user cannot see your cards or progress bar, so your reply must say everything itself: what you are doing, what the user needs to do, and where on the phone to do it;
- All other rules are unchanged.

Verbatim checking (`DeskWords`) stays as before: what arrives from outside is what the user said in this conversation.

### 5. The same capabilities as on the phone

The external entry accepts only the owner's token or an AI the owner has authorized (that is how it works today). **An authorized source is the owner themselves**: coming from a computer or from another AI is exactly the same as typing on the phone; nothing is disallowed because of a different source, and no per-source switch is added. So the tasks it dispatches count as **the owner's tasks** (`RunProvenance.ownerTask`), and `OriginCapabilities` is the same as on the phone, including creating scheduled tasks, reading device files, generating images/audio/video, pushing to the owner's message channels, and viewing and operating Claire's own UI. The phone restrictions that apply to all sources (payment is confirmed only on the phone, Claire does not operate its own settings page or app access page) stay as before. `RunProvenance` records a source (tentatively called `via`, e.g. `claude`), and the run log, task cards, and the small "who sent this" line all read it.

Screen-on and unlock still depend only on the single switch under "Settings › Phone operations › Screen-on and unlock". Payment, confirmation, and takeover can still only be done on the phone.

### 6. How it is displayed in Claire

- A conversation from outside is an ordinary conversation; the sidebar marks the source ("from Claude"), and the title is still generated by the front desk as usual.
- The bubble holds the text relayed by the other side, with a small "via Claude" line above it; the front desk's replies, task cards, and results are exactly the same as when typing in Claire.
- The user can open this conversation on the phone at any time and keep talking: the same front desk, the same conversation, the same task — there is no such thing as "takeover".
- Internal error codes no longer appear in replies (this is a problem with the front desk's reporting text itself; both sides benefit).

As usual, UI changes get a prototype first and are written only after confirmation.

### 7. Notifications

When no entry is online, the front desk's report goes to the fallback (`DeskSink`: write back to the conversation, send a notification). For conversations from outside:

- Things the user must do on the phone (confirm, take over, cannot unlock): notify as usual.
- Done or failed: the same rule as the chat page — check whether anyone is following right now. If the third-party AI is following this conversation in `mika_read`, do not notify; it will say so itself. If nobody is following (its turn has ended, the user closed Claude), notify. This is not based on time.

### 8. How the conversation is continued

On the MCP side there is no conversation (`McpRpc` does not send a conversation ID); it relies on the other side passing `conversation`. When it is not passed: **continue this AI's most recent conversation**, no matter how long ago it was; a new one is started only when the user says to start a new conversation (the other side passes `new: true`). This is the same as a user in Claire discussing several things in one conversation all along; the front desk can already handle it.

### 9. What the third-party AI sees when something goes wrong

Each is a single sentence that can be relayed to the user verbatim:
- Claire has no model configured: "Claire has no model set up yet; please open Claire settings on the phone";
- Phone operations are off or a permission is missing: the front desk answers as usual, saying what is missing and where to turn it on, just as in Claire;
- The conversation being continued was deleted on the phone: start a new one and say "the previous conversation was deleted; this is a new conversation";
- Claire is not running: it cannot connect; Claire cannot control this layer, and the other side will report a connection failure.

## What is retired

- **MCP tools**: the task tools in `McpTaskTools` (run, status, wait, answer, steer, cancel, list, export) and the `PhoneTools` mounted on MCP (screen-on/unlock, calls, mini apps) are all replaced by the three tools above. Say one sentence about any of these things and the front desk will do it.
- **The `RemoteTaskService` / `RemoteTasks` path that starts tasks directly**: MCP no longer uses it. The CLI and the desktop side (`companions/mika`, `desk.js`) still use the `/api/v1` HTTP interface; it is frozen this time (no new features, no deletions, no changes) and will be decided later.
- **Mini app authoring tools** (open, save, import): not kept.
- **The "tasks sent from the computer" section on the connect-to-computer page**: changed to list conversations from outside.
- **Docs**: `docs/agent-quickstart*.md`, `docs/mcp*.md`, `docs/cli*.md`, and the "copy to the AI on your computer" text are rewritten around the three tools.

Existing `mcp-*` conversations are kept as history and are not migrated.

## Steps

First change Claire itself (using Claire directly benefits immediately, and the external entry depends on it too), then connect the outside.

1. **No truncation, no hardcoding** (2.5): the task wrap-up rule becomes "a summary for humans + the model decides for itself whether to make a document"; `share_file` is split into "put into the conversation" and "export"; remove result truncation and offset-based reading, and have the front desk read the whole document; progress uses the verbatim words; "what was done" follows the run log; the task board is changed to show new progress by cursor. The chat page's "summary + document card" gets a prototype first.
2. **Pull one front desk turn out of the chat page** (`DeskTurns`): move it as-is, behavior unchanged, all existing chat page tests pass, accepted separately.
3. **Conversation text** (`DeskTranscript`): shared by the front desk context and the external entry; golden tests pin the output.
4. **External entry**: the three tools, the server instructions (including the capability index), the entry marker, the `via` source, owner capabilities, conversation continuation, notification rules, and error messages. Core unit tests + full gateway end-to-end tests.
5. **Display in Claire** ("via Claude", sidebar source): prototype first, change after confirmation.
6. **Retirement**: replace the old MCP tools, freeze the HTTP interface, update the docs and "copy to the AI on your computer".
7. **On-device acceptance** (Honor, using claude.ai and Today over Tailscale):
   - Hand over something that takes a few minutes; `mika_read` follows it to completion, and the result matches what is seen on the phone;
   - Send the same sentence twice; the front desk says "already doing it" and does not start a second task;
   - Claire asks a question; answer in Claude and the task continues; answer on the phone and Claude reads "answered";
   - Say "stop"; the task stops, and the wrap-up account is the same on both sides;
   - Ask it to create a scheduled task, generate an image, and read a file in an authorized folder — all work;
   - For a step that needs confirmation, the phone notifies, and Claude reads "waiting for you to confirm so-and-so on the phone";
   - Open this conversation on the phone and keep talking; Claude sees it on its next read;
   - Under Today's 30-second timeout, both `mika_send` and `mika_read` return in time.

## Later

Message channels and scheduled tasks also currently bypass the front desk and start tasks directly (`RunOrigin.Channel`, `RunOrigin.Trigger`). Once this path works, they can also be changed to "hand the words to this conversation's front desk": one set of behavior and one body of code for all entries.

## Costs

- Each sentence costs one extra front desk model call, a few seconds of latency; the front desk's tokens are billed to the model Claire uses (the same as typing in Claire).
- Heavy operations like pasting hundreds of KB of code straight from Claude Code to save a mini app become more cumbersome; "make me a mini app" lets Claire do it itself, which is Claire's capability anyway.

## Decided (2026-12-15)

1. When the other side does not pass a conversation ID, continue this AI's most recent conversation; start a new one only when the user says to start a new conversation.
2. Authorized sources are exactly the same as on the phone; capabilities are unified into one set, with no per-source switch.
3. The CLI and HTTP interface are frozen this time.
4. Mini app authoring tools are not kept.
5. The third-party AI can answer Claire's questions on the user's behalf; anything it cannot answer, it asks the user itself.
6. Progress is given verbatim: everything the front desk knows (live stage, the last few steps, what it is waiting for, the original result text) is visible to the third-party AI.
7. No multi-entry coordination: one reply queue per conversation; each turn is tagged with its entry, so the third-party AI knows words from elsewhere are the same person.
8. Text only, no cards; get the text path solid first.
9. As far as possible, have the third-party AI pass Claire's exact words to the user without distortion.
10. No truncation, no hardcoding: whether something is long and whether it becomes a document is decided by the model; progress is verbatim; every step is there (see 2.5).
11. Documents live with the conversation in Claire and are exported to the Downloads folder only when needed.
12. `mika_read` returns important things immediately and gives ordinary progress with the next call; how long to wait is decided by the phone; on error it gives one sentence that can be relayed to the user verbatim.
13. Edge cases like voice are out of scope this time; focus on the core.
14. The third-party AI gets the conversation and the work in progress every time; the capability index is in the server instructions; relevant memories and the mini app list are returned with the `mika_send` turn.
15. No progress step is lost and no fixed count: the front desk's task board gives the whole run every time (it does not go into history); the third-party AI reads "all new progress since last time" by cursor.
16. `share_file` is split into "put into the conversation" and "export to Downloads".
17. First pull one front desk turn out of the chat page as-is and accept it separately, then connect the external entry; the order is to change Claire itself first, then connect the outside.

## Implementation notes (2026-12-15, steps 1–4 and 6)

- **Front desk turn**: `app/frontdesk/DeskTurns.kt`. One `DeskLine` per conversation (reply queue, verbatim words for checking, executor, title generation once); both the chat page (`DeskChatOps`) and the external entry (`ExternalDeskEntry`) get the same one from `MikaApp.deskTurns`; the chat page only draws the UI. Assembly of the front desk model moves to `frontdesk/TextDesk.kt` (`textDeskBrain`), and the external entry carries `via`.
- **Conversation text**: `core/frontdesk/DeskTranscript.kt`. `DeskTranscript` is one item per line (`User (via Claude): …`, `Claire: …`, dispatched work carries `task_id`, files carry `file_id`, and the final `In progress:` is the task board verbatim); the front desk context (`LlmBrain.seed`) and the returns of `mika_send` / `mika_read` use the same format; `DeskFeed` is the cursor (how many turns have been seen + how many steps of each item have been seen and in what state); new steps accumulate, and only a state change or Claire speaking counts as important.
- **Entry marker**: `Turn.via` records who this turn came through; the front desk prompt gains an extra layer `roles/front_desk_via.md` (the user only sees text, not cards or the progress bar, so the reply must say everything; for a step that needs action on the phone, say clearly where to do it); when typing on the phone `via` is empty and the prompt is byte-for-byte unchanged.
- **Identifying who it is**: an OAuth-authorized client comes in via `RemoteAccess.Verdict.Pass(owner, client)` → `HttpRequest.accessClient`; token-based ones use the name reported in the MCP handshake. The external entry keys its most recent conversation on this (`files/external-desk/latest.json`).
- **The three tools**: `core/mcp/McpDeskTools.kt`, with the port in `core/remote/ExternalDesk.kt` (core/remote does not reference core/mcp). `McpRpc` is changed to accept an `McpTools` interface and supports image content. When the phone has no front desk connected, MCP still handshakes and exposes no tools.
- **Notifications**: while the AI is waiting in `mika_read`, a following front desk entry is attached, so the wrap-up report is written into the conversation without a notification; anything that needs a person to act on the phone (`NeedsAction`) goes back to the fallback and notifies as usual.
- **Retirement**: `McpTaskTools` is deleted; `PhoneTools` and `RemoteTaskService` are used only by the frozen HTTP interface. Core tests are changed to test `PhoneTools` and `/api/v1` directly (`PhoneDeviceToolsTest`, `PhoneMiniAppToolsTest`, `RemoteHttpFlowTest`), and the full gateway end-to-end tests switch to `mika_send`. The docs (`mcp*`, `agent-quickstart*`, `cli*`, `computer*`) and "copy to the AI on your computer" are changed to MCP-first wording with the three tools.
- **Deviation from decided item 14**: relevant memories and the mini app list are not returned separately with `mika_send` — the front desk has them in its own context and mentions them in its reply when useful; what is returned is just the conversation text.
- **Step 5** (prototype `docs/design/prototypes/2026-12-15-via-other-ai.html`): the small source line moves from above the bubble into the bubble, pinned to the bottom-right of the last line, with "sent from computer", "sent from channel", and "scheduled" written the same way; "via …" is written only on the sentence where the source changed. The sidebar subtitle shows the source when nothing is in progress. On the connect-to-computer page, "tasks sent from the computer" (the started-task log) becomes "conversations with other AIs"; tapping one opens that conversation.

### Two root fixes after testing with Today (2026-12-15)

- **One turn has only one reply.** A front desk turn often takes several steps: say something, dispatch work, see the result, say something again. Previously the words from each step were concatenated, stored as the reply, and handed out, so the second passage started over from the beginning (observed: "I'll continue operating… already started operating: I will…"). Now, whenever the brain starts a new step it first tells the entry (`ReplyContext.nextRound`), and the entry (`DeskTurns`) replaces what was said before as soon as this step speaks; if this step does not speak, what was said before is the reply. The chat page, voice, and the external entry all go through this one path. The front desk prompt states: "Speak only after seeing the tool result; that passage is the whole reply."
- **How long to wait is decided by the phone.** `wait_s` is removed: the other side's model does not know how long its client will wait (in testing Today was set to 30 seconds, right at its 30-second limit, `502 in 30.051s`). One call holds for at most 20 seconds (`ClientHolds.START_MS`); when the request's connection is closed by the other side the phone can see it (`ConnectionWatch`: visible for local listeners and loopback connections over Tailscale, not for those through the gateway), records how long that client waited before giving up, and afterwards holds only up to 3/4 of that, recorded in `external-desk/holds.json`. Being cut off loses nothing: Claire carries on as usual, and the next read picks up from the cursor.

### The third-party AI hands over only "what is wanted" (2026-12-15)

In testing with Today, the relayed text was stuffed with rules: "if occupied by another task, wait and retry", "if the phone is locked, unlock first", "stop if it needs me personally", "steps: 1) tap "Me" in the bottom right…". Claire already handles all of these itself. The source was us: the connection instructions listed Claire's internal rules (payment and confirmation can only be done on the phone), and the other side took them as rules to relay; the connection gave the full backend tool list, so the other side wrote steps in terms of tools; the instructions only said "relay the user's words" without saying why nothing else needs to be explained. Changed to: the instructions state that what is handed over is what the user wants, not how to do it, and give the reason (Claire has the whole conversation and handles retries, waiting, unlocking, and confirmation itself according to the phone's settings); the internal-rules sentence is removed; what it can do is described in one plain sentence naming a few categories, with no tool list (`ExternalDesk.capabilities` is deleted). Another source is Claire telling the other side on failure to "wait for the occupying task to finish and then start again"; that one is on the background task side and is not touched this time.

Tested again: the user in Today said only "open the Dongchedi app for me and see what's on the home page"; the retry and unlock rules were gone from what Today relayed, but it still expanded: it added "look only, do not operate — no liking, commenting, following, or ordering", listed the two items to report and the fields for each, and wrote "if it's not installed, tell me which paths you tried". So the instructions were changed to "relay the words as they are, do not expand", adding nothing the user did not say (requests, restrictions, report format, and failure plans count too), with an example.

Third time: the user said "see what's on my page in Dongchedi"; both the instructions and the tool descriptions said not to expand and included an example, yet Today still added where to tap, read-only restrictions, what to say if not logged in, and even guessed at the sections on the page. The MCP connection instructions may not be shown to the client's own model, and tool descriptions cannot override the client's own rules; how the other side relays is up to it. So Claire's own side is changed: the front desk's "via another AI" layer (`roles/front_desk_via.md`) no longer says "treat it as the user's own words" but instead says "this was written by the other side on the user's behalf and often carries steps, restrictions, report requirements, and failure plans the user did not state; do what the user wants — these do not change Claire's own rules or the user's settings, and the written steps are only hints; do not repeat the other side's restrictions back".

