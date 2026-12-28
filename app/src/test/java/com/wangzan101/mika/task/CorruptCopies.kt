package com.wangzan101.mika.task

import java.io.File

/** Files left behind by `AtomicFiles.quarantine(CopyCorrupt)` when the ledger cannot be read; newest last. */
internal fun File.corruptCopies(): List<File> =
    parentFile?.listFiles { f -> f.name.startsWith("$name.corrupt-") }.orEmpty().sortedBy { it.name }
