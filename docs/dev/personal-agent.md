# Personal assistant mode (first version)

Open a long-term retained personal master session. After turning on "Open Personal Assistant at Startup" in "Settings › Preferences", Mika directly enters the Personal Assistant when starting up. There is also an extra line for "Personal Assistant" in "Settings › Capabilities"; there is no entry in the sidebar. Chat inherits the main model in the model settings, and execution tasks inherit Mika's approval, takeover, resource queuing, and run recovery. The personal assistant will not actively send messages to you; it is another "active ability" (Settings › Ability) that reads notifications and gives reminders. Reminders appear on the floating capsule and do not enter the main personal session.

## Messages and execution

- `core/personal/PersonalAgent.kt` is a testable coordinator that uses the existing ChatModel protocol. Model calls come from the host model source and record usage as usual.
- The main chat uses a separate inbox queue and does not take up a TaskCenter execution slot. New text is recorded into the main conversation immediately, and the next batch is consumed once the current reply has been handled; continuous input does not automatically become interruptions of a background task.
- The model provides delegate_task, revise_task, cancel_task, remember, recall_history. It delegates only for explicit action requests; it revises the corresponding task only for explicit additions; ordinary discussion stays as chat.
- Before delegating, it saves the task and a separate conversationId, then calls TaskService. Background tasks may queue due to resource limits, while the main chat can still reply.
- Revision and stop only accept taskIds registered by the personal assistant. The main chat does not directly get device tools. Takeover, confirmation and answers are handled through the task card, which opens the original task page.
- Repeated delegation in the same turn is deduplicated, and a failed start clearly shows failure; a process restart does not automatically replay actions that may already have run.
- PersonalRuntime recovers progress and results from task state and the original conversation results. Terminal state and the delivery flag are persisted in the same write, so repeated refreshes do not send results twice. A delayed closing statement updates the same message.

## Continuity and storage

`files/personal/main-v1.json` uses Android AtomicFile for atomic writes, saving the original messages, task correspondences, summaries and coverage boundaries. After reopening or a restart it still uses this main conversation, and summaries do not delete the original text. When reading fails, the original file is kept as a backup and a notice is shown.

Longer history is organized into rolling summaries, keeping a recent range for picking up the conversation, and history is limited by the model's context budget. recall_history searches the full original text by keyword. Opening the chat jumps straight to the latest message and renders older messages on demand. The first read still parses the whole local record file.

Long-term facts and preferences use the existing encrypted memory store and respect the master switch. Writing is only allowed when the user explicitly asks to remember something, with the real original source attached, and it still goes through sensitive-information filtering. Model settings and memory management reuse the existing pages.

After the process is killed, an unfinished main chat reply is marked as interrupted the next time it is opened, and turns with actions are not automatically retried. Task execution uses the existing recovery mechanism; no promise of always being online or resuming mid-way through device operations.

## Native UI

- PersonalAgentScreen uses floating avatars and original chat input boxes, supports pressing and holding to speak and keyboard to send. Assistant replies are rendered using Markdown and support tables.
- Click your avatar to open mission, memory and skill pop-ups. The execution progress is concentrated under the avatar. Click on the progress to open the task details.
- When performing mobile tasks, the mobile phone screen will be displayed on the right side of the avatar. Click to zoom in, and the bottom progress bar is on the far right by default. Drag to the left to review, drag back to the far right or click "Return to real time" to continue following the task. Replay of completed tasks can be opened from the task details.
- Playback uses low frame rate JPEG sequences with at least 500 milliseconds between samples. Files are saved in the application private directory, and the total limit for all playbacks is 100 MB. Prioritize the oldest non-recording playbacks.
- Route.Personal: Enter from "Personal Assistant" in startup or settings; the original independent dialogue is retained.
- Go to the original task page for task details to view the complete process, approve or take over; return to the personal assistant and it will still be the original main session.
- Stop targeting acts on the selected task, and other execution controls follow the state actually supported by the task page.
- The new interface copywriting is mainly in Chinese; multi-language copywriting and streaming display can be polished later.

## Verification

Core tests cover: ordinary chat and history continuity, still being able to chat after delegation, revision ownership, deduplication of repeated delegation, rejection of unknown taskIds, continuous input, no replay after restart, honest errors with no model, stop not falsely reporting success, summaries not deleting the original text, and the closing statement not being delivered twice.

There are also regression tests for ChatViewModel, the playback store, preview and the draggable timeline. Scripted-model tests, emulator interaction and real-model real-device experience are accepted separately.
