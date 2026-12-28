package com.wangzan101.mika.backup

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * In-process restore flag: empty before import succeeds, and stays set afterwards (until the process ends).
 * Assert in order within one test: the flag is process-level, so other tests running first can also change it.
 */
class BackupRestoreGateTest {
    private val manifest = BackupManifest(appVersionName = "0.1.55", appVersionCode = 56, exportedAtEpochMs = 0, entries = emptyList())

    @Test fun marksTheRestoredBackupFromTheMomentAnImportSucceeds() {
        assertNull(BackupRestoreGate.restored.value)
        BackupRestoreGate.markRestored(manifest)
        assertSame(manifest, BackupRestoreGate.restored.value)
    }
}
