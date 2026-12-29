package com.wangzan101.mika.core.net

import java.net.InetAddress
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockWebServer

// MockWebServer.url() performs a reverse lookup on the listening address, and the resulting hostname may not be recognized as a local address.
internal const val MOCK_LOOPBACK = "127.0.0.1"

internal fun MockWebServer.startOnLoopback() = start(InetAddress.getByName(MOCK_LOOPBACK), 0)

internal fun MockWebServer.loopbackUrl(path: String): HttpUrl =
    checkNotNull("http://$MOCK_LOOPBACK:$port/".toHttpUrl().resolve(path))
