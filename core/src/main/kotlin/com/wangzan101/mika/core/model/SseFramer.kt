package com.wangzan101.mika.core.model

/**
 * SSE framing: lines are fed in one at a time, `data:` lines are accumulated, and an empty line joins them into one event that is handed over; other fields (event:, id:, comments) are ignored.
 * Shared by streaming reads and the case where "the whole reply is actually SSE".
 * 数据为空白的事件(有的网关用空的 `data:` 行保活)不交出:它不带内容,各家协议都没有空负载的事件,
 * 交给下游只会被当成坏 JSON 打断整条回复。
 */
internal class SseFramer {
    private val data = mutableListOf<String>()

    /** Feeds one line; returns the event when this line finished one, otherwise null. */
    fun feed(line: String): String? = when {
        line.isEmpty() -> flush()
        isData(line) -> { data += payload(line); null }
        else -> null
    }

    /** 交出还没遇到空行的那件事件(流结束时调用);没有或数据为空白就返回 null。 */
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
         * 这一行带内容:`data:` 且去掉前缀和一个空格后不空。数据为空白的事件只是保活(见类注释),
         * 流式读的停顿看门狗和注释行一样不算它。
         */
        fun carriesData(line: String): Boolean = isData(line) && payload(line).isNotBlank()

        private fun payload(line: String) = line.removePrefix("data:").removePrefix(" ")
    }
}
