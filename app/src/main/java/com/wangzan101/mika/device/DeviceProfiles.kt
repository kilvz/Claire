package com.wangzan101.mika.device

import android.os.Build
import com.wangzan101.mika.core.device.DeviceIdentity
import com.wangzan101.mika.core.device.DeviceProfile
import com.wangzan101.mika.core.device.VendorFamily
import java.util.concurrent.TimeUnit

/** Native [DeviceProfile]: Reading the Build field and system properties are left to the core for judgment, and are only read once in the process.*/
object DeviceProfiles {
    private const val PROPERTY_TIMEOUT_MS = 500L

    /** It only looks at the manufacturer and brand, and does not read the system properties. It can also be used on the main thread.*/
    val family: VendorFamily by lazy { DeviceProfile.family(Build.MANUFACTURER, Build.BRAND, Build.PRODUCT) }

    /** A complete file with system skin and version; for the first time, you need to start the getprop process and retrieve it in the background thread.*/
    val current: DeviceProfile by lazy {
        DeviceProfile.resolve(Build.MANUFACTURER, Build.BRAND, Build.PRODUCT, Build.DISPLAY, Build.VERSION.INCREMENTAL, ::readProperty)
    }

    /** Vendor, model, OS version, ABI: shared by the feedback template, diagnostics and compatibility self-check. */
    val identity: DeviceIdentity by lazy {
        DeviceIdentity(Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.toList())
    }

    private fun readProperty(name: String): String? = runCatching {
        val process = ProcessBuilder("/system/bin/getprop", name).start()
        try {
            if (!process.waitFor(PROPERTY_TIMEOUT_MS, TimeUnit.MILLISECONDS) || process.exitValue() != 0) return@runCatching null
            process.inputStream.bufferedReader().use { it.readLine() }
        } finally {
            process.destroy()
        }
    }.getOrNull()
}
