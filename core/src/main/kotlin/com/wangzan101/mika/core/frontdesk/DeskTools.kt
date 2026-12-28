package com.wangzan101.mika.core.frontdesk

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 *Which set of tools should be used at the front desk: when talking to the user himself, dispatching orders, supplementing, relaying answers, canceling, and reading the complete results of a task; when talking to the user on the phone, you can only ask the owner for instructions.。
 *There are no query tools in the front desk: task status and related memories are put into the context each round by the code (see [DeskBackground]), and those who need to check information or surf the Internet are assigned to the background。
 */
enum class DeskToolSet { User, Phone }

/** Front-desk tool definitions (name, description, argument JSON Schema) shaped like realtime voice protocol tools, convertible directly by [LlmBrain.toolSpec]. */
object DeskTools {
    const val DISPATCH = "dispatch_task"
    const val ADD = "add_to_task"
    const val ANSWER = "answer_task"
    const val CANCEL = "cancel_task"
    const val READ_RESULT = "read_task_result"
    const val ASK_OWNER = "ask_owner"

    /** The user's words, used verbatim. */
    private const val WORDS_DESCRIPTION = "What the user actually said, copied word for word; do not rephrase"

    /** Parameters for handing over a finished task's result together with the files it delivered to the user (see [DeskToolExecutor]). */
    const val RESULT_OF = "result_of"
    private const val RESULT_OF_DESCRIPTION = "Optional. The task id of a finished task whose result this work needs " +
        "(to continue from it or act on it). Its result goes along as is, and the files it handed to the user (documents and " +
        "the like) are put into the new work's files; never paste them into words or note."

    /**
     *What the mission sent out can actually do. The front desk only has these tools. If it is not specified, the model will think that the entire environment has no execution capabilities (#1131)。
     *The tools for background tasks change depending on the settings. The ones listed here are those for each task; the prompt word `roles/front_desk.md` has the same paragraph.。
     */
    private const val WORK_CAN = "The work you start runs with far more tools than you have here: it operates apps " +
        "and the user's accounts on the phone, browses the web (search, read pages, download files), runs commands in " +
        "a Linux environment (shell, curl, Python, Node), reads, converts and writes files, and writes, runs and tests code."

    fun specs(set: DeskToolSet): List<JsonObject> = when (set) {
        DeskToolSet.User -> listOf(dispatch(), add(), answer(), cancel(), readResult())
        DeskToolSet.Phone -> listOf(askOwner())
    }

    private fun dispatch() = tool(
        DISPATCH,
        "Start doing something for the user. Use it for every request that needs anything done, never only talked about. " +
            "$WORK_CAN Not having a tool for it here never means it cannot be done: start it. " +
            "One message is one call, even when it asks for several things: the work gets the user's whole message " +
            "and does all of it. Never claim it is done until it reports finished.",
        required = listOf("words", "title"),
    ) {
        string("words", WORDS_DESCRIPTION)
        string("note", "Your own context for the task (what you understood, details agreed earlier). Kept apart from the user's words.")
        string("title", "A short label for the task, a few words, in the user's language: at most 24 characters if it has Chinese, Japanese or Korean, otherwise 60. Just the label, never a sentence or a reply.")
        string(RESULT_OF, RESULT_OF_DESCRIPTION)
    }

    private fun add() = tool(
        ADD,
        "Pass something more the user said to a task that is still running (an extra requirement or a correction).",
        required = listOf("task_id", "words"),
    ) {
        string("task_id", "The task id returned when the task was started.")
        string("words", WORDS_DESCRIPTION)
        string(RESULT_OF, RESULT_OF_DESCRIPTION)
    }

    private fun answer() = tool(
        ANSWER,
        "Answer the question a task is waiting on, with the user's reply. While a task is waiting on the user, " +
            "their next message is that reply, even when it reads like a new request; use this, not dispatch_task.",
        required = listOf("task_id", "words"),
    ) {
        string("task_id", "The task id of the task that asked.")
        string("words", WORDS_DESCRIPTION)
    }

    private fun cancel() = tool(
        CANCEL,
        "Stop a task, only when the user asks to stop it in what they just said.",
        required = listOf("task_id", "words"),
    ) {
        string("task_id", "The task id of the task to stop.")
        string("words", WORDS_DESCRIPTION)
    }

    private fun readResult() = tool(
        READ_RESULT,
        "Read a finished task's whole result together with the files it handed to the user: text documents come in full, " +
            "other files by name. Use it when the user asks about details that are not in what you see.",
        required = listOf("task_id"),
    ) {
        string("task_id", "The task id of the finished task.")
    }

    private fun askOwner() = tool(
        ASK_OWNER,
        "Ask the phone's owner a question when you are not sure what to say on their behalf; wait for the answer before committing to anything.",
        required = listOf("question"),
    ) {
        string("question", "The question for the owner, short and self-contained.")
    }

    private fun tool(name: String, description: String, required: List<String>, properties: JsonObjectBuilder.() -> Unit) =
        buildJsonObject {
            put("type", "function")
            put("name", name)
            put("description", description)
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties", properties)
                put("required", JsonArray(required.map { JsonPrimitive(it) }))
                put("additionalProperties", false)
            }
        }

    private fun JsonObjectBuilder.string(name: String, description: String) {
        putJsonObject(name) {
            put("type", "string")
            put("description", description)
        }
    }
}
