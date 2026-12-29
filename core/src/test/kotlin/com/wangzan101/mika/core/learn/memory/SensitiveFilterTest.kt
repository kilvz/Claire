package com.wangzan101.mika.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SensitiveFilterTest {
    @Test fun passwordWithDigitsHit() {
        assertEquals("password", SensitiveFilter.hit("支付密码是123456"))
        assertNotNull(SensitiveFilter.hit("门禁口令:8866"))
        assertNotNull(SensitiveFilter.hit("123456是我的密码"))
        assertNull(SensitiveFilter.hit("用户忘了密码时会找客服")) // keyword only, with no digit/letter string
    }

    @Test fun verificationCodeHit() {
        assertNotNull(SensitiveFilter.hit("验证码 4821"))
        assertNotNull(SensitiveFilter.hit("信用卡 CVV 是 1234"))
        assertNotNull(SensitiveFilter.hit("PIN: 0000"))
    }

    @Test fun idNumberHit() {
        assertEquals("id_number", SensitiveFilter.hit("我的身份证 11010519491231002X"))
        assertEquals("id_number", SensitiveFilter.hit("证件号440308199001011239"))
    }

    @Test fun idFormatWithBadDateOrCheckDigitNotId() {
        assertNotEquals("id_number", SensitiveFilter.hit("单号 440308199001011234")) // check digit is wrong
        assertNotEquals("id_number", SensitiveFilter.hit("单号 110105194913310021")) // month 13
    }

    @Test fun fullWidthAndSpacedDigitsHit() {
        assertNotNull(SensitiveFilter.hit("验证码 1 2 3 4"))
        assertNotNull(SensitiveFilter.hit("支付密码是１２３４５６"))
        assertEquals("id_number", SensitiveFilter.hit("身份证１１０１０５１９４９１２３１００２Ｘ"))
    }

    @Test fun pinAndOtpNeedDigits() {
        assertNotNull(SensitiveFilter.hit("otp 552211"))
        assertNull(SensitiveFilter.hit("pin this note to the top"))
        assertNull(SensitiveFilter.hit("PIN: abcd"))
    }

    @Test fun luhnCardHit() {
        assertEquals("card_number", SensitiveFilter.hit("卡号 4111111111111111"))
        assertEquals("card_number", SensitiveFilter.hit("卡号 4111 1111 1111 1111"))
        assertEquals("card_number", SensitiveFilter.hit("卡号6222020200112233446")) // 19 digits, passes Luhn
    }

    @Test fun nonLuhnLongNumberNotHit() {
        assertNull(SensitiveFilter.hit("订单号 4111111111111112"))
    }

    @Test fun phoneAndAddressAllowed() {
        assertNull(SensitiveFilter.hit("我手机号 13800138000"))
        assertNull(SensitiveFilter.hit("寄到浦东张江路 100 号"))
        assertNull(SensitiveFilter.hit("用户的妈妈在微信里备注为『老妈』,生日 1960-05-01"))
        assertNull(SensitiveFilter.hit("用户把便签置顶 pinned 了 2024 年的计划")) // pin must be a whole word
    }

    @Test fun apiKeyHit() {
        assertEquals("api_key", SensitiveFilter.hit("key 是 sk-" + "a1B2c3D4e5F6g7H8i9J0k1L2"))
    }

    @Test fun englishVariantsHit() {
        assertNotNull(SensitiveFilter.hit("my password is hunter2"))
        assertNotNull(SensitiveFilter.hit("Passcode: 7788"))
        assertNotNull(SensitiveFilter.hit("the verification code was 552211"))
        assertNotNull(SensitiveFilter.hit("security code 998"+"7"))
    }

    @Test fun passwordWithSymbolsHit() {
        assertEquals("password", SensitiveFilter.hit("WiFi密码是 P@ssw0rd!"))
        assertNotNull(SensitiveFilter.hit("密码是 Abc@1234"))
        assertNotNull(SensitiveFilter.hit("密码是 my_pass123"))
        assertNotNull(SensitiveFilter.hit("密码是 'qwe!123'"))
        assertNotNull(SensitiveFilter.hit("P@ssw0rd!是我的密码"))
        assertNotNull(SensitiveFilter.hit("my password is C0rr3ct!Horse"))
    }

    @Test fun quotedPasswordHit() {
        assertNotNull(SensitiveFilter.hit("邮箱密码是 \"abc12345\""))
    }

    @Test fun symbolRulesDoNotFlagDescriptions() {
        assertNull(SensitiveFilter.hit("密码为 12-32 位")) // digits with separators: it's describing a length
        assertNull(SensitiveFilter.hit("password is n/a"))
        assertNull(SensitiveFilter.hit("密码是 \$DB_PASSWORD")) // a variable, not the password itself
        assertNull(SensitiveFilter.hit("密码是 <your-password>"))
        assertNull(SensitiveFilter.hit("My password can't be reset online")) // an apostrophe in a contraction isn't a symbol in a password
    }

    /** Ways of saying "password" in other languages (11 languages registered in the word list): forms where the keyword is immediately followed by, or separated only by a colon, equals sign, or space, are all blocked; capitalized first letters are also blocked;
     * digits appearing after the keyword with one word in between are not blocked; "parole" does not count. */
    @Test fun passwordWordsInOtherLanguagesHit() {
        for (text in listOf(
            "Senha: casa2024", "la contraseña = Tx77kk", "Пароль: qwerty12", "Şifre: Ank12345", "Mật khẩu: Ab12cd34",
            "パスワード: Ab12cd34", "비밀번호 1234", "كلمة المرور: 123456", "kata sandi: Akujuga123",
            "palavra-passe: Portugal26", "پارول Uyghur99",
        )) assertEquals(text, "password", SensitiveFilter.hit(text))
        for (text in listOf(
            "o usuário esqueceu a senha", "la contraseña se cambió el 12 de noviembre", "parole hearing 2026",
        )) assertNull(text, SensitiveFilter.hit(text))
    }

    // The three below are general rules, not one-off cases: if any variant breaks when widening or narrowing the regex, it will be reported

    /** A password with symbols must be caught no matter which quotes wrap it, whether the keyword comes before or after, in Chinese or English; the quote type shouldn't decide whether it's caught. */
    @Test fun symbolPasswordInAnyQuoteHit() {
        val quotes = listOf("\"" to "\"", "'" to "'", "“" to "”", "‘" to "’", "「" to "」", "『" to "』")
        val secrets = listOf("abc!12345", "Mika_2024", "Home-5G#88", "p@ss-123", "zz!9yy8")
        for ((open, close) in quotes) for (secret in secrets) {
            val q = "$open$secret$close"
            for (text in listOf("密码是 $q", "WiFi密码是$q", "邮箱密码:$q", "my password is $q", "password: $q", "${q}是我的密码")) {
                assertEquals(text, "password", SensitiveFilter.hit(text))
            }
        }
    }

    /** Variable names, template placeholders, and masking only refer to a password, they aren't the password itself: none of these forms should be caught. */
    @Test fun placeholdersAreNotPasswords() {
        val placeholders = listOf(
            "\$DB_PASSWORD", "\${WIFI_PASS}", "<your-password>", "<hidden>", "%WIFI_PASS%", "{{wifi_password}}", "[REDACTED]", "******",
        )
        for (p in placeholders) for (text in listOf("密码是 $p", "WiFi密码为$p", "password: $p", "my password is $p")) {
            assertNull(text, SensitiveFilter.hit(text))
        }
    }

    /** A segment with only digits and separators describes length or rules, not a password. */
    @Test fun digitOnlyRangesAreDescriptions() {
        for (text in listOf("密码为 12-32 位", "密码是 1-2-3 位", "密码是 8~16 位", "密码为 6/8 位", "password is 8-64 characters")) {
            assertNull(text, SensitiveFilter.hit(text))
        }
    }
}
