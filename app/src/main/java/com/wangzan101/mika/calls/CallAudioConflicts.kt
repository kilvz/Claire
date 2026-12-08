package com.wangzan101.mika.calls

import android.content.Context
import android.os.Build
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.DeviceProfile
import com.wangzan101.mika.core.device.VendorFamily

/**
 * Functions such as call recording and AI call assistant that come with the phone will first occupy the call audio (Android generally only allows one party to record a call at the same time)),
 *Mika can only communicate in one direction: the other party cannot be heard, or the other party cannot hear Mika. Mika can't read that someone else is occupying the call tone,
 *Therefore, users are prompted to turn it off on the settings page, suspected one-way call records and phone status; when they recognize the brand, they directly name those settings.。
 */
internal object CallAudioConflicts {
    enum class Vendor { GENERIC, XIAOMI }

    fun vendor(manufacturer: String? = Build.MANUFACTURER, brand: String? = Build.BRAND): Vendor =
        if (DeviceProfile.family(manufacturer, brand) == VendorFamily.Xiaomi) Vendor.XIAOMI else Vendor.GENERIC

    /** The call seemed to only go in one direction: the audio was cut off midway, Mika spoke but not once heard from the other party, or Mika's voice was not picked up by the phone.*/
    fun oneWay(record: CallRecord): Boolean {
        if (record.audioFailed) return true
        val r = record.audioReport ?: return false
        return (r.receivedAudioBytes > 0L && r.speechStarts == 0L) || (r.pipeWrittenBytes > 0L && r.deviceAcceptedBytes == 0L)
    }

    fun hint(context: Context, vendor: Vendor = vendor()): String {
        val generic = context.getString(R.string.calls_audio_conflict_hint)
        return when (vendor) {
            Vendor.XIAOMI -> generic + "\n" + context.getString(R.string.calls_audio_conflict_hint_xiaomi)
            Vendor.GENERIC -> generic
        }
    }
}
