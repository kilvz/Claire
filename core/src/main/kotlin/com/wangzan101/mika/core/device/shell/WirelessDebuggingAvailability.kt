package com.wangzan101.mika.core.device.shell

/**
 * Whether the system has a wireless debugging entry.
 *
 * Stock Android (11+) writes `adb_wifi_enabled` as 0 or 1 at boot according to the current state, so it reads either way; if the entry is never there,
 * the system doesn't ship wireless debugging. Huawei EMUI/HarmonyOS keeps the entry but removes both the developer options entry and the "Allow wireless debugging on this network"
 * confirmation dialog: writing 1 gets flipped back to 0 by the system, and there's nowhere in the UI to turn it on. When off, treat it as absent too; when already on (this network was allowed before)
 * treat it as present as usual, so a still-working connection isn't judged missing.
 */
object WirelessDebuggingAvailability {
    fun missing(settingValue: String?, vendorRemovesIt: Boolean): Boolean =
        settingValue == null || (settingValue != "1" && vendorRemovesIt)
}
