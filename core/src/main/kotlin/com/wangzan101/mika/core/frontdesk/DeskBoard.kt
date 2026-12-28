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

    /** The thing waiting on the user, listed verbatim (question, what to take over, prerequisites to handle first; options included when present). */
    private fun need(need: DeskNeed?): String? {
        val prompt = need?.prompt ?: return null
        val options = need.options?.takeIf { it.isNotEmpty() }?.joinToString(" | ", " (options: ", ")").orEmpty()
        return "waiting on the user for: $prompt$options"
    }

    /**
     * For running and needs-you tasks, list every step taken so far (oldest first, no step dropped); other states list only the current line.
     * The task board is a note appended at the end of each request and does not enter conversation history, so give the full history every time rather than only what is new since "last seen".
     */
    private fun progress(view: DeskTaskView): String? = when (view.state) {
        DeskTaskPhase.Running, DeskTaskPhase.NeedsYou -> view.steps.takeIf { it.isNotEmpty() }?.joinToString(" → ") { it.text } ?: view.line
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
