package com.wangzan101.mika.cap.phone.shell

/**
 * Rules for "actually audible right now" (shell side, no system API touched, unit-testable directly).
 *
 * In the system's AudioPlaybackConfiguration, a player being started does not mean it is audible: a player blocked by PLAY_AUDIO is still started,
 * Since Android 14 the system also records what muted it (getMutedBy / dumpsys `mutedState:`; PLAY_AUDIO blocking is the appOps / opPlayAudio bit).
 * Only a player that is started and not muted for any reason counts as truly audible; muted ones (PLAY_AUDIO, the app setting its own volume to 0, volume curve, global mute, volume 0) do not.
 * When the system does not report the mute reason (before Android 14) we cannot tell, so always answer "unknown" and never treat started as audible, to avoid reporting muted players as audible.
 */
object AudiblePlayback {
    /** One player: [mutedBy] is the MUTED_BY_* bits (0 means not muted), null when the system does not report it. */
    data class Player(val piid: Int, val uid: Int, val started: Boolean, val mutedBy: Int?)

    /** Uids that are audible; null when a started player's mute reason cannot be read (cannot tell). */
    fun audibleUids(players: List<Player>): Set<Int>? {
        val started = players.filter { it.started && it.uid >= 0 }
        if (started.any { it.mutedBy == null }) return null
        return started.filter { it.mutedBy == 0 }.mapTo(HashSet()) { it.uid }
    }

    /**
     * The keys in [candidates] (key → package name, user) that are audible right now. A uid belongs to a user (a [PER_USER_RANGE] block),
     * and if this package is under that uid (packages sharing a uid count as one), that entry counts as audible.
     */
    fun audibleKeys(audibleUids: Set<Int>, candidates: Map<String, Pair<String, Int>>, packagesOf: (uid: Int) -> Set<String>): Set<String> {
        if (audibleUids.isEmpty()) return emptySet()
        val owners = audibleUids.associateWith(packagesOf)
        return candidates.filterValues { (pkg, user) ->
            owners.any { (uid, pkgs) -> uid / PER_USER_RANGE == user && pkg in pkgs }
        }.keys
    }

    /**
     * Read players from `dumpsys audio` (the fallback when the uid is hidden and the API is unavailable). Lines without `mutedState:` (before Android 14)
     * get a null mute reason. Returns null when the player section cannot be read.
     */
    fun parseDumpsys(dumpsys: String): List<Player>? {
        if (!dumpsys.contains(PLAYBACK_SECTION)) return null
        return dumpsys.lineSequence().filter { "AudioPlaybackConfiguration" in it }.mapNotNull { line ->
            val m = PLAYER.find(line) ?: return@mapNotNull null
            val uid = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            Player(
                piid = PIID.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1,
                uid = uid,
                started = m.groupValues[2] == "started",
                mutedBy = mutedState(line),
            )
        }.toList()
    }

    /** `mutedState:none` → 0; `mutedState:opPlayAudio clientVolume` (or any other reason the system adds) → non-zero; null when the entry is absent. */
    internal fun mutedState(line: String): Int? {
        val at = line.indexOf(MUTED_STATE)
        if (at < 0) return null
        val first = line.substring(at + MUTED_STATE.length).trim().substringBefore(' ')
        return when (first) {
            "" -> null
            "none" -> 0
            else -> 1
        }
    }

    // android.os.UserHandle.PER_USER_RANGE
    const val PER_USER_RANGE = 100_000
    private const val PLAYBACK_SECTION = "PlaybackActivityMonitor"
    private const val MUTED_STATE = "mutedState:"
    private val PLAYER = Regex("""u/pid:(-?\d+)/-?\d+\s+state:(\w+)""")
    private val PIID = Regex("""piid:(-?\d+)""")
}
