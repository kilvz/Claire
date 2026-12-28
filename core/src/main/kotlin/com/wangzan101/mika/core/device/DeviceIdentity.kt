package com.wangzan101.mika.core.device

/**
 * What this phone is: manufacturer, model, OS version, supported ABIs (in preference order), all from public Build fields.
 * Feedback templates, diagnostics and compatibility self-checks all read from the same source (app side: `DeviceProfiles.identity`).
 */
data class DeviceIdentity(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdk: Int,
    val abis: List<String>,
) {
    /** Device model, see [modelName]. */
    val modelName: String get() = modelName(manufacturer, model)

    companion object {
        /** Model name: if the model already contains the manufacturer, use just the model, otherwise "manufacturer model". */
        fun modelName(manufacturer: String, model: String): String =
            if (model.startsWith(manufacturer, ignoreCase = true)) model.trim() else "$manufacturer $model".trim()
    }
}
