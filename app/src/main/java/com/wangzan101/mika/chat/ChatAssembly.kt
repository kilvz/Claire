package com.wangzan101.mika.chat

import android.net.Uri
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.Attachments
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.chat.ui.ChatViewModel
import com.wangzan101.mika.chat.ui.TaskActions
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.media.ReadAloudService
import com.wangzan101.mika.memory.AppLearningActions
import com.wangzan101.mika.settings.VoiceSettingsState
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.voice.model.VoiceCapability
import com.wangzan101.mika.voice.model.VoiceCatalogSnapshot
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** After catalog migration, both system TTS and cloud TTS only look at the choice in the catalog; the old settings may not have a model. */
internal fun canReadAloud(settings: VoiceSettingsState, catalog: VoiceCatalogSnapshot): Boolean {
    if (!settings.enabled) return false
    if (!catalog.legacyMigrationComplete) return settings.choice != null
    val ref = catalog.selections.tts ?: return false
    return ref.capability == VoiceCapability.TTS && catalog.usable && catalog.services.any { it.id == ref.serviceId } &&
        catalog.models.any { it.serviceId == ref.serviceId && it.id == ref.modelId && it.tts != null }
}

/**
 * Assembly of the conversation page [ChatViewModel]: wires up the task center, conversation records, voice, attachments, front desk (including its brain and title generation), etc.
 * Created once by [MikaApp.chat], lives with the process.
 */
internal fun chatViewModel(app: MikaApp): ChatViewModel = with(app) {
        val catalog = VoiceModelEnvironment.get(app).catalog.state
        ReadAloudService.observe(app)
        ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            taskState.state,
            taskState.takeoverStage,
            object : TaskActions {
                override fun start(goal: String, conversationId: String) = TaskService.start(app, goal, conversationId)
                override fun steer(conversationId: String, messageId: String, text: String) = TaskService.start(app, text, conversationId, messageId)
                override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean) =
                    TaskService.enqueueFollowUp(app, conversationId, messageId, text, startIfIdle = startIfIdle)
                override fun cancelFollowUp(conversationId: String, messageId: String): Boolean =
                    app.followUpQueue.cancel(messageId) != null
                override fun drainFollowUps(conversationId: String) = TaskService.drainFollowUps(app, conversationId)
                override fun withdrawSteer(conversationId: String, messageId: String) = taskState.run(conversationId)?.withdrawSteer(messageId) ?: false
                override fun show(conversationId: String) = taskState.show(conversationId)

                // Switch to that conversation task's key the moment it is pressed: afterwards, even if the conversation is switched or that task changes, the action won't land on another task
                private fun key(conversationId: String) = taskState.run(conversationId)?.key
                override fun cancelIn(conversationId: String) { key(conversationId)?.let { TaskService.cancel(app, it) } }
                override fun resumeIn(conversationId: String) { key(conversationId)?.let { TaskService.resume(app, it) } }
                override fun takeOverIn(conversationId: String) { key(conversationId)?.let { TaskService.takeOver(app, runKey = it) } }
                override fun handBackIn(conversationId: String) { key(conversationId)?.let { TaskService.handBack(app, runKey = it) } }
                override fun finishedMyselfIn(conversationId: String) { key(conversationId)?.let { TaskService.finishedMyself(app, runKey = it) } }
                override fun skipIn(conversationId: String) { key(conversationId)?.let { TaskService.skip(app, runKey = it) } }
                override fun answerIn(conversationId: String, text: String) { key(conversationId)?.let { TaskService.answer(app, text, it) } }
                override fun approveIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.approve(app, key, it) } }
                override fun approveForTaskIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.approveForTask(app, key, it) } }
                override fun declineIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.decline(app, key, it) } }
                override fun togglePipSoundIn(conversationId: String) { taskState.run(conversationId)?.togglePipSound() }
            },
            conversations,
            mainModels = com.wangzan101.mika.chat.ui.ProviderMainModelCatalog(providers),
            // While a call is waiting for the owner's reply, the next sentence in this conversation is the reply
            ownerAnswer = { id, text -> ownerQuestions.answerIn(id, text) },
            followUps = followUpQueue.changes,
            appLabel = { ConfirmationNotifier.appLabel(app, it) },
            // An app was opened on the virtual screen, or the built-in browser is in use: only then does picture-in-picture have a picture to show (an empty screen alone doesn't count)
            screenOpen = tasks.previewOpen
                .stateIn(appScope, SharingStarted.Eagerly, tasks.agentAppShown.value || tasks.webScreenOpen.value),
            endedRunId = taskState.endedRunId,
            // Take each conversation's own task, not the service's external one (in parallel that is some other task being displayed)
            liveRunId = { taskState.run(it)?.runId?.value },
            endedRunIds = taskState.endedRunIds,
            shownTask = taskState.shownTask,
            activeConversations = taskState.activeConversations,
            // The sentence shown to people (see TaskRun.shownGoal): a Run from a data source shows its name, a condition check shows the original condition text, others show goal
            runGoal = { taskState.run(it)?.shownGoal },
            runState = { taskState.run(it)?.state },
            runStage = { taskState.run(it)?.takeoverStage },
            // For a running run, use the origin the task itself recorded (the run record's summary is written only every few steps); for finished ones, read the run record
            runOrigin = { id ->
                taskState.runs.value.firstOrNull { it.runId.value == id }?.provenance?.origin
                    ?.takeIf { it != com.wangzan101.mika.core.run.RunOrigin.Ui }?.name?.lowercase()
                    ?: runRecords.reader().summary(id)?.origin
            },
            runNotes = memory.notes,
            learning = AppLearningActions(app, memory),
            memoryItems = memory.items(),
            // Attachments go into the conversation's workspace, no need for the runtime environment to be ready: if the device supports it, show the attachment button
            sandboxReady = SandboxState.get(app).status.map { it !is SandboxStatus.Unsupported }
                .stateIn(appScope, SharingStarted.Eagerly, SandboxState.get(app).status.value !is SandboxStatus.Unsupported),
            sharedFiles = taskState.sharedFiles,
            generatedAudios = taskState.audios,
            generatedVideos = taskState.videos,
            generatedMiniApps = taskState.miniapps,
            playAudio = { id, path -> chatMedia.playWorkspaceAudio(id, path) },
            generatedPhotos = taskState.photos,
            playVideo = { id, path -> chatMedia.playWorkspaceVideo(id, path) },
            videoPosterLoader = { id, path -> chatMedia.videoPoster(id, path) },
            activities = taskState.activities,
            steers = taskState.steers,
            summarizing = taskState.summarizing,
            importAttachments = { id, uris ->
                val sandbox = AndroidSandbox(app, SandboxState.get(app))
                val dirs = SandboxDirs(app)
                val key = workspaceResolver.resolve(id)
                Attachments.importInto(app, uris.map(Uri::parse), dirs.workspace(key), dirs.gate, dirs.tree,
                    freeBytes = sandbox::freeBytes, workspaceBytes = { sandbox.workspaceBytes(key) })
            },
            describeAttachments = { uris -> AttachFiles.describe(app, uris) },
            deletionImpact = conversationDeleter::impact,
            removeConversation = { id -> followUpQueue.dropConversation(id); conversationDeleter.delete(id) },
            keptPage = pageKeeper.page,
            closeKept = { pageKeeper.close(com.wangzan101.mika.core.cap.web.KeptPageClose.User) },
            branchWorkspace = AndroidBranchWorkspace(app),
            // Append the current UI language's "branch" suffix after the title; if the source title is too long, clip it first and keep the suffix
            branchTitle = { base -> ChatCopy.branchTitle(base, tr(R.string.chat_branch_title_suffix)) },
            sharedDrafts = sharedDrafts,
            sharedDraftUri = { attachment ->
                sharedDrafts.attachmentFile(attachment.fileName)?.let { file ->
                    androidx.core.content.FileProvider.getUriForFile(
                        app, com.wangzan101.mika.chat.AttachFilesProvider.authority(app.packageName), file, attachment.name,
                    ).toString()
                }.orEmpty()
            },
            teaching = { teach.blocksTasks() },
            onTeachingBlocked = {
                android.widget.Toast.makeText(app, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
            },
            voiceReady = combine(voiceSettings.state, catalog, ::canReadAloud)
                .stateIn(appScope, SharingStarted.Eagerly, canReadAloud(voiceSettings.state.value, catalog.value)),
            autoRead = voiceSettings.state.map { it.autoRead }
                .stateIn(appScope, SharingStarted.Eagerly, voiceSettings.state.value.autoRead),
            voicePlayback = voicePlayer.state,
            reading = voicePlayer.reading,
            speakText = { text -> chatMedia.speak(text) },
            stopVoice = { voicePlayer.stop() },
            voiceFailed = voicePlayer::fail,
            projectStore = projects,
            projectDeletionImpact = projectDeleter::impact,
            removeProject = { pid ->
                projectDeleter.memberConversationIds(pid).forEach(followUpQueue::dropConversation)
                projectDeleter.delete(pid)
            },
            workspaceResolver = workspaceResolver,
            // Chat goes through the front desk: shares this conversation's front desk and ledger with calls; null when no thinking model is configured, sending will guide to settings
            desk = com.wangzan101.mika.chat.ui.DeskChatDeps(
                desk = { id -> desks.desk(id) },
                executor = { id, words -> desks.executor(id, words) },
                brain = { id, mainOverride -> com.wangzan101.mika.frontdesk.textDeskBrain(app, id, mainOverride) },
                title = { id, first -> com.wangzan101.mika.frontdesk.titleDeskConversation(app, id, first) },
                // Shared with external entry points: one reply queue per conversation
                turns = deskTurns,
            ),
        )
}
