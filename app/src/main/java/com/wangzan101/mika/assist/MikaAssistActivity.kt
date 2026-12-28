package com.wangzan101.mika.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.wangzan101.mika.ui.MainActivity

/**
 * When the system presses `ACTION_ASSIST` / `VOICE_COMMAND` to find the assistant interface, it falls here (power button, assistant button, Bluetooth headset button, and does not hand over the voice interaction service to Claire、
 * Systems that only launch the Assistant by pressing Activity). Claire is being tied to the system. When using the voice interaction service, open the same assistant panel as long-pressing the power button. Otherwise, open Claire.a。
 *The full name registered in the list cannot be changed。
 */
class MikaAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!MikaVoiceInteractionService.showSession()) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
