package com.wangzan101.mika.core.frontdesk

/** The front desk's task board: lists the tasks dispatched in this conversation as a few lines and puts them in the front desk's context each turn, so it can talk from them without looking anything up. */
object DeskBoard {
    /** One line per task: id, title, state (with queue position when queued) and progress; null when there are no tasks. */
    fun render(views: List<DeskTaskView>): String? = views.takeIf { it.isNotEmpty() }?.joinToString("\n") { view ->
        val state = when (view.state) {
            DeskTaskPhase.Queued -> view.position?.let { "queued (position $it)" } ?: "queued"
            else -> word(view.state)
        }
        listOfNotNull("- task_id ${view.taskId}", view.title, state, progress(view), need(view.need)).joinToString(" · ")
    }

    /**
     *The thing waiting for the user is listed in the original text (problem, what needs to be done, and the prerequisites that need to be done first; when options are included, options are included): the quotation marks are stripped off the progress line and cut to 40 words.,
     *The button names and names mentioned in the question such as "turn on" are exactly what the user should do. Without the front desk, you can only guess and paraphrase (real machine 27e: said to go to the system settings to open)。
     */
    private fun need(need: DeskNeed?): String? {
        val prompt = need?.prompt?.take(DESK_RESULT_MAX_CHARS) ?: return null
        val options = need.options?.takeIf { it.isNotEmpty() }?.joinToString(" | ", " (options: ", ")").orEmpty()
        return "waiting on the user for: $prompt$options"
    }

    /** Running and needs-you tasks list their latest progress lines (oldest first); other states list only the current line. */
    private fun progress(view: DeskTaskView): String? = when (view.state) {
        DeskTaskPhase.Running, DeskTaskPhase.NeedsYou -> view.recent.takeIf { it.isNotEmpty() }?.joinToString(" → ") ?: view.line
        else -> view.line
    }

    private fun word(phase: DeskTaskPhase): String = when (phase) {
        DeskTaskPhase.Running -> "running"
        DeskTaskPhase.Queued -> "queued"
        DeskTaskPhase.NeedsYou -> "needs_you"
        DeskTaskPhase.Done -> "done"
        DeskTaskPhase.Failed -> "failed"
        DeskTaskPhase.Cancelled -> "cancelled"
    }
}
