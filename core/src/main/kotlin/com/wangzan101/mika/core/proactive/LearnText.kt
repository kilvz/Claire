package com.wangzan101.mika.core.proactive

import com.wangzan101.mika.core.learn.memory.SensitiveFilter
import java.text.Normalizer

/**
 * Shared handling for text distilled for persistence (sentences, topic names, contact display names). URLs, tracking numbers and phone numbers are kept as-is:
 * that is exactly what the user will look for later; only login credentials are blocked ([sensitive]).
 */
internal object LearnText {
    fun nfkc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC)

    /**
     * Whether text produced by summarization and to be persisted (sentences, topic names, contact display names) passes the sensitive-information check: beyond the main program's [SensitiveFilter],
     * login-credential wordings it does not recognize are checked as well ([authCode]). A hit rejects the whole entry. [full] is the cleaned, untruncated whole.
     */
    fun sensitive(full: String): Boolean = SensitiveFilter.hit(full) != null || authCode(nfkc(full))

    // the character set does not start with a colon ("[:" may be read as the start of a named character class by Android's regex engine), so the colon goes later
    /**
     * Before a distilled one-sentence summary is persisted: clean it into a single line; drop the whole sentence if it fails the sensitive-info check (return null); truncate to the length limit
     * ([LearnTuning.BRIEF_MAX_CJK] for mostly CJK text, [LearnTuning.BRIEF_MAX] otherwise). Null when empty.
     */
    fun brief(raw: String): String? {
        val full = NoticeFilter.clean(raw, 1_000)
        if (full.isEmpty() || sensitive(full)) return null
        val max = if (mostlyCjk(full)) LearnTuning.BRIEF_MAX_CJK else LearnTuning.BRIEF_MAX
        // counted by character (code point), not by UTF-16 unit: fifty Chinese characters are fifty
        val end = if (full.codePointCount(0, full.length) <= max) full.length else full.offsetByCodePoints(0, max)
        return full.substring(0, end).trim().ifEmpty { null }
    }

    /** CJK characters (Han, kana, Hangul) make up 30% or more of the text. */
    private fun mostlyCjk(s: String): Boolean {
        var cjk = 0
        var total = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (!Character.isWhitespace(cp)) {
                total++
                val script = Character.UnicodeScript.of(cp)
                if (script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA ||
                    script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.HANGUL) cjk++
            }
            i += Character.charCount(cp)
        }
        return total > 0 && cjk * 10 >= total * 3
    }

    // Digits are always written as \p{Nd} (decimal digits of any script, meaning the same on a desktop JVM as on Android), never \d; whitespace means only spaces and tabs
    // (text has already been cleaned into a single line before it arrives). Case-insensitive matching is not enabled (on the JVM it only covers ASCII by default): the whole text is lowercased first, and all word lists are written in lowercase.
    private const val CODE = "(?:[a-z]{1,3}-)?\\p{Nd}{4,}|\\p{Nd}{3}[ -]\\p{Nd}{3,4}"
    private const val GAP = "[ \t:：=,，是为為叫(（\\[【「『《“\"]{0,4}(?:(?:is|was|are|es|é)[ \t]*[：:]?[ \t]*)?"
    // what follows a password word may be alphanumeric (e.g. a Chinese "password" word followed by abc12345), but it must contain a digit: otherwise, in Latin-script languages, any following word would match
    private const val SECRET = "(?=[a-z0-9]*\\p{Nd})[a-z0-9]{4,}"

    // wordings for "a code used to log in or confirm identity" that [SensitiveFilter] does not recognize. Only this kind is included: pickup codes, redemption codes, invitation codes and postal codes are not credentials and are not listed here.
    private const val AUTH_WORDS =
        "登录码|登陆码|登入码|确认码|认证码|授权码|短信码|随机码|注册码|绑定码|核验码|交易码|提现码|" +
            "驗證碼|校驗碼|動態碼|安全碼|登錄碼|登入碼|確認碼|認證碼|授權碼|簡訊碼|隨機碼|註冊碼|綁定碼|" +
            "認証コード|確認コード|認証番号|暗証番号|セキュリティコード|" +
            "인증번호|인증 ?코드|보안 ?코드|확인 ?코드|" +
            "c[oó]digo de (?:verificaci[oó]n|verificação|seguridad|segurança|confirmaci[oó]n|confirmação|acceso|acesso)|" +
            "код (?:подтверждения|проверки|доступа|авторизации|для входа)|проверочный код|" +
            "kode (?:verifikasi|otp|keamanan|konfirmasi|login|masuk)|" +
            "doğrulama kodu|güvenlik kodu|mã xác minh|mã xác thực|" +
            "دەلىللەش كودى|delillesh kodi|" +
            "رمز التحقق|رمز التأكيد|رمز الدخول|کد تایید|کد تأیید|کد ورود"
    // "password" in spellings and languages that [SensitiveFilter] does not recognize
    private const val PASSWORD_WORDS =
        "密碼|ワンタイムパスワード|パスワード|パスコード|비밀번호|contraseña|senha|пароль|kata sandi|كلمة المرور|رمز عبور|" +
            "şifre|parola|mật khẩu|palavra-passe|گذرواژه|پارول|parol"
    private val AUTH_THEN_CODE = Regex("(?:$AUTH_WORDS)$GAP(?:$CODE)")
    private val PASSWORD_THEN_SECRET = Regex("(?:$PASSWORD_WORDS)$GAP$SECRET")
    private val CODE_THEN_AUTH =
        Regex("(?<!\\p{Nd})\\p{Nd}{4,}[ \t]*(?:就是|是|为|為)(?:你的|您的|我的)?[ \t]*(?:$AUTH_WORDS|$PASSWORD_WORDS)")
    private val SPACES = Regex("[ \t]+")

    // a bare "code" in English: cases where the preceding word shows it is not a credential (zip code, error code…) do not count. With a colon, equals sign or "is" in between, 4 digits count;
    // separated only by spaces it takes 5 or more — 4 digits are usually a year ("… of Code 2026")
    private val ENGLISH_CODE = Regex(
        "(?<![a-z])codes?(?![a-z])(?:[ \t]*(?:[：:=]|(?:is|was)(?![a-z])[ \t]*[：:]?)[ \t]*(?:$CODE)" +
            "|[ \t]{1,2}(?:(?:[a-z]{1,3}-)?\\p{Nd}{5,}|\\p{Nd}{3}[ -]\\p{Nd}{3,4}))",
    )
    private val CODE_IS_YOUR = Regex("(?<!\\p{Nd})\\p{Nd}{4,} is (?:your|the) (?:[a-z-]+ ){0,3}?code(?![a-z])")
    private val NOT_AUTH = setOf(
        "zip", "postal", "post", "area", "country", "dial", "error", "status", "exit", "return", "response", "http",
        "promo", "promotion", "coupon", "discount", "voucher", "invite", "invitation", "referral",
        "pickup", "collection", "tracking", "booking", "reservation", "order", "product", "item", "model",
        "qr", "bar", "source", "color", "colour", "dress", "course", "class", "room", "gate", "door",
    )

    /**
     * Whether it looks like it carries a login credential: cases such as "login code 482913", "482913 is your login code" and "Your code is 482913" — a credential wording right next to
     * a code of 4 or more digits (only very short connectors are allowed in between). [nfkc] is text with full-width/half-width normalized. This is only the part that can be checked literally, not a guarantee.
     */
    fun authCode(nfkc: String): Boolean {
        val t = nfkc.lowercase()
        if (AUTH_THEN_CODE.containsMatchIn(t) || PASSWORD_THEN_SECRET.containsMatchIn(t) || CODE_THEN_AUTH.containsMatchIn(t)) return true
        // codes with spaces in between ("login code 4 8 2 9 1 3"): check once more with whitespace removed. Only for "code" wordings: the password rule matches alphanumerics after it,
        // and removing whitespace would merge the rest of the sentence into one word ("senha alterada em 12 de …"); the English "code" looks at the preceding word and must not be merged either
        val compact = SPACES.replace(t, "")
        if (AUTH_THEN_CODE.containsMatchIn(compact)) return true
        if (ENGLISH_CODE.findAll(t).any { wordBefore(t, it.range.first) !in NOT_AUTH }) return true
        return CODE_IS_YOUR.findAll(t).any { m ->
            val at = m.value.lastIndexOf("code")
            wordBefore(t, m.range.first + at) !in NOT_AUTH
        }
    }

    /** The English word immediately before [index] (separated by spaces or hyphens); empty string when there is none. */
    private fun wordBefore(s: String, index: Int): String {
        var end = index
        while (end > 0 && (s[end - 1] == ' ' || s[end - 1] == '-' || s[end - 1] == '\t')) end--
        var start = end
        while (start > 0 && s[start - 1] in 'a'..'z') start--
        return s.substring(start, end)
    }
}
