package com.wangzan101.mika.voice.ondevice

import com.wangzan101.mika.voice.model.SttBinding
import com.wangzan101.mika.voice.model.SttProtocol
import com.wangzan101.mika.voice.model.VoiceAccount
import com.wangzan101.mika.voice.model.VoiceCapability
import com.wangzan101.mika.voice.model.VoiceModel
import com.wangzan101.mika.voice.model.VoiceModelOrigin
import com.wangzan101.mika.voice.model.VoiceModelRef
import com.wangzan101.mika.voice.model.VoiceService

/**
 * How an installed voice pack appears in the voice catalog: one model per pack under the fixed [SERVICE] (the model id is the pack id).
 * Like other models it is stored in the catalog snapshot (unlike android-system, which is generated on the fly), so fallback chains and cleanup rules need no special cases.
 * When files are gone the model and the selection stay; using it reports [com.wangzan101.mika.voice.model.VoiceModelError.PackMissing].
 */
object OnDeviceCatalog {
    const val SERVICE_ID = "on-device"
    val SERVICE = VoiceService(SERVICE_ID, "On-device", VoiceAccount.None)

    fun model(entry: VoicePackEntry): VoiceModel = VoiceModel(
        serviceId = SERVICE_ID,
        id = entry.id,
        displayName = entry.displayName,
        stt = SttBinding(SttProtocol.OnDevice, endpoint = entry.id, live = entry.streaming),
        origin = VoiceModelOrigin.Builtin,
    )

    fun ref(packId: String): VoiceModelRef = VoiceModelRef(SERVICE_ID, packId, VoiceCapability.STT)

    fun isOnDevice(ref: VoiceModelRef): Boolean = ref.serviceId == SERVICE_ID

    /**
     * Model families usable for AI calls: non-autoregressive models that decode a whole sentence at once (SenseVoice, CTC); a phone-bandwidth sentence decodes on-device in just
     * a fraction of a second. Token-by-token generators like Whisper are too slow (~4 seconds for 5 seconds of speech), so calls don't use them.
     */
    val CALL_FAMILIES = setOf("sense_voice", "dolphin")

    /** Pack id → model family; wired to the voice pack manifest bundled with the APK ([VoiceModelEnvironment]) when the voice environment is set up. null if unrecognized. */
    @Volatile var familyOf: (packId: String) -> String? = { null }

    /** Whether this voice pack can transcribe for AI calls (see [CALL_FAMILIES]). */
    fun callCapable(ref: VoiceModelRef): Boolean = isOnDevice(ref) && familyOf(ref.modelId) in CALL_FAMILIES
}
