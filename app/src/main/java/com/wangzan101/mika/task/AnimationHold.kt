package com.wangzan101.mika.task

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import com.wangzan101.mika.shell.IMikaShell

/**A global setting for the reading and writing system; a value of null means that this item has not been set (writing null means deleting it).*/
interface GlobalSettingPort {
    fun read(key: String): String?
    fun write(key: String, value: String?): Boolean
}

/**
 *When there is WRITE_SECURE_SETTINGS (given by the built-in assistant), reading and writing are done directly in the process without relying on the assistant; when there is no assistant, the `settings` command is run.。
 *The assistant cannot read or write, and returns null / false。
 */
class GlobalSettings(private val context: Context, private val shell: () -> IMikaShell?) : GlobalSettingPort {
    private val direct get() = context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    override fun read(key: String): String? =
        runCatching { Settings.Global.getString(context.contentResolver, key) }.getOrNull()

    override fun write(key: String, value: String?): Boolean {
        if (direct) {
            val ok = runCatching { Settings.Global.putString(context.contentResolver, key, value) }.getOrDefault(false)
            if (ok) return true
        }
        val s = shell() ?: return false
        require(key.all { it.isLetterOrDigit() || it == '_' }) { "bad key: $key" }
        val cmd = if (value == null) "settings delete global $key" else {
            require(value.all { it.isDigit() || it == '.' }) { "bad value: $value" }
            "settings put global $key $value"
        }
        return runCatching { s.runCommand(cmd).getInt("exitCode", -1) == 0 }.getOrDefault(false)
    }
}

/**
 *During the task, the system animation (window, transition, animation duration) is turned off to 0. There is no need to wait for the animation to finish when switching pages; the user's original values are restored after the task is completed.。
 * Before changing, write the original value into [store] (synchronous disk transfer): even if the process is killed or the assistant is disconnected, it can be restored during the next recovery.
 *When there is already a record (another task is closed, or it was not restored last time), the original value will no longer be overwritten. The user is originally turned off and does not remember or move.。
 */
class AnimationHold(private val port: GlobalSettingPort, private val store: MarkerStore) {
    @Synchronized
    fun hold(): Boolean {
        if (store.load() == null) {
            val original = KEYS.associateWith { port.read(it) }
            if (original.values.all { it.isOff() }) return true
            store.save(original)
        }
        return KEYS.map { port.write(it, OFF) }.all { it }
    }

    /**Press the record to restore; if it cannot be restored, leave it in the record and try again next time. No records are considered restored.*/
    @Synchronized
    fun restore(): Boolean {
        val saved = store.load() ?: return true
        //Changes made by the user during the task (no longer 0) remain unchanged
        val left = saved.filterNot { (key, value) -> !port.read(key).isOff() || port.write(key, value) }
        if (left.isEmpty()) store.clear() else store.save(left)
        return left.isEmpty()
    }

    val holding: Boolean get() = store.load() != null

    companion object {
        val KEYS = listOf(
            Settings.Global.WINDOW_ANIMATION_SCALE,
            Settings.Global.TRANSITION_ANIMATION_SCALE,
            Settings.Global.ANIMATOR_DURATION_SCALE,
        )
        const val OFF = "0"

        private fun String?.isOff() = this?.toFloatOrNull() == 0f
    }
}
