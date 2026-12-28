package com.wangzan101.mika.voice.cascade

import android.content.ContextWrapper
import com.wangzan101.mika.voice.model.MemoryVoiceCatalogBackend
import com.wangzan101.mika.voice.model.SttSelection
import com.wangzan101.mika.voice.model.VoiceCatalogStore
import com.wangzan101.mika.voice.model.adapters.testPackEntry
import com.wangzan101.mika.voice.model.voiceTestEnvironment
import com.wangzan101.mika.voice.ondevice.OnDeviceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Test

class CascadeEngineListenTest {
    private val families = mapOf("sense" to "sense_voice", "whisper" to "whisper")

    init { OnDeviceCatalog.familyOf = { families[it] } }

    @After fun restore() { OnDeviceCatalog.familyOf = { null } }

    @Test fun callsNeverListenWithSlowOnDevicePacks() {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.installVoicePack(testPackEntry("whisper"))
        val pack = OnDeviceCatalog.ref("whisper")
        catalog.setSttSelection(SttSelection.Model(pack))
        catalog.setPhoneVoice(engine = null, stt = pack, tts = null, ttsVoice = "")
        val engine = CascadeEngine(ContextWrapper(null), voiceTestEnvironment(catalog))

        // Character-by-character voice packs are not used for calls (text comes out too slowly); just like using only the phone's built-in recognition, you get "no dictation model"
        assertNull(engine.listenRef(CallUse.InApp))
        assertNull(engine.listenRef(CallUse.Phone))
        assertEquals(StandardBlocker.NoListenModel, engine.blocker(CallUse.InApp))
        assertEquals(StandardBlocker.NoListenModel, engine.blocker(CallUse.Phone))
    }

    @Test fun callsListenWithWholeSentencePacks() {
        // Voice packs that emit a whole sentence at once (the SenseVoice family) work for calls: either voice input selects one, or the AI phone picks one itself
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.installVoicePack(testPackEntry("sense"))
        val pack = OnDeviceCatalog.ref("sense")
        catalog.setSttSelection(SttSelection.Model(pack))
        val engine = CascadeEngine(ContextWrapper(null), voiceTestEnvironment(catalog))
        assertEquals(pack, engine.listenRef(CallUse.InApp))
        assertEquals(pack, engine.listenRef(CallUse.Phone))
        catalog.setPhoneVoice(engine = null, stt = pack, tts = null, ttsVoice = "")
        assertEquals(pack, engine.listenRef(CallUse.Phone))
    }
}
