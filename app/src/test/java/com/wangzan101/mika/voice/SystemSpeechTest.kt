package com.wangzan101.mika.voice

import com.wangzan101.mika.core.device.DeviceProfile
import com.wangzan101.mika.core.device.SystemSkin
import com.wangzan101.mika.core.device.VendorFamily
import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SystemSpeechTest {
    @Test
    fun errorCodesMapToFailures() {
        assertNull(SystemSpeech.failureOf(SpeechRecognizer.ERROR_NO_MATCH))
        assertNull(SystemSpeech.failureOf(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(SpeechFailure.Busy, SystemSpeech.failureOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY))
        assertEquals(SpeechFailure.Network, SystemSpeech.failureOf(SpeechRecognizer.ERROR_NETWORK))
        assertEquals(SpeechFailure.Network, SystemSpeech.failureOf(SpeechRecognizer.ERROR_NETWORK_TIMEOUT))
        assertEquals(SpeechFailure.NoPermission, SystemSpeech.failureOf(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(SpeechFailure.AudioError, SystemSpeech.failureOf(SpeechRecognizer.ERROR_AUDIO))
        assertEquals(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed), SystemSpeech.failureOf(SpeechRecognizer.ERROR_CLIENT))
    }

    /** Errors reported only after pressing, when the service is already registered, must not be described as "this phone has no built-in recognition" (#795). */
    @Test
    fun runtimeServiceErrorsAreFailuresNotMissingRecognition() {
        val failed = SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)
        assertEquals(failed, SystemSpeech.failureOf(12))
        assertEquals(failed, SystemSpeech.failureOf(13))
        assertEquals(failed, SystemSpeech.failureOf(14))
        assertEquals(failed, SystemSpeech.failureOf(15))
        assertEquals(failed, SystemSpeech.failureOf(999))
    }

    /** On-device recognition errors out immediately and hears nothing: retry once with online recognition; do not switch for network, permission, or microphone errors where switching would not help. */
    @Test
    fun onDeviceServiceFailureFallsBackOnline() {
        assertEquals(true, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_CLIENT))
        assertEquals(true, SystemSpeech.onDeviceFallsBack(14))
        assertEquals(true, SystemSpeech.onDeviceFallsBack(999))
        assertEquals(false, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_NETWORK))
        assertEquals(false, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(false, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_AUDIO))
        assertEquals(false, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_NO_MATCH))
    }

    @Test
    fun silenceFromAServiceThatNeverAnsweredIsNoResponse() {
        assertEquals(
            SystemSpeech.Outcome.Fail(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemNoResponse)),
            SystemSpeech.afterSilence(answered = false),
        )
        // A service that already responded is only stuck in this segment: finish based on what was heard, don't count it as unresponsive
        assertEquals(SystemSpeech.Outcome.Finish, SystemSpeech.afterSilence(answered = true))
    }

    @Test
    fun releaseWaitStillEndsWhenTheRecognizerNeverAnswered() {
        assertEquals(
            SystemSpeech.Outcome.Fail(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemNoResponse)),
            SystemSpeech.afterReleaseWait(answered = false),
        )
        assertEquals(SystemSpeech.Outcome.Finish, SystemSpeech.afterReleaseWait(answered = true))
    }

    @Test
    fun languageTagsFollowAppLanguage() {
        assertEquals("zh-CN", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.SimplifiedChinese, java.util.Locale.US))
        assertEquals("zh-TW", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.TraditionalChinese, java.util.Locale.US))
        assertEquals("en-US", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.English, java.util.Locale.CHINA))
        assertEquals("ar-MA", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.Arabic, java.util.Locale.US))
        assertEquals("fr-FR", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.System, java.util.Locale.FRANCE))
        // When the chosen language differs from the system's, use that language's most common region; when the same, keep the system's region
        assertEquals("ja-JP", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.Japanese, java.util.Locale.US))
        assertEquals("pt-BR", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.Portuguese, java.util.Locale.US))
        assertEquals("pt-PT", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.Portuguese, java.util.Locale.forLanguageTag("pt-PT")))
        assertEquals("es-MX", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.Spanish, java.util.Locale.forLanguageTag("es-MX")))
        assertEquals("id-ID", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.Indonesian, java.util.Locale.forLanguageTag("in-ID")))
        // Chinese region is determined by the chosen Simplified/Traditional variant, not the system
        assertEquals("zh-CN", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.SimplifiedChinese, java.util.Locale.TAIWAN))
        assertEquals("zh", SystemSpeech.isoCode("zh-TW"))
        assertEquals("en", SystemSpeech.isoCode("en-US"))
    }

    @Test
    fun appLanguageWithoutRegionFallsBackToItsUsualRegion() {
        // After choosing English in the app, the process default locale is "en" with no region: there is no region to reuse, so we can't just send "en"
        assertEquals("en-US", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.English, java.util.Locale.forLanguageTag("en")))
        assertEquals("ja-JP", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.Japanese, java.util.Locale.forLanguageTag("ja")))
        assertEquals("en-GB", SystemSpeech.speechTag(com.wangzan101.mika.i18n.AppLanguage.English, java.util.Locale.UK))
    }

    @Test
    fun installedTagMatchesTheSameLanguageWrittenDifferently() {
        // What on-device recognition actually reports on Pixel 10 Pro: Taiwan Chinese is installed, but the registered tag carries a script subtag
        val pixel = listOf("en-US", "zh-Hant-TW", "cmn-Hant-TW")
        assertEquals("zh-Hant-TW", SystemSpeech.installedTag("zh-TW", pixel))
        assertEquals("en-US", SystemSpeech.installedTag("en-US", pixel))
        assertEquals("en-US", SystemSpeech.installedTag("en", pixel))
        assertEquals("cmn-Hans-CN", SystemSpeech.installedTag("zh-CN", listOf("en-US", "cmn-Hans-CN")))
        assertEquals("id-ID", SystemSpeech.installedTag("in-ID", listOf("id-ID")))
        // Different regions or different languages do not count as a match
        assertNull(SystemSpeech.installedTag("zh-CN", pixel))
        assertNull(SystemSpeech.installedTag("en-GB", pixel))
        assertNull(SystemSpeech.installedTag("ja-JP", pixel))
        assertNull(SystemSpeech.installedTag("zh-TW", emptyList()))
    }

    @Test
    fun systemLanguageDropsScriptAndExtensions() {
        val system = com.wangzan101.mika.i18n.AppLanguage.System
        assertEquals("zh-CN", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("zh-Hans-CN")))
        assertEquals("zh-TW", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("zh-Hant-TW")))
        assertEquals("sr-RS", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("sr-Latn-RS")))
        assertEquals("de-DE", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("de-DE-u-co-phonebk")))
        assertEquals("ja", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("ja")))
        val english = com.wangzan101.mika.i18n.AppLanguage.English
        assertEquals("en-GB", SystemSpeech.speechTag(english, java.util.Locale.forLanguageTag("en-Latn-GB")))
    }

    private fun svc(name: String, open: Boolean = true) = RecognizerService("a.b/.$name", open, null)

    /** When there is only one recognition service, it is the default: only try the default, no need to try again by name and wait for nothing. */
    @Test
    fun aSingleServiceIsOnlyTriedAsTheDefault() {
        assertEquals(listOf<String?>(null), SystemSpeech.attempts(listOf(svc("One")), remembered = null))
        assertEquals(listOf<String?>(null), SystemSpeech.attempts(emptyList(), remembered = null))
    }

    /** When the default one doesn't respond, try the rest by name, with those open to other apps first; the total is capped. */
    @Test
    fun otherServicesFollowTheDefaultOpenOnesFirst() {
        val services = listOf(svc("Closed", open = false), svc("Open"), svc("Third"))
        assertEquals(listOf(null, "a.b/.Open", "a.b/.Third"), SystemSpeech.attempts(services, remembered = null))
        assertEquals(SystemSpeech.MAX_ATTEMPTS, SystemSpeech.attempts(services + svc("Fourth"), null).size)
    }

    /** The one that answered when tried before goes first and is not repeated; if it's no longer on the phone, ignore it. */
    @Test
    fun theServiceThatAnsweredBeforeGoesFirst() {
        val services = listOf(svc("One"), svc("Two"))
        assertEquals(listOf("a.b/.Two", null, "a.b/.One"), SystemSpeech.attempts(services, remembered = "a.b/.Two"))
        assertEquals(listOf(null, "a.b/.One", "a.b/.Two"), SystemSpeech.attempts(services, remembered = "a.b/.Gone"))
    }

    @Test fun compatibilityIsLimitedToHyperOsFromTheDeviceProfileAndApi() {
        fun compat(sdk: Int, family: VendorFamily, skin: SystemSkin?) = SystemSpeech.serviceCompatibility(sdk, family) { skin }
        assertEquals(true, compat(36, VendorFamily.Xiaomi, SystemSkin.HyperOS))
        assertEquals(true, compat(34, VendorFamily.Xiaomi, SystemSkin.HyperOS))
        assertEquals(false, compat(33, VendorFamily.Xiaomi, SystemSkin.HyperOS))
        // Older systems in the same family and unrecognized skins don't take the compat path
        assertEquals(false, compat(36, VendorFamily.Xiaomi, SystemSkin.MIUI))
        assertEquals(false, compat(36, VendorFamily.Xiaomi, null))
        // other families don't read the skin
        assertEquals(false, SystemSpeech.serviceCompatibility(36, VendorFamily.Generic) { error("skin read for another family") })
        // vendor family is determined from the device profile: Redmi and POCO are both Xiaomi family
        assertEquals(true, compat(36, DeviceProfile.family(" Redmi ", null), SystemSkin.HyperOS))
        assertEquals(true, compat(36, DeviceProfile.family("unknown", "POCO"), SystemSkin.HyperOS))
    }

    @Test fun compatibleSingleServiceStillHasAnExplicitFallback() {
        val one = listOf(svc("Only"))
        assertEquals(listOf(null, "a.b/.Only"), SystemSpeech.attempts(one, null, compatibility = true))
        assertEquals(listOf("a.b/.Only", null), SystemSpeech.attempts(one, "a.b/.Only", compatibility = true))
        assertEquals(listOf<String?>(null), SystemSpeech.attempts(emptyList(), null, compatibility = true))
        assertEquals(SystemSpeech.MAX_ATTEMPTS,
            SystemSpeech.attempts(listOf(svc("One"), svc("Two"), svc("Three"), svc("Four")), null, compatibility = true).size)
    }

    @Test fun clientFallbackIsBoundedAndNeverReopensAfterReleaseOrLosesText() {
        val client = SpeechRecognizer.ERROR_CLIENT
        assertEquals(SystemSpeech.Outcome.NextService, SystemSpeech.afterError(client, true, false, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Fail(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)),
            SystemSpeech.afterError(client, true, false, canTryNext = false))
        assertEquals(SystemSpeech.Outcome.Finish, SystemSpeech.afterError(client, false, false, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Finish, SystemSpeech.afterError(client, true, true, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Fail(SpeechFailure.NoPermission),
            SystemSpeech.afterError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, true, false, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Fail(SpeechFailure.AudioError),
            SystemSpeech.afterError(SpeechRecognizer.ERROR_AUDIO, true, false, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Fail(SpeechFailure.Network),
            SystemSpeech.afterError(SpeechRecognizer.ERROR_NETWORK, true, false, canTryNext = true))
    }

    @Test fun whenMikaIsTheDefaultRecognizerTheOthersAreNamedInstead() {
        assertEquals(listOf("a.b/.One"), SystemSpeech.attempts(listOf(svc("One")), null, skipDefault = true))
        assertEquals(listOf("a.b/.Two", "a.b/.One"), SystemSpeech.attempts(listOf(svc("One"), svc("Two")), "a.b/.Two", skipDefault = true))
        assertEquals(emptyList<String?>(), SystemSpeech.attempts(emptyList(), null, skipDefault = true))
    }
}
