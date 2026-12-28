package com.wangzan101.mika.chat

import com.wangzan101.mika.core.agent.Turn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * After the personal assistant is retired, its long-term main conversation (`files/personal/main-v1.json`) is moved into the sidebar as an ordinary conversation, with the original text intact.
 * Checked on every launch: if the old file exists, move it (same for one brought back by restoring an old backup); after moving, clean up the old main conversation and replays, keeping the recovery copy.
 * The conversation ID reuses [CONVERSATION_ID], so notifications and memory sources that previously pointed to the personal assistant now open this conversation.
 */
object PersonalHistoryImport {
    const val CONVERSATION_ID = "personal-main"

    @Serializable internal data class Message(val role: String, val text: String, val at: Long = 0)
    @Serializable internal data class State(val messages: List<Message> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }

    /** Returns true if it was moved. An unreadable old file is left as is, not deleted. */
    fun run(filesDir: File, store: ConversationStore, title: String): Boolean {
        val dir = File(filesDir, "personal")
        val file = File(dir, "main-v1.json").takeIf { it.isFile } ?: File(dir, "main-v1.json.bak").takeIf { it.isFile }
        if (file == null) {
            if (dir.isDirectory) cleanReplays(dir)
            return false
        }
        val state = runCatching { json.decodeFromString<State>(file.readText()) }.getOrNull() ?: return false
        val imported = store.import(CONVERSATION_ID, turns(state.messages))
        if (imported) store.rename(CONVERSATION_ID, title)
        File(dir, "main-v1.json").delete()
        File(dir, "main-v1.json.bak").delete()
        cleanReplays(dir)
        return imported
    }

    private fun cleanReplays(dir: File) {
        File(dir, "replays").deleteRecursively()
        dir.delete() // Only deletes an empty directory; keeps files saved aside by older versions such as main-v1.json.unreadable-*.
    }

    /** Each user message starts a turn; the assistant replies that follow (including task results) are appended to that turn's answer; leading replies with no user message are merged into the first turn. */
    internal fun turns(messages: List<Message>): List<Turn> {
        val out = mutableListOf<Turn>()
        val lead = mutableListOf<String>()
        for (m in messages) {
            val text = m.text.trim()
            if (text.isEmpty()) continue
            if (m.role == "user") {
                out += Turn(userText = text, status = "succeeded", atMs = m.at.takeIf { it > 0 })
            } else if (out.isEmpty()) {
                lead += text
            } else {
                val last = out.last()
                out[out.lastIndex] = last.copy(outcome = listOf(last.outcome, text).filter { it.isNotEmpty() }.joinToString("\n\n"))
            }
        }
        if (lead.isNotEmpty() && out.isNotEmpty()) {
            out[0] = out[0].copy(outcome = (lead + out[0].outcome).filter { it.isNotEmpty() }.joinToString("\n\n"))
        }
        return out
    }

}
