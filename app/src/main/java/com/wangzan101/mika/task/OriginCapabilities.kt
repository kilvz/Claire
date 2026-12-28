package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance

/**
 * Task origin → which capabilities are available, defined only here. [RunToolStage] looks up this table when installing tools,
 * then layers on per-run conditions unrelated to origin (condition checks, read-only, feature switches, the user's own words).
 * The owner's own tasks ([RunProvenance.ownerTask]: on the phone, in the owner's private chat channel, started by a scheduled plan) have the same capabilities as on the phone;
 * only viewing/operating Claire's own UI is reserved for on-phone tasks; group chats, computer (MCP) and subtasks stay restricted as before.
 *
 * | Origin      | Always ask   | Sub-agents | Self port | Device files | Create sched | Manage sched | Raw notices | Owner channel | Media |
 * |-------------|------------|-------|---------|---------|-------|-------|---------|-----------|-----------|
 * | Ui          |            | ✓     | ✓       | ✓       | ✓     | ✓     | ✓       | ✓         | ✓         |
 * | Channel DM  |            | ✓     |         | ✓       | ✓     | ✓     | ✓       | ✓         | ✓         |
 * | Trigger     |            | ✓     |         | ✓       |       |       | ✓       | ✓         | ✓         |
 * | Channel group |          |       |         |         | ✓     | ✓     |         |           |           |
 * | Mcp         | ✓          | ✓     |         |         |       |       |         |           |           |
 * | Child       |            |       |         |         |       |       |         |           |           |
 */
data class OriginCapabilities(
    /** spawn_agent sub-agents. */
    /** Whether or not "autonomous mode" is on, payment, calls, uninstall/wipe still ask first (tasks handed over from the computer: the entry point where others can make Claire act). */
    val alwaysAsk: Boolean = false,
    val childAgents: Boolean = false,
    /** View/operate Claire's own UI. */
    val selfPort: Boolean = false,
    /** Read device files, import into the workspace from device files and authorized folders (gallery import ignores origin). */
    val deviceImports: Boolean = false,
    /** Create scheduled plans; channel origins record the channel and send the result back when due. */
    val schedule: Boolean = false,
    /** List, pause, delete scheduled plans. */
    val scheduleAdmin: Boolean = false,
    /** Raw notices and summaries collected by proactive capabilities. */
    val notices: Boolean = false,
    /** channel_send_owner: push results to the owner's message channel (only really granted if the owner has bound a channel). */
    val channelOwner: Boolean = false,
    /** Images, audio, video, transcription (generation, saving to gallery, etc.), only really granted when each feature switch is on. */
    val media: Boolean = false,
) {
    companion object {
        fun of(run: RunProvenance): OriginCapabilities = when {
            run.ownerTask -> OriginCapabilities(childAgents = true, selfPort = run.origin == RunOrigin.Ui, deviceImports = true,
                schedule = run.origin != RunOrigin.Trigger, scheduleAdmin = run.origin != RunOrigin.Trigger,
                notices = true, channelOwner = true, media = true)
            run.origin == RunOrigin.Channel -> OriginCapabilities(schedule = true, scheduleAdmin = true)
            run.origin == RunOrigin.Mcp -> OriginCapabilities(alwaysAsk = true, childAgents = true)
            else -> OriginCapabilities()
        }
    }
}
