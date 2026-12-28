package com.wangzan101.mika.cap.phone

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import com.wangzan101.mika.core.screen.uistate.ActionResult

/**
 * Volume and media keys (see [com.wangzan101.mika.core.screen.uistate.PressKeys.DEVICE]): handled by the system audio service, effective device-wide,
 * no need to open any app, and no injection permission from the built-in assistant. Standard Android API: volume adjusts whatever sound the system should adjust (playing audio, incoming ringtone...),
 * and shows the system volume bar; media keys go to the player that is currently playing.
 */
class DeviceKeys(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)

    fun press(keyCode: Int): ActionResult {
        val am = audio ?: return ActionResult.Failed("unsupported")
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> volume(am, AudioManager.ADJUST_RAISE)
            KeyEvent.KEYCODE_VOLUME_DOWN -> volume(am, AudioManager.ADJUST_LOWER)
            KeyEvent.KEYCODE_VOLUME_MUTE -> volume(am, AudioManager.ADJUST_TOGGLE_MUTE)
            else -> {
                val now = SystemClock.uptimeMillis()
                val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
                am.dispatchMediaKeyEvent(down)
                am.dispatchMediaKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
            }
        }
        return ActionResult.Ok(changed = true)
    }

    private fun volume(am: AudioManager, direction: Int) =
        am.adjustSuggestedStreamVolume(direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
}
