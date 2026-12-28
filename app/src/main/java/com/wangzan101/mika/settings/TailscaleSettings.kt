package com.wangzan101.mika.settings

import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Which remote connection to use (Tailscale / self-hosted gateway) and whether Tailscale is on, stored as a small JSON file (no secrets: Tailscale's login state lives in its own directory).
 * [mode] null means never chosen: paired gateways use the gateway, others use Tailscale. [enabled] is true only after tapping "Log in to Tailscale", and is turned off on sign-out.
 */
@Serializable
data class TailscaleConfig(val mode: String? = null, val enabled: Boolean? = null) {
    val on get() = enabled == true
}

class TailscaleSettings(private val dir: File) {
    private val file = File(dir, "remote-tailscale.json")
    private val mutable = MutableStateFlow(runCatching { json.decodeFromString<TailscaleConfig>(file.readText()) }.getOrNull() ?: TailscaleConfig())
    val config: StateFlow<TailscaleConfig> = mutable.asStateFlow()

    @Synchronized fun setMode(mode: String) = save(config.value.copy(mode = mode))
    @Synchronized fun setEnabled(on: Boolean) = save(config.value.copy(enabled = on))

    private fun save(next: TailscaleConfig) {
        dir.mkdirs()
        check(AtomicFiles.write(file, json.encodeToString(TailscaleConfig.serializer(), next), durable = false)) { "Cannot save remote settings" }
        mutable.value = next
    }

    companion object {
        const val TAILSCALE = "tailscale"
        const val GATEWAY = "gateway"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
