package com.wangzan101.mika.cap.phone.a11y

import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.Display
import com.wangzan101.mika.core.screen.uistate.ActionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Apps currently open on the user's screen: By default, all its tasks will be moved to Mika's screen to continue (stop on the user's page and not reopen it));
 *When you can't move anymore, go back and open the same App on Mika's screen (as before). After finishing, move [present] back to the user's screen and put it on top。
 */
internal class UserAppHandoff(private val screen: AndroidScreen) {
    /** A task taken from the user's screen; [present] only moves it.*/
    @Volatile private var adopted: Int = -1

    /** Only recognize the current default desktop: Apps such as settings are also hung on HOME (the bottom page of the boot pocket), and they will be regarded as the desktop if they are listed all.*/
    private fun launchers(): Set<String> = setOfNotNull(
        screen.a11y.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName,
        "android",
    )

    suspend fun adopt(): ActionResult = withContext(Dispatchers.IO) {
        val shell = screen.shell
        val task = runCatching { shell.topTaskId(Display.DEFAULT_DISPLAY) }.getOrDefault(-1)
        val pkg = if (task >= 0) runCatching { shell.packageOfTask(task) }.getOrNull() else null
        if (pkg == null || pkg == screen.a11y.packageName || pkg in launchers() || pkg == "com.android.systemui") {
            return@withContext ActionResult.Failed(NO_USER_APP,
                "The user's screen shows no app right now (home screen, Mika itself, or nothing readable). Ask which app they mean, then open it with phone_launch_app.")
        }
        if (screen.checkOtherTasks && !screen.reserve(pkg)) return@withContext AndroidScreen.IN_USE_BY_OTHER
        screen.ensureDisplay()
        val id = screen.display.get().displayId
        val moved = runCatching { shell.moveTask(task, id) }.getOrDefault(false)
        if (!moved) {
            // Can’t move (the system won’t let you, the task just disappeared): Go back to what you did today and open the same App on Mika’s screen
            return@withContext when (val r = screen.openApp(pkg, false)) {
                is ActionResult.Ok -> r.copy(hint = "Could not take over the user's own window, so $pkg was opened fresh on Mika's screen; it may not be on the page the user was on.")
                else -> r
            }
        }
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
        while (runCatching { shell.topTaskId(id) }.getOrDefault(-1) != task && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
        screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
        adopted = task
        screen.targetPackage = pkg
        screen._target.value = AndroidScreen.TargetApp(pkg, task, screen.userOf(task))
        ActionResult.Ok(changed = true, hint = "Took over ${screen.appLabel(pkg) ?: pkg} ($pkg) from the user's screen, on the page they had open. " +
            "When done, ask the user whether to put it back on their screen; if yes, call phone_present_to_user.")
    }

    suspend fun present(): ActionResult = withContext(Dispatchers.IO) {
        val target = screen._target.value
        val task = target?.taskId?.takeIf { it >= 0 } ?: adopted.takeIf { it >= 0 }
            ?: return@withContext ActionResult.Failed(NOTHING_TO_PRESENT, "No app is open on Mika's screen to hand over.")
        // Put down the target first, lest the "target was moved" guard pull it back again
        screen._target.value = null
        screen.targetPackage = null
        if (!runCatching { screen.shell.moveTask(task, Display.DEFAULT_DISPLAY) }.getOrDefault(false)) {
            screen._target.value = target
            screen.targetPackage = target?.packageName
            return@withContext ActionResult.Failed(PRESENT_FAILED, "Android did not move the app to the user's screen. It stays on Mika's screen; tell the user to open it from recent apps.")
        }
        adopted = -1
        ActionResult.Ok(changed = true, hint = "${target?.packageName ?: "The app"} is now in front on the user's screen. Further screen actions need phone_launch_app or phone_take_user_app again.")
    }

    companion object {
        const val NO_USER_APP = "no_user_app"
        const val NOTHING_TO_PRESENT = "nothing_to_present"
        const val PRESENT_FAILED = "present_failed"
    }
}
