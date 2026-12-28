package com.wangzan101.mika.task

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StaleAttentionTest {
    // The "needs you" notification sent while a task waits for the user carries buttons (Reply, Approve, I'll handle it, etc.): when the task is gone, this is the kind to withdraw
    @Test fun attentionNotificationWithButtonsIsStale() {
        assertTrue(TaskService.staleAttention(TaskService.CHANNEL_ATTENTION, hasActions = true))
    }

    // The re-lock reminder on the same channel has no buttons and must stay until the user handles it; notifications on other channels (progress and result notifications with buttons) are left untouched
    @Test fun guardAndOtherChannelsStay() {
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_ATTENTION, hasActions = false))
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_PROGRESS, hasActions = true))
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_RESULT, hasActions = true))
        assertFalse(TaskService.staleAttention(null, hasActions = true))
    }
}
