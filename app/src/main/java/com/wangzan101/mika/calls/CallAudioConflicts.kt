package com.wangzan101.mika.calls

import android.content.Context
import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.VendorFamily
import com.wangzan101.mika.device.DeviceProfiles

/**
 * Functions such as call recording and AI call assistant that come with the phone will first occupy the call audio (Android generally only allows one party to record a call at the same time)),
 *Claire can only communicate in one direction: the other party cannot be heard, or the other party cannot hear Claire. Claire can't read that someone else is occupying the call tone,
 *Therefore, users are prompted to turn it off on the settings page, suspected one-way call records and phone status; when they recognize the brand, they directly name those settings.。
 */
internal object CallAudioConflicts {
    /**
     * The settings to turn off on this family of phones (appended after the generic hint); null when unrecognized or no specific wording, giving only the generic hint.
     * Adding a brand: add a line for that family, and add the copy to the strings of each language.
     */
    @StringRes
    fun vendorHint(family: VendorFamily): Int? = when (family) {
        VendorFamily.Xiaomi -> R.string.calls_audio_conflict_hint_xiaomi
        else -> null
    }

    /** The call seemed to only go in one direction: the audio was cut off midway, Claire spoke but not once heard from the other party, or Claire's voice was not picked up by the phone.*/
    fun oneWay(record: CallRecord): Boolean {
        if (record.audioFailed) return true
        val r = record.audioReport ?: return false
        return (r.receivedAudioBytes > 0L && r.speechStarts == 0L) || (r.pipeWrittenBytes > 0L && r.deviceAcceptedBytes == 0L)
    }

    fun hint(context: Context, family: VendorFamily = DeviceProfiles.family): String {
        val generic = context.getString(R.string.calls_audio_conflict_hint)
        return vendorHint(family)?.let { generic + "\n" + context.getString(it) } ?: generic
    }
}
