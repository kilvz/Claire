package com.wangzan101.mika.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAutoPickTest {
    // On enable: auto-pick only when never edited and the list is empty, preselecting the default SMS app; edited or already-selected lists are left alone
    @Test fun enablingPreselectsTheDefaultSmsAppOnlyForAnUntouchedList() {
        assertEquals(setOf("com.sms"), AppAutoPick.onEnable(edited = false, current = emptySet(), defaultSms = "com.sms"))
        assertEquals(emptySet<String>(), AppAutoPick.onEnable(edited = false, current = emptySet(), defaultSms = null))
        assertNull(AppAutoPick.onEnable(edited = true, current = emptySet(), defaultSms = "com.sms"))
        assertNull(AppAutoPick.onEnable(edited = false, current = setOf("com.a"), defaultSms = "com.sms"))
    }

    // Messages are recognised by Android notification category or messaging style, the same for any app
    @Test fun messagesAreRecognisedByCategoryOrMessagingStyle() {
        assertTrue(AppAutoPick.isMessage("msg", null))
        assertTrue(AppAutoPick.isMessage(null, "android.app.Notification\$MessagingStyle"))
        assertFalse(AppAutoPick.isMessage("email", "android.app.Notification\$BigTextStyle"))
        assertFalse(AppAutoPick.isMessage(null, null))
    }

    // While auto-picking, only add messaging apps that are not yet selected; Claire itself is never added; once the user has edited (no longer auto), nothing is added
    @Test fun onlyMessagingAppsAreAddedWhileAuto() {
        assertTrue(AppAutoPick.adds(auto = true, pkg = "com.chat", allowed = emptySet(), message = true))
        assertFalse(AppAutoPick.adds(auto = true, pkg = "com.shop", allowed = emptySet(), message = false))
        assertFalse(AppAutoPick.adds(auto = false, pkg = "com.chat", allowed = emptySet(), message = true))
        assertFalse(AppAutoPick.adds(auto = true, pkg = "com.chat", allowed = setOf("com.chat"), message = true))
        assertFalse(AppAutoPick.adds(auto = true, pkg = "com.wangzan101.mika", allowed = emptySet(), message = true))
    }
}
