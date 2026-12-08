package com.wangzan101.mika.miniapp

import android.content.Context
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.miniapp.MiniAppHost
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.workspace.SandboxPaths
import com.wangzan101.mika.settings.MikaPause
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.modelFor
import com.wangzan101.mika.settings.readTimeoutMsFor
import com.wangzan101.mika.task.TaskService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * What the small application port requires the App to do (design draft §7.5, §13): Pause to watch [MikaPause]; ask_mika is sent into the dialogue bound to the small application
 *(If it has not been tied, open a new one and bind it); ai adjusts the lightweight model (the main model is not configured); the script runs in the sandbox workspace `miniapp-<id>` dedicated to small applications, limited to 60 seconds。
 */
class AndroidMiniAppHost(context: Context) : MiniAppHost {
    private val app = context.applicationContext

    override fun paused(): Boolean = MikaPause.get(app).paused()

    override fun scriptsAvailable(): Boolean = SandboxState.get(app).status.value !is SandboxStatus.Unsupported

    override suspend fun askMika(appId: String, goal: String): String {
        val conversation = MiniApps.get(app).conversationFor(appId) ?: error("no mini app $appId")
        TaskService.startFromPage(app, goal, conversation)
        return "started"
    }

    override suspend fun ai(appId: String, prompt: String): String {
        val reply = model().complete(
            Prompts.role("miniapp_ai"),
            listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.Mika)),
            emptyList(),
        )
        return reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim()
    }

    /** The same analysis as [model] (lightweight model, not equipped with the main model): its read timeout plus margin for one request.*/
    override fun aiQuietMs(appId: String): Long {
        val providers = ProviderStore.get(app)
        val read = if (providers.modelFor(ModelRole.Light) != null) providers.readTimeoutMsFor(ModelRole.Light)
            else providers.readTimeoutMsFor(ModelRole.Main)
        return (read ?: return MiniAppHost.DEFAULT_AI_QUIET_MS) + MiniAppHost.AI_QUIET_MARGIN_MS
    }

    /**
     * Change the entire scripts/ in the version directory into the workspace (along with [file] itself, in case it is not under scripts/), enter and write
   * `/workspace/.mika/miniapp-input.json`, `python3 <script> <input>`; timeout and non-zero exit are thrown, and the port is changed to script_failed。
     */
    override suspend fun script(appId: String, file: File, input: String): String {
        val sandbox = AndroidSandbox(app, SandboxState.get(app))
        val status = sandbox.awaitReady(READY_WAIT_MS)
        if (status !is SandboxStatus.Ready) error("the sandbox is not ready ($status)")
        val pkg = generateSequence(file.parentFile) { it.parentFile }.firstOrNull { File(it, APP_JSON).isFile }
            ?: error("${file.name} is not inside a mini app version")
        val script = file.relativeTo(pkg).invariantSeparatorsPath
        val workspace = WORKSPACE_PREFIX + appId
        val dirs = SandboxDirs(app)
        sandbox.tree.shared {
            withContext(Dispatchers.IO) {
                val ws = dirs.workspace(WorkspaceKey.Conversation(workspace)).apply { mkdirs() }
                // Scripts left over from the old version will not be retained: press this version to replay each time
                runCatching { dirs.gate.deleteTree(ws, SCRIPTS) }
                val copies = pkg.resolve(SCRIPTS).walkTopDown().filter { it.isFile }.map { it.relativeTo(pkg).invariantSeparatorsPath }.toSet() + script
                copies.forEach { rel -> dirs.gate.replace(ws, rel, pkg.resolve(rel).readBytes()) }
                dirs.gate.replace(ws, INPUT, input.toByteArray(Charsets.UTF_8))
            }
        }
        val root = SandboxPaths.WORKSPACE
        val r = sandbox.run(workspace, listOf("python3", "$root/$script", "$root/$INPUT"), null, SCRIPT_TIMEOUT_MS) {}
        if (r.timedOut) error("the script ran longer than ${SCRIPT_TIMEOUT_MS / 1000} s")
        if (r.exitCode != 0) error("the script exited with code ${r.exitCode}: ${r.output.trim().takeLast(ERROR_TAIL)}")
        return r.output
    }

    private fun model(): ChatModel {
        val providers = ProviderStore.get(app)
        return providers.modelFor(ModelRole.Light) ?: providers.modelFor(ModelRole.Main) ?: error("no model is set up")
    }

    private companion object {
        const val APP_JSON = "app.json"
        const val SCRIPTS = "scripts"
        const val INPUT = ".mika/miniapp-input.json"
        const val WORKSPACE_PREFIX = "miniapp-"

        /** Design Draft §7.5: Script actions are limited to 60 seconds.*/
        const val SCRIPT_TIMEOUT_MS = 60_000L

        /** The maximum amount of time to wait while the running environment is still being prepared (first unpacking).*/
        const val READY_WAIT_MS = 120_000L

        /** The output tail brought back on failure.*/
        const val ERROR_TAIL = 500
    }
}
