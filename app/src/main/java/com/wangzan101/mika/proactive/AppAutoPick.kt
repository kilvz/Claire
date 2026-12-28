package com.wangzan101.mika.proactive

import android.app.Notification
import com.wangzan101.mika.core.proactive.NoticeFilter

/**
 * Auto-pick for "Read these apps": when the user hasn't edited the list yet, enabling the proactive capability first selects the default SMS app, and apps that later receive message notifications are added automatically,
 * until the user edits the list themselves. Recognised by Android's notification category and messaging style, works on all Android phones, no brand or package names hardcoded.
 */
internal object AppAutoPick {
    /** On enabling the proactive capability: enters auto-pick only if the user has never edited and the list is empty; returns the apps picked first (the default SMS app; empty if none); null if not entering. */
    fun onEnable(edited: Boolean, current: Set<String>, defaultSms: String?): Set<String>? =
        if (edited || current.isNotEmpty()) null else setOfNotNull(defaultSms?.takeUnless(NoticeFilter::isSelf))

    /** Whether this notification is a message: Android's message category (CATEGORY_MESSAGE), or it uses the messaging style (MessagingStyle). */
    fun isMessage(category: String?, template: String?): Boolean =
        category == Notification.CATEGORY_MESSAGE || template == MESSAGING_TEMPLATE

    /** While auto-picking, whether this notification's app should be added to the list. */
    fun adds(auto: Boolean, pkg: String, allowed: Set<String>, message: Boolean): Boolean =
        auto && message && pkg !in allowed && !NoticeFilter.isSelf(pkg)

    /** Class name of the messaging style in Notification.EXTRA_TEMPLATE. */
    private const val MESSAGING_TEMPLATE = "android.app.Notification\$MessagingStyle"
}
