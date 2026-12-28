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
 * Older versions set system animations (window, transition, animator duration) to 0 during tasks, writing the original values into [store] before changing them; tasks no longer disable animations,
 * so only the restore side remains here: write back the animations that the previous version disabled and never restored (left behind when the process was killed or the assistant disconnected).
 */
class AnimationHold(private val port: GlobalSettingPort, private val store: MarkerStore) {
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
        private fun String?.isOff() = this?.toFloatOrNull() == 0f
    }
}
