package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.net.ProxyFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Project 3 failover decision table: which errors switch to the next model and which do not, pinned down per category. */
class FailoverTest {
    @Test fun quotaSwitchesImmediately() {
        assertEquals(1, Failover.nextIndex(ModelError.QuotaExceeded(), 0, 3))
    }

    @Test fun modelSideFailuresSwitch() {
        assertEquals(1, Failover.nextIndex(ModelError.Auth(), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.IllegalHeader("Authorization"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.ModelNotFound("x"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.ModelNotAvailable("x"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.ToolsUnsupported("x"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.SignInExpired(), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.AccountPlanNotAllowed("xAI"), 0, 3))
        assertEquals(2, Failover.nextIndex(ModelError.ChatGptLimitReached(), 1, 3))
        assertEquals(1, Failover.nextIndex(ModelError.ChatGptNotEligible(), 0, 3))
    }

    @Test fun transientFailuresSwitchAfterRetryGivesUp() {
        assertEquals(1, Failover.nextIndex(ModelError.RateLimited(null), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.Server(503), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.Server(400), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.Network(), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.StreamCut(), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.Proxy(ProxyFailure.Unreachable), 0, 3))
    }

    @Test fun groupUnavailableSwitchesToNextChainLink() {
        // No usable member is left in the group / the group is exhausted: must be able to advance to the next link when the chain still has a healthy model
        assertEquals(1, Failover.nextIndex(ModelError.GroupUnavailable("g"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.GroupExhausted("g"), 0, 3))
        assertNull(Failover.nextIndex(ModelError.GroupUnavailable("g"), 1, 2))
    }

    @Test fun nonModelFailuresDoNotSwitch() {
        assertNull(Failover.nextIndex(ModelError.ContentRefused(), 0, 3))
        assertNull(Failover.nextIndex(ModelError.BadResponse("x"), 0, 3))
        // Bad frames or empty streams in the stream are treated as a broken stream: after retries are exhausted, move to the next one
        assertEquals(1, Failover.nextIndex(ModelError.BadResponse("x", inStream = true), 0, 3))
        assertNull(Failover.nextIndex(ModelError.ContextTooLong(), 0, 3))
        assertNull(Failover.nextIndex(ModelError.ReasoningEffortRejected("x"), 0, 3))
    }

    @Test fun chainEndDoesNotSwitch() {
        assertNull(Failover.nextIndex(ModelError.QuotaExceeded(), 2, 3))
        assertNull(Failover.nextIndex(ModelError.QuotaExceeded(), 0, 1))
    }
}
