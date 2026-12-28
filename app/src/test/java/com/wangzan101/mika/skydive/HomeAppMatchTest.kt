package com.wangzan101.mika.skydive

import com.wangzan101.mika.skydive.ui.HomeSearchRequest
import com.wangzan101.mika.skydive.ui.homeAppMatches
import com.wangzan101.mika.skydive.ui.nextHomeSearchRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAppMatchTest {
    private fun wechat(q: String) = homeAppMatches("微信", "WeChat", "com.tencent.mm", q)
    private fun play(q: String) = homeAppMatches("Play 商店", "Play Store", "com.android.vending", q)

    /** Recognizes the Chinese name, English name, and package name; also recognizes a name embedded in the search query (Skydive types the English name first, then adds the Chinese one). */
    @Test fun matchesNamesInEitherLanguage() {
        assertTrue(wechat("微"))
        assertTrue(wechat("wechat"))
        assertTrue(wechat("WeChat微"))
        assertTrue(wechat("tencent.mm"))
        assertTrue(play("play store"))
        assertTrue(play("Play Store app"))
        assertFalse(wechat("Gmail"))
        assertFalse(play("微信"))
    }

    /** Only entering a search intent advances the request sequence and carries the matching id; a plain return to home does not wrongly trigger clearing/refocusing. */
    @Test fun searchRequestAdvancesOnlyForSearchIntents() {
        val initial = HomeSearchRequest()
        assertEquals(initial, nextHomeSearchRequest(initial, search = false, token = 9))

        val first = nextHomeSearchRequest(initial, search = true, token = 1)
        assertEquals(HomeSearchRequest(seq = 1, token = 1), first)

        assertEquals(first, nextHomeSearchRequest(first, search = false, token = 0))

        val second = nextHomeSearchRequest(first, search = true, token = 2)
        assertEquals(HomeSearchRequest(seq = 2, token = 2), second)
    }
}
