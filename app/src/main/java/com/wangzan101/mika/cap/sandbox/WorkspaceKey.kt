package com.wangzan101.mika.cap.sandbox

/**
 * Sandbox workspace identifier: it belongs either to a single conversation ([Conversation]) or to an entire project ([Project]).
 *
 * Conversations and the built-in fixed workspaces (`self-check`, `mcp-settings`) keep their original ID as the wire identifier ([wire]),
 * with a host directory of `c-<id>` (or `h-<hash>`); project workspaces use `p:<id>` as the wire identifier and `p-<id>` as the host directory.
 * Valid conversation IDs contain no `:`, so the two can never collide on disk directories or serialization keys.
 */
sealed interface WorkspaceKey {
    val wire: String

    data class Conversation(val id: String) : WorkspaceKey {
        override val wire: String get() = id
    }

    data class Project(val id: String) : WorkspaceKey {
        init {
            require(isValidProjectId(id)) { "invalid project workspace id: $id" }
        }

        override val wire: String get() = "$PROJECT_PREFIX$id"
    }

    companion object {
        private const val PROJECT_PREFIX = "p:"
        private val PROJECT_ID = Regex("[A-Za-z0-9_-]{1,64}")

        /** Format of a project ID: only letters, digits, `-`, `_`, at most 64 characters; it is also the directory name of the project workspace, with no `:` or path separators. */
        fun isValidProjectId(id: String?): Boolean = id != null && PROJECT_ID.matches(id)

        fun parse(wire: String): WorkspaceKey =
            if (wire.startsWith(PROJECT_PREFIX)) {
                val id = wire.removePrefix(PROJECT_PREFIX)
                if (isValidProjectId(id)) Project(id) else Conversation(wire)
            } else {
                Conversation(wire)
            }
    }
}
