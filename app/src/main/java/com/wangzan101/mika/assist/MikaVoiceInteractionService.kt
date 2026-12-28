package com.wangzan101.mika.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession

/**
 *Enable Claire to be selected as Android's default digital assistant (System Settings › Default Apps › Digital Assistants). After selecting, the system will always bind it; the user long presses the power button/home screen key、
 * When swiping up from the bottom corner, the system presses `res/xml/voice_interaction.xml` to open a session ([MikaVoiceSessionService])。
 *When the system changes to `ACTION_ASSIST` startup interface ([MikaAssistActivity]), the instance still tied here can still hold a meeting.。
 * The full name registered in the list cannot be changed (it is stored in the system settings))。
 */
class MikaVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        active = this
    }

    override fun onShutdown() {
        if (active === this) active = null
        super.onShutdown()
    }

    companion object {
        @Volatile private var active: MikaVoiceInteractionService? = null

        /** The system is binding Claire to open an assistant session when using the voice interaction service, which is the same panel as long-pressing the power button; if not, it returns false.*/
        fun showSession(): Boolean {
            val service = active ?: return false
            return runCatching {
                service.showSession(Bundle(), VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
            }.isSuccess
        }
    }
}
