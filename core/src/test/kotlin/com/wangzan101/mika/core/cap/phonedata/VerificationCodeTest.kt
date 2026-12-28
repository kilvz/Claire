package com.wangzan101.mika.core.cap.phonedata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationCodeTest {
    /** Common formats: the code may come after or before the keyword, in Chinese or English; messages without a keyword don't count. */
    @Test
    fun findsCodeNextToTheKeyword() {
        assertEquals("482913", VerificationCode.find("【淘宝】验证码482913，用于登录，5分钟内有效。"))
        assertEquals("7731", VerificationCode.find("【某银行】您的动态码为：7731，请勿泄露。"))
        assertEquals("590214", VerificationCode.find("590214是您的登录验证码，10分钟内有效【美团】"))
        assertEquals("123456", VerificationCode.find("Your verification code is 123456. It expires in 10 minutes."))
        assertEquals("88231", VerificationCode.find("G-88231 is your Google code."))
        assertNull(VerificationCode.find("【快递】您的包裹已到 12 号柜，取件请到 3 栋。"))
    }

    /** Messages whose digits are written in local scripts (Arabic-Indic, Persian, full-width) are read the same way, and the extracted code is ASCII digits. */
    @Test
    fun readsDigitsWrittenInAnyScript() {
        assertEquals("482910", VerificationCode.find("Your verification code is ٤٨٢٩١٠"))
        assertEquals("7731", VerificationCode.find("۷۷۳۱ is your OTP"))
        assertEquals("482913", VerificationCode.find("验证码４８２９１３，用于登录"))
    }

    /** Other numbers such as account suffixes and times don't steal the verification code. */
    @Test
    fun prefersTheNumberByTheKeywordOverOtherNumbers() {
        assertEquals("246810", VerificationCode.find("【招商】尾号1234的账户登录验证码246810，2025年有效。"))
    }
}
