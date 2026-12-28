package com.wangzan101.mika.core.remote

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.security.MessageDigest

/**
 * Gateway for computer connections: every request passes here first, and only then goes to the protocol layer. Fixed order:
 * Requests from browsers (with Origin) always get 403; too many auth failures from the same address get 429 first; a wrong access token gets 401. Routing and error serialization are left to the entry adapter.
 * Tokens are compared in constant time; failure counts are recorded per request source ([HttpRequest.source]); [clock] is swappable so tests can move time.
 * During cooldown even a correct token is not let through: letting it through would tell the guesser "this time you got it right", and cooldown would no longer stop token guessing.
 * Requests forwarded through a gateway are counted separately per caller as the gateway sees it; one anonymous caller guessing wrong only cools down itself.
 * [token] is accepted from any connection; [loopbackToken] (the one used by computer connections over USB) is only accepted from local loopback connections.
 * When [oauth] is given, access tokens it issued are also accepted (web AI connecting in through the gateway), with the same ownership as [token]; the 401 carries a hint on where to authorize.
 * When [grants] is given, the tokens handed to each AI when copying connection instructions or configuring are also accepted, with the same ownership as [token], and the request carries which AI it is.
 */
class RemoteAccess(
    private val token: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxFailures: Int = 5,
    private val windowMs: Long = 60_000,
    private val lockMs: Long = 60_000,
    private val loopbackToken: () -> String? = { null },
    private val oauth: RemoteOAuth? = null,
    /** MCP entry alongside the gate: when rejecting requests on its path, errors are returned in its format. */
    private val protocol: ProtocolEndpoint? = null,
    /** Tokens handed to each AI: returns the AI's id on a match, null otherwise. */
    private val grants: ((String) -> String?)? = null,
) {
    sealed interface Verdict {
        data class Pass(val owner: String, val client: RemoteOAuth.ClientRef? = null, val grant: String? = null) : Verdict
        data class Reject(val status: Int, val message: String, val headers: Map<String, String> = emptyMap()) : Verdict
    }

    private class Failures(var count: Int, var since: Long, var lockedUntil: Long)
    private val failures = HashMap<String, Failures>()

    fun check(req: HttpRequest): Verdict {
        // Requests from browsers always carry Origin; MCP clients on a computer do not. A web page must not be able to reach this port (guards against DNS rebinding)
        if (req.header("origin") != null) return Verdict.Reject(403, "Browser requests are not allowed")
        val who = req.source
        val now = clock()
        synchronized(failures) {
            val f = failures[who]
            if (f != null && f.lockedUntil > now) {
                val wait = ((f.lockedUntil - now + 999) / 1000).coerceAtLeast(1)
                return Verdict.Reject(429, "Too many failed attempts", mapOf("Retry-After" to wait.toString()))
            }
        }
        val given = presented(req)
        val loopback = if (req.remote.isLoopbackAddress) loopbackToken() else null
        // Compare both, without skipping a comparison just because the first one matched.
        val networkMatch = given != null && matches(given, token())
        val usbMatch = given != null && matches(given, loopback)
        val grant = if (given != null && !networkMatch && !usbMatch) grants?.invoke(given) else null
        val client = if (given != null && !networkMatch && !usbMatch && grant == null) oauth?.clientFor(given) else null
        val oauthMatch = client != null
        if (given == null || !(networkMatch || usbMatch || grant != null || oauthMatch)) {
            fail(who, now)
            return Verdict.Reject(401, "Missing or wrong access token", mapOf("WWW-Authenticate" to (oauth?.challenge() ?: "Bearer")))
        }
        synchronized(failures) { failures.remove(who) }

        // Ownership follows the token slot, not the token value: after a token change, old tasks still belong to this slot ([RemoteOwnership]).
        return Verdict.Pass(if (networkMatch || oauthMatch || grant != null) RemoteOwnership.NETWORK else RemoteOwnership.USB, client, grant)
    }

    /** Local listening and remote forwarding share authentication and protocol errors; only after passing does a request enter the task layer. */
    fun handle(req: HttpRequest, next: (HttpRequest) -> HttpResponse): HttpResponse = when (val verdict = check(req)) {
        is Verdict.Reject -> if (protocol != null && req.path == protocol.path)
            protocol.rejected(verdict.status, verdict.message, verdict.headers)
        else RemoteTaskApi.error(verdict.status, "access_denied", verdict.message, verdict.headers)
        is Verdict.Pass -> next(req.ownedBy(verdict.owner, verdict.client, verdict.grant))
    }

    private fun presented(req: HttpRequest) = req.header("authorization")?.let { h ->
        if (h.length > 7 && h.substring(0, 7).equals("Bearer ", ignoreCase = true)) h.substring(7).trim() else null
    }

    private fun matches(given: String, expected: String?) = !expected.isNullOrEmpty() && same(given, expected)

    private fun fail(who: String, now: Long) = synchronized(failures) {
        val f = failures.getOrPut(who) { Failures(0, now, 0) }
        if (now - f.since > windowMs) { f.count = 0; f.since = now }
        f.count++
        if (f.count >= maxFailures) { f.lockedUntil = now + lockMs; f.count = 0; f.since = now }
        // Keep only the most recent addresses when there are many, so the table does not grow without bound
        if (failures.size > 256) failures.entries.minByOrNull { it.value.since }?.let { failures.remove(it.key) }
    }

    companion object {
        /** Constant-time comparison: first digest each into equal-length values, then compare byte by byte, so the time does not vary with how many leading characters matched. */
        fun same(a: String, b: String): Boolean {
            val d = MessageDigest.getInstance("SHA-256")
            val x = d.digest(a.toByteArray(Charsets.UTF_8))
            val y = d.digest(b.toByteArray(Charsets.UTF_8))
            return MessageDigest.isEqual(x, y)
        }

        /**
         * Whether to accept a connection from this address: the local loopback, LAN private ranges (10/8, 172.16/12, 192.168/16),
         * the carrier-grade NAT range commonly used by private mesh networks (100.64/10), IPv4 link-local, as well as IPv6 unique local
         * (fc00::/7) and link-local (fe80::/10). Public addresses (for example when on mobile data) are never accepted.
         */
        fun privateAddress(a: InetAddress): Boolean {
            val v4 = when (a) {
                is Inet4Address -> a.address
                is Inet6Address -> a.address.let { b ->
                    // An IPv4-mapped IPv6 form (::ffff:a.b.c.d) is treated as IPv4
                    if ((0 until 10).all { b[it] == 0.toByte() } && b[10] == 0xff.toByte() && b[11] == 0xff.toByte()) b.copyOfRange(12, 16) else null
                }
                else -> null
            }
            if (v4 != null) {
                val o0 = v4[0].toInt() and 0xff
                val o1 = v4[1].toInt() and 0xff
                return o0 == 127 || o0 == 10 || (o0 == 172 && o1 in 16..31) || (o0 == 192 && o1 == 168) ||
                    (o0 == 100 && o1 in 64..127) || (o0 == 169 && o1 == 254)
            }
            if (a.isLoopbackAddress) return true
            val b0 = a.address[0].toInt() and 0xff
            val b1 = a.address[1].toInt() and 0xff
            return (b0 and 0xfe) == 0xfc || (b0 == 0xfe && (b1 and 0xc0) == 0x80)
        }
    }
}
