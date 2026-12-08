package com.wangzan101.mika.assistant

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus

/**
 *Is Mika the default digital assistant on Android (the "assistant" role in the system), and where to set it up. This role cannot be applied by yourself through ordinary apps. Please,
 *It can only be selected by the user in the system settings; when the built-in assistant (shell identity) is connected, it can be set for the user in one step, and it is the same system command as the user's selection in the settings. Let。
 */
object AssistantRole {
    fun held(context: Context): Boolean = runCatching {
        context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
    }.getOrDefault(false)

    /**
   * The page to select the default digital assistant in the system: first "Assist and Voice Input", then "Default Applications" without opening the settings first.。
   * Each company places this item in a different position. Just open whichever page you can.。
     */
    fun settingsIntent(context: Context): Intent = listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)
        .map { Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        .first { it.resolveActivity(context.packageManager) != null || it.action == Settings.ACTION_SETTINGS }

    /** The built-in assistant is now connected and can be configured for the user.*/
    fun shellReady(context: Context): Boolean = PhoneServices.of(context).shellControl.status.value == BuiltinShellStatus.Running

    fun command(packageName: String) = "cmd role add-role-holder ${RoleManager.ROLE_ASSISTANT} $packageName"

    /** Set as the default digital assistant through the built-in assistant; return whether it is set or not.*/
    suspend fun setByShell(context: Context): Boolean {
        runCatching { PhoneServices.of(context).shellManager.commandRunner.exec(command(context.packageName)) }
        return held(context)
    }
}
