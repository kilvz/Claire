package com.wangzan101.mika.core.model

/**
 * SSE framing: lines are fed in one at a time, `data:` lines are accumulated, and an empty line joins them into one event that is handed over; other fields (event:, id:, comments) are ignored.
 * Shared by streaming reads and the case where "the whole reply is actually SSE".
 * Events whose data is blank (some gateways keep the connection alive with empty `data:` lines) are not handed over: they carry no content, and no protocol has empty-payload events;
 * handing them downstream would only be treated as bad JSON and break the whole reply.
 */
internal class SseFramer {
    private val data = mutableListOf<String>()

    /** Feeds one line; returns the event when this line finished one, otherwise null. */
    fun feed(line: String): String? = when {
        line.isEmpty() -> flush()
        isData(line) -> { data += payload(line); null }
        else -> null
    }

    /** Hands over the pending event that has not yet met a blank line (called at stream end); returns null if there is none or the data is blank. */
    fun flush(): String? {
        if (data.isEmpty()) return null
        val event = data.joinToString("\n")
        data.clear()
        return event.takeIf { it.isNotBlank() }
    }

    companion object {
        /** This line delivers data (a `data:` field); comments, event / id / retry and blank lines are only stream framing and carry no content. */
        fun isData(line: String): Boolean = line.startsWith("data:")

        /**
         * This line carries content: it is `data:` and non-blank after stripping the prefix and one space. Blank-data events are just keep-alive (see class comment),
         * the streaming read's stall watchdog does not count them, just like comment lines.
         */
        fun carriesData(line: String): Boolean = isData(line) && payload(line).isNotBlank()

        private fun payload(line: String) = line.removePrefix("data:").removePrefix(" ")
    }
}
