package com.wangzan101.mika.core.cap.web

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * 下载能取哪些地址:先过 [WebUrlPolicy.checkNavigable](与 web_navigate 同一条规则),再不许本机、局域网与保留地址。
 * 下载是 App 自己在后台发请求,页面借它就能摸到手机所在局域网里的设备,所以比打开网页更严。
 * 每一次跳转、每一次域名解析都按这条规则查([guardedDns] 挡住解析到内网的域名)。
 *
 * 代理软件(Clash/mihomo、sing-box、Surge 等)的 Fake-IP 模式把每个域名先解析成一个假地址,连接时再换回域名走代理。
 * 这些假地址落在 198.18.0.0/15(RFC 2544 基准测试段)、fc00::/8、fdfe:dcba:9876::/64 这类不属于任何真实局域网的段里,
 * 照常放行;真正的本机、局域网段照旧拦。
 */
object DownloadAddressPolicy {
    /** The reason it cannot be fetched; null when it can. */
    fun refusal(url: String): String? {
        WebUrlPolicy.checkNavigable(url)?.let { return it }
        val host = url.toHttpUrlOrNull()?.host ?: return "not a web address"
        return if (blockedHost(host)) "$host is a local or private network address" else null
    }

    /** A local or LAN name, or a literal intranet/reserved IP. Ordinary domain names are judged after resolution by [guardedDns]. */
    fun blockedHost(host: String): Boolean {
        val h = host.trim().trimEnd('.').lowercase().removePrefix("[").removeSuffix("]")
        if (h.isEmpty() || h == "localhost" || LOCAL_SUFFIXES.any { h.endsWith(it) }) return true
        if (!IPV4.matches(h) && ':' !in h) return false
        // Literal IP: getByName does not consult DNS
        val a = runCatching { InetAddress.getByName(h) }.getOrNull() ?: return true
        return blockedAddress(a)
    }

    fun blockedAddress(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return true
        val b = a.address
        return when (a) {
            is Inet4Address -> blockedV4(b)
            is Inet6Address -> {
                val u0 = b[0].toInt() and 0xff
                // fc00::/7 唯一本地里只有 fd00::/8 是局域网自己分配的(RFC 4193);fc00::/8 和 Fake-IP 常用的 fdfe:dcba:9876::/64 不算。
                // ::ffff:a.b.c.d 与 64:ff9b::/96 内嵌的 IPv4 按 IPv4 判
                (u0 == 0xfd && !b.copyOfRange(0, 8).contentEquals(FAKE_IP6)) ||
                    (b.copyOfRange(0, 10).all { it == 0.toByte() } && b[10] == 0xff.toByte() && b[11] == 0xff.toByte() && blockedV4(b.copyOfRange(12, 16))) ||
                    (b.copyOfRange(0, 12).contentEquals(NAT64) && blockedV4(b.copyOfRange(12, 16)))
            }
            else -> true
        }
    }

    private fun blockedV4(b: ByteArray): Boolean {
        val o0 = b[0].toInt() and 0xff
        val o1 = b[1].toInt() and 0xff
        return o0 == 0 || o0 == 10 || o0 == 127 || o0 >= 224 ||
            (o0 == 100 && o1 in 64..127) || (o0 == 169 && o1 == 254) || (o0 == 172 && o1 in 16..31) ||
            (o0 == 192 && o1 == 168) || (o0 == 192 && o1 == 0 && (b[2].toInt() and 0xff) == 0)
    }

    /** If any resolved address is an intranet/reserved address, the whole lookup is refused ([BlockedAddress]). */
    fun guardedDns(delegate: Dns = Dns.SYSTEM): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (blockedHost(hostname)) throw BlockedAddress(hostname, null)
            val all = delegate.lookup(hostname)
            all.firstOrNull(::blockedAddress)?.let { throw BlockedAddress(hostname, it.hostAddress) }
            return all
        }
    }

    /** [address] 是解析出来、被拦下的那个地址;主机名本身就被拦时为 null。 */
    class BlockedAddress(val host: String, val address: String?) : UnknownHostException(
        if (address == null) "$host is a local or private network address" else "$host resolves to $address, a local or private network address",
    )

    // getByName also accepts short, integer and octal IPv4 forms such as 127.1 / 2130706433 / 0300.0250.0.1;
    // treat any host made only of digits and dots as a literal IP and hand it to getByName, then judge the intranet by the parsed result, so short forms cannot bypass this check.
    private val IPV4 = Regex("^[0-9]+(?:\\.[0-9]+)*$")
    private val LOCAL_SUFFIXES = listOf(".localhost", ".local", ".lan", ".home.arpa", ".internal", ".intranet")
    private val NAT64 = byteArrayOf(0, 0x64, 0xff.toByte(), 0x9b.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
    private val FAKE_IP6 = byteArrayOf(0xfd.toByte(), 0xfe.toByte(), 0xdc.toByte(), 0xba.toByte(), 0x98.toByte(), 0x76, 0, 0)
}
