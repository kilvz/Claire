package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.device.HomeApps
import com.wangzan101.mika.device.SystemPackages
import android.os.SystemClock
import android.view.Display
import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.shell.shellCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Apps currently open on the user's screen: By default, all its tasks will be moved to Claire's screen to continue (stop on the user's page and not reopen it));
 *When you can't move anymore, go back and open the same App on Claire's screen (as before). After finishing, move [present] back to the user's screen and put it on top。
 */
internal class UserAppHandoff(private val screen: AndroidScreen) {
    /** A task taken from the user's screen; [present] only moves it.*/
    @Volatile private var adopted: Int = -1

    /** Only recognize the current default desktop: Apps such as settings are also hung on HOME (the bottom page of the boot pocket), and they will be regarded as the desktop if they are listed all.*/
    private fun launchers(): Set<String> = setOfNotNull(HomeApps.default(screen.a11y.packageManager), "android")

    suspend fun adopt(): ActionResult = withContext(Dispatchers.IO) {
        val shell = screen.shell
        val task = shellCall("topTaskId", -1) { shell.topTaskId(Display.DEFAULT_DISPLAY) }
        val pkg = if (task >= 0) shellCall("packageOfTask", null) { shell.packageOfTask(task) } else null
        if (pkg == null || pkg == screen.a11y.packageName || pkg in launchers() || pkg == SystemPackages.SYSTEM_UI) {
            return@withContext ActionResult.Failed(NO_USER_APP,
                "The user's screen shows no app right now (home screen, Claire itself, or nothing readable). Ask which app they mean, then open it with phone_launch_app.")
        }
        if (screen.checkOtherTasks && !screen.reserve(pkg)) return@withContext AndroidScreen.IN_USE_BY_OTHER
        screen.ensureDisplay()
        val id = screen.display.get().displayId
        screen.markEventClock()
        val moved = shellCall("moveTask", false) { shell.moveTask(task, id) }
        if (!moved) {
            // Can’t move (the system won’t let you, the task just disappeared): Go back to what you did today and open the same App on Claire’s screen
            return@withContext when (val r = screen.openApp(pkg, false)) {
                is ActionResult.Ok -> r.copy(hint = "Could not take over the user's own window, so $pkg was opened fresh on Claire's screen; it may not be on the page the user was on.")
                else -> r
            }
        }
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
        while (shellCall("topTaskId", -1) { shell.topTaskId(id) } != task && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
        screen.settleOpened()
        adopted = task
        screen.targetPackage = pkg
        screen._target.value = AndroidScreen.TargetApp(pkg, task, screen.userOf(task))
        ActionResult.Ok(changed = true, hint = "Took over ${screen.appLabel(pkg) ?: pkg} ($pkg) from the user's screen, on the page they had open. " +
            "When done, ask the user whether to put it back on their screen; if yes, call phone_present_to_user.")
    }

    suspend fun present(): ActionResult = withContext(Dispatchers.IO) {
        val target = screen._target.value
        val task = target?.taskId?.takeIf { it >= 0 } ?: adopted.takeIf { it >= 0 }
            ?: return@withContext ActionResult.Failed(NOTHING_TO_PRESENT, "No app is open on Claire's screen to hand over.")
        // Put down the target first, lest the "target was moved" guard pull it back again
        screen._target.value = null
        screen.targetPackage = null
        if (!shellCall("moveTask", false) { screen.shell.moveTask(task, Display.DEFAULT_DISPLAY) }) {
            screen._target.value = target
            screen.targetPackage = target?.packageName
            return@withContext ActionResult.Failed(PRESENT_FAILED, "Android did not move the app to the user's screen. It stays on Claire's screen; tell the user to open it from recent apps.")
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
