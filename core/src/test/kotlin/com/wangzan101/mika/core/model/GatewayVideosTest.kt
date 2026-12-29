package com.wangzan101.mika.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayVideosTest {
    @Test fun gatewayBackendsMatchTheirHosts() {
        assertSame(OpenRouterVideos, VideoBackends.forBaseUrl("https://openrouter.ai/api/v1"))
        assertSame(OpenRouterVideos, VideoBackends.forBaseUrl("https://eu.openrouter.ai/api/v1"))
        assertSame(XaiVideos, VideoBackends.forBaseUrl("https://api.x.ai/v1"))
        assertSame(XaiVideos, VideoBackends.forBaseUrl("https://api.grok.com/v1"))
        assertSame(OrcaRouterVideos, VideoBackends.forBaseUrl("https://api.orcarouter.ai/v1"))
        assertSame(HunyuanVideo, VideoBackends.forBaseUrl("https://tokenhub.tencentmaas.com/v1"))
        assertEquals(null, VideoBackends.forBaseUrl("https://example.invalid/v1"))
    }

    @Test fun gatewayCapabilitiesAreDeclared() {
        assertTrue(OpenRouterVideos.capabilities("google/veo-3.1").supportsFirstFrame)
        assertTrue(XaiVideos.capabilities("grok-imagine-video-1.5").supportsAudio)
        assertFalse(OrcaRouterVideos.capabilities("orca/orcavideo-1.0").supportsFirstFrame)
        assertEquals(5..5, HunyuanVideo.capabilities("hy-video-v1.5").durations)
    }
}
