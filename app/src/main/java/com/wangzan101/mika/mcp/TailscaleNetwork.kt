package com.wangzan101.mika.mcp

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The "use Tailscale" subprocess needs to know the current network: since Android 11, ordinary apps cannot read the network interface list (netlink is blocked), and there is no /etc/resolv.conf.
 * Here we read the default network's interface, addresses and DNS from the system and assemble the JSON the subprocess understands; whenever the default network or its addresses change, we hand it over again.
 */
internal class TailscaleNetwork(context: Context, private val changed: (String) -> Unit) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var last: String? = null

    /** The current network (with no network the interface is empty; the subprocess can still start and connect once there is a network). */
    fun current(): String = describe(connectivity.activeNetwork?.let { connectivity.getLinkProperties(it) })

    @Synchronized fun start() {
        if (callback != null) return
        val observer = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = report(describe(lp))
            override fun onLost(network: Network) = report(describe(null))
        }
        runCatching { connectivity.registerDefaultNetworkCallback(observer); callback = observer }
    }

    private fun report(net: String) {
        if (net == last) return
        last = net
        changed(net)
    }

    @Synchronized fun stop() {
        callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        callback = null; last = null
    }

    companion object {
        fun describe(lp: LinkProperties?): String {
            val name = lp?.interfaceName
            val addrs = lp?.linkAddresses.orEmpty().mapNotNull { a -> a.address.hostAddress?.substringBefore('%')?.let { "$it/${a.prefixLength}" } }
            return buildJsonObject {
                put("ifaces", if (name == null) JsonArray(emptyList()) else buildJsonArray {
                    add(buildJsonObject { put("name", name); put("addrs", JsonArray(addrs.map(::JsonPrimitive))) })
                })
                put("default", name.orEmpty())
                put("dns", JsonArray(lp?.dnsServers.orEmpty().mapNotNull { it.hostAddress?.let(::JsonPrimitive) }))
            }.toString()
        }
    }
}
