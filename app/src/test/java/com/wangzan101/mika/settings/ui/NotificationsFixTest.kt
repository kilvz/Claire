package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.settings.SystemStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** The "Notifications" row on the settings home has no page of its own; tapping it hands off to the right place in the system based on status. */
class NotificationsFixTest {
    private val ok = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    @Test fun offAsksForPermission() =
        assertEquals(Fix.AllowNotifications, notificationsFix(ok.copy(notificationsAllowed = false, attentionLowered = true)))

    @Test fun loweredChannelOpensThatChannel() {
        assertEquals(Fix.OpenAttentionChannel, notificationsFix(ok.copy(attentionLowered = true, resultLowered = true)))
        assertEquals(Fix.OpenResultChannel, notificationsFix(ok.copy(resultLowered = true)))
    }

    @Test fun normalOpensSystemNotificationSettings() = assertEquals(Fix.AllowNotifications, notificationsFix(ok))
}
