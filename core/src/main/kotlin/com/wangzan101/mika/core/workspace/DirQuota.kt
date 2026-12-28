package com.wangzan101.mika.core.workspace

import java.io.File

/**
 * Byte quota for a set of per-run directories (one per run): measure each directory's size, and if over, delete from the oldest until enough space is freed.
 * Shared by detailed tracing (TraceDisk) and run records (RunStore).
 */
object DirQuota {
    fun sizeOf(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Delete in [oldestFirst] order until [need] bytes are freed; [sizes] are the sizes of each directory. Returns the bytes actually freed. */
    fun evict(oldestFirst: List<File>, sizes: Map<File, Long>, need: Long): Long {
        var freed = 0L
        for (dir in oldestFirst) {
            if (freed >= need) break
            if (dir.deleteRecursively()) freed += sizes[dir] ?: 0L
        }
        return freed
    }
}
