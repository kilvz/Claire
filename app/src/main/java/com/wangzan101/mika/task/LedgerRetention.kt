package com.wangzan101.mika.task

/**The number of completed records retained by default in the file ledger (shared by running, delivery, and subtask ledgers).*/
internal const val LEDGER_MAX_ENDED = 500

/**
 *Keeps all open records and the most recent [maxEnded] ended records. The ledger only increases but does not decrease, causing each state change to rewrite larger and larger files.；
 *The completed ones will be retained according to the insertion order of [records] and the old will be deleted. The newly saved [justSaved] will be retained no matter where it is, so that the writing disk and memory will not be bifurcated.。
 */
internal fun <K, V> retainRecent(
    records: Map<K, V>,
    maxEnded: Int,
    justSaved: Collection<K>,
    isEnded: (V) -> Boolean,
): LinkedHashMap<K, V> {
    val ended = records.filterValues(isEnded).keys
    val excess = ended.size - maxEnded
    if (excess <= 0) return LinkedHashMap(records)
    val keep = justSaved.toHashSet()
    val dropped = ended.asSequence().filter { it !in keep }.take(excess).toHashSet()
    return LinkedHashMap<K, V>().apply {
        records.forEach { (id, value) -> if (id !in dropped) put(id, value) }
    }
}
