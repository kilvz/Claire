package com.wangzan101.mika.core.cap.phonedata

import com.wangzan101.mika.core.screen.words.UiText
import com.wangzan101.mika.core.screen.words.UiWord
import com.wangzan101.mika.core.screen.words.UiWords

/**
 * Find a verification code in an SMS: first look for a 4–8 digit number next to words like "verification code/security code/one-time code/code/OTP" (both before and after);
 * An SMS without such words is not a verification code SMS. Names for "verification code" in languages other than Chinese and English live in the word list ([UiWords]), which only collects whole phrases, not the standalone word "code". phone_data_read kind=sms_code uses it to pick the latest verification code SMS.
 */
object VerificationCode {
    private val WORDS = "验证码|校验码|动态码|动态密码|确认码|安全码|登录码|verification code|security code|one-time code|passcode|code|otp|" +
        UiWords.beyond(UiWord.VERIFICATION_CODE).joinToString("|") { Regex.escape(it) }
    private val keyword = Regex("(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val after = Regex("(?:$WORDS)[^0-9]{0,12}?(?<![0-9])([0-9]{4,8})(?![0-9])", RegexOption.IGNORE_CASE)
    private val before = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])[^0-9]{0,12}?(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val number = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])")

    /** The SMS first goes through [UiText.fold]: digits written in local numerals (٤٨٢٩١٠) and traditional characters are also recognized; the returned code is always ASCII digits. */
    fun find(text: String): String? {
        val body = UiText.fold(text)
        if (!keyword.containsMatchIn(body)) return null
        after.find(body)?.let { return it.groupValues[1] }
        before.find(body)?.let { return it.groupValues[1] }
        return number.find(body)?.groupValues?.get(1)
    }
}
