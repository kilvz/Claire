package com.wangzan101.mika.calls

import android.content.Context
import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.VendorFamily
import com.wangzan101.mika.device.DeviceProfiles

/**
 * Functions such as call recording and AI call assistant that come with the phone will first occupy the call audio (Android generally only allows one party to record a call at the same time)),
 *Mika can only communicate in one direction: the other party cannot be heard, or the other party cannot hear Mika. Mika can't read that someone else is occupying the call tone,
 *Therefore, users are prompted to turn it off on the settings page, suspected one-way call records and phone status; when they recognize the brand, they directly name those settings.。
 */
internal object CallAudioConflicts {
    /**
     * 这一族手机上要关掉的那几项设置(接在通用提示后面);认不出、没有专门说法的为 null,只给通用提示。
     * 续加品牌:给那一族加一行,文案加到各语言的 strings。
     */
    @StringRes
    fun vendorHint(family: VendorFamily): Int? = when (family) {
        VendorFamily.Xiaomi -> R.string.calls_audio_conflict_hint_xiaomi
        else -> null
    }

    /** The call seemed to only go in one direction: the audio was cut off midway, Mika spoke but not once heard from the other party, or Mika's voice was not picked up by the phone.*/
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
