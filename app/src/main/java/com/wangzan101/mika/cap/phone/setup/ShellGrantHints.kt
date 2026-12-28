package com.wangzan101.mika.cap.phone.setup

import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.VendorFamily
import com.wangzan101.mika.device.DeviceProfiles

/**
 *After debugging the connection authorization and failing to change the system settings, there is a message "Where to go to change it". Many systems have another security option in the "Developer Options". Off,
 *When it is closed (or opened), the shell identity cannot grant permissions or write settings, or the granted permissions will be lost after restarting.Back。
 * Name that switch by vendor family (device profile [DeviceProfiles.family]); give a generic hint when unrecognized.
 * Add a brand: Add a line for that family in [hintFor], and add the copy to strings_recovery.xm in each languagel。
 */
object ShellGrantHints {
    @StringRes
    fun hintFor(family: VendorFamily = DeviceProfiles.family): Int =
        when (family) {
            // ColorOS / OxygenOS / realme UI: "Disable permission monitoring" in developer options
            VendorFamily.Oplus -> R.string.rec_hint_oplus
            // MIUI / HyperOS: "USB Debugging (Security Settings)" in Developer Options
            VendorFamily.Xiaomi -> R.string.rec_hint_xiaomi
            else -> R.string.rec_hint_generic
        }
}
