package com.wangzan101.mika.calls

import com.wangzan101.mika.voice.model.VoiceModelError
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Where the voice briefing task gets its credentials: only from the catalog model selected by the call, not by looking up the archive number in the old archive store. */
class CallVoiceBriefingCredentialsTest {
    private val credentials = RealtimeCredentials(apiKey = "sk-test")

    @Test fun readsTheCatalog() {
        assertSame(credentials, briefingCredentials { credentials })
    }

    @Test fun noRealtimeModelSelectedMeansNotConfigured() {
        assertNull(briefingCredentials { throw VoiceModelError.IncompleteConfig("nothing selected") })
    }
}
