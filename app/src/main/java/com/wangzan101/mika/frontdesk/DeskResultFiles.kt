package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.core.workspace.FileNames
import android.content.Context
import android.net.Uri
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.core.cap.sandbox.ShareRules
import com.wangzan101.mika.core.frontdesk.DeskDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Files a task hands to the user (recorded in the latest turn of its child conversation, see [DeskNotifier.taskOutput]); used by the front desk in two places:
 * When the user asks for result details, the front desk reads text documents in full ([documents]); when dispatching a new task from this result, these files are placed into the new task's workspace ([carry]).
 */
internal object DeskResultFiles {
    /** Documents read to the front desk as text; others (images, spreadsheets, archives...) only get their names. */
    private val TEXT = setOf("md", "markdown", "txt", "csv", "tsv", "json", "html", "htm", "xml", "yaml", "yml", "log")

    fun documents(context: Context, conversations: ConversationStore, taskId: String): List<DeskDocument> =
        DeskNotifier.taskOutput(conversations, taskId).files.map { f ->
            val text = if (f.name.substringAfterLast('.', "").lowercase() in TEXT) {
                runCatching { context.contentResolver.openInputStream(Uri.parse(f.uri))?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            } else null
            DeskDocument(f.name, text)
        }

    /** Copies the files task [sourceTask] handed to the user into [child]'s /workspace/inbox/, returning the placed (sandbox path, byte count); unreadable ones are skipped. */
    suspend fun carry(context: Context, conversations: ConversationStore, sourceTask: String, child: String): List<Pair<String, Long>> {
        val files = DeskNotifier.taskOutput(conversations, sourceTask).files
        if (files.isEmpty()) return emptyList()
        val dirs = SandboxDirs(context)
        val root = dirs.workspace(WorkspaceResolver.resolveFor(context, child))
        return dirs.tree.shared {
            withContext(Dispatchers.IO) {
                files.mapNotNull { f ->
                    runCatching {
                        val input = context.contentResolver.openInputStream(Uri.parse(f.uri)) ?: return@runCatching null
                        input.use {
                            val (name, out) = dirs.gate.createNumbered(root, INBOX, FileNames.fit(f.name.takeIf(ShareRules::plainName) ?: "file"))
                            out.use { g -> "/workspace/$INBOX/$name" to it.copyTo(g.output()) }
                        }
                    }.getOrNull()
                }
            }
        }
    }

    private const val INBOX = "inbox"
}
