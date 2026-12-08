# Personal assistant mode (first version)

打开长期保留的个人主会话。在「设置 › 偏好」打开「启动时打开个人助手」后，Mika 启动时直接进入个人助手，「设置 › 能力」里也多出一行「个人助手」；侧栏里没有入口。聊天沿用模型设置中的主模型，执行任务沿用 Mika 的审批、接管、资源排队和运行恢复。个人助手不会主动发消息找你；读通知、给提醒的是另一项「主动能力」（设置 › 能力），提醒出现在悬浮胶囊上，不进个人主会话。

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

- PersonalAgentScreen 使用悬浮头像与原有聊天输入框，支持按住说话和键盘发送。助手回复沿用 Markdown 渲染，支持表格。
- 点头像打开任务、记忆和技能弹窗。执行进度集中在头像下方，点进度可打开任务详情。
- 执行手机任务时，头像右侧显示手机画面。点开可放大，底部进度条默认在最右侧。向左拖可回看，拖回最右或点“回到实时”可继续跟随任务。已结束的任务可从任务详情打开回放。
- 回放使用低帧率 JPEG 序列，采样间隔至少 500 毫秒。文件保存在应用私有目录，所有回放合计上限为 100 MB。优先清理最旧的非录制中回放。
- Route.Personal：从启动或设置里的「个人助手」进入；原有独立对话保留。
- 任务详情进入原任务页，查看完整过程、批准或接管；返回个人助手仍是原主会话。
- 停止定向作用于所选任务，其他执行控制沿用任务页实际支持的状态。
- 新增界面文案主要为中文；多语言文案和流式展示可后续打磨。

## Verification

Core tests cover: ordinary chat and history continuity, still being able to chat after delegation, revision ownership, deduplication of repeated delegation, rejection of unknown taskIds, continuous input, no replay after restart, honest errors with no model, stop not falsely reporting success, summaries not deleting the original text, and the closing statement not being delivered twice.

There are also regression tests for ChatViewModel, the playback store, preview and the draggable timeline. Scripted-model tests, emulator interaction and real-model real-device experience are accepted separately.
