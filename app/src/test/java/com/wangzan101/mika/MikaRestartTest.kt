package com.wangzan101.mika

import org.junit.Assert.assertEquals
import org.junit.Test

class MikaRestartTest {
    /** When closing Claire, every task slot is closed (the main screen and each slot started by the mini apps); if one slot fails to close, keep closing the rest. */
    @Test fun closeClosesEveryTaskEvenIfOneFails() {
        val closed = mutableListOf<String>()
        closeAllTasks(listOf("main", "miniapp:app-5922", "miniapp:app-129e")) { task ->
            if (task == "miniapp:app-5922") error("gone already")
            closed += task
        }
        assertEquals(listOf("main", "miniapp:app-129e"), closed)
    }
}
