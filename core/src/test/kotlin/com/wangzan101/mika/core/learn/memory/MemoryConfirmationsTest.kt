package com.wangzan101.mika.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cross-turn confirmations as phrased in each UI language (the phrase table is in [MemoryConfirmations]). Each sentence is followed by its Chinese counterpart.
 * Both affirmative and negative cases are judged through the real [UserUtterances.addPreviousConfirmation] and [containsMemoryQuote]: only once it is registered can the quote come from that confirmation.
 */
class MemoryConfirmationsTest {
    /** Whether that reply gets registered when the user answered [text] in the previous turn and the assistant said [proposal] the turn before. */
    private fun registered(text: String, proposal: String): Boolean {
        val said = UserUtterances().apply { addPreviousConfirmation(text, proposal, "succeeded"); add("记下来") }
        return said.containsMemoryQuote(text.trim())
    }

    private val ask = "要不要记住这个地址?" // the assistant's question, shared across languages (with a question mark)

    /** Starts with an affirmative and has no negation in the whole sentence: it gets registered. */
    private fun yes(proposal: String = ask, vararg texts: String) = texts.forEach { assertTrue(it, registered(it, proposal)) }

    /** Plain statements, requests, questions: they don't start with an affirmative, so they don't get registered. */
    private fun notYes(proposal: String = ask, vararg texts: String) = texts.forEach {
        assertFalse("confirms: $it", MemoryConfirmations.confirms(it)); assertFalse("registered: $it", registered(it, proposal))
    }

    /** Has a negation, a correction, or a "hold off": not registered. */
    private fun no(vararg texts: String) = texts.forEach { assertTrue("negates: $it", MemoryConfirmations.negates(it)); assertFalse("registered: $it", registered(it, ask)) }

    /** Starts with an affirmation, followed by a negation: not registered. */
    private fun mixed(proposal: String = ask, vararg texts: String) = texts.forEach {
        assertTrue("confirms: $it", MemoryConfirmations.confirms(it)); assertFalse("registered: $it", registered(it, proposal))
    }

    /** These phrases contain no negation. */
    private fun clean(vararg texts: String) = texts.forEach { assertFalse("negates: $it", MemoryConfirmations.negates(it)) }

    private fun proposals(vararg texts: String) = texts.forEach { assertTrue("proposal: $it", MemoryConfirmations.isProposal(it)) }

    private fun notProposals(vararg texts: String) = texts.forEach { assertFalse("proposal: $it", MemoryConfirmations.isProposal(it)) }

    @Test fun languages() {
        assertEquals(listOf("zh-en", "zh-Hant", "ja", "ko", "ru", "es", "pt", "tr", "ar", "fa", "vi", "id"), MemoryConfirmations.languages)
    }

    // Chinese and English: the three regexes originally in UserUtterances were moved over verbatim; behavior unchanged
    @Test fun chineseAndEnglishUnchanged() {
        yes("我建议把这个地址记下来,你觉得怎么样?", "好的,记住吧", "嗯，好的，知微", "好的，我家住张江路100号", "可以")
        yes("Shall I remember your address?", "Sure", "Okay, got it", "Yes, please remember it")
        notYes("要不要记住这个地址?", "我家住张江路100号", "记住这个地址", "My address is Zhangjiang 100")
        no("不用了，谢谢", "好的，不过先别记", "Sure, but not the office one", "Stop")
        mixed("要不要记住这个地址?", "好的，不过先别记")
        proposals("我建议把这个地址记下来", "Shall I remember your address?", "I can remember it for you")
        notProposals("已为你保存地址。", "I have saved your address.")
    }

    @Test fun traditionalChinese() {
        val askHant = "我建議把這個地址記下來" // I suggest saving this address (a suggestion without a question mark)
        yes(askHant, "好的，我住在張江路100號", "可以", "對，地址是張江路100號", "沒錯", "沒問題") // OK / sure / right / that's right / no problem
        notYes(askHant, "我住在張江路100號", "記住這個地址") // I live at 100 Zhangjiang Road / remember this address
        no("不用了，謝謝", "別記這個", "還是不要記") // no need, thanks / don't save this / better not save it
        mixed(askHant, "好的，不過先不要記") // OK, but don't save it for now
        clean("好的，我住在張江路100號")
        proposals("我建議把這個地址記下來", "要不要我記住這個地址", "需不需要記住", "我可以幫你記住") // I suggest... / should I remember this address... / do you need me to remember / I can remember it for you
        notProposals("我已經記住這個地址了") // I've already remembered this address
    }

    @Test fun japanese() {
        val askJa = "住所を覚えておきましょうか。" // Should I save the address? (a question without a question mark)
        yes(askJa,
            "はい、住所は張江路100号です", // yes, the address is 100 Zhangjiang Road
            "はい、お願いします", "はいお願いします", // yes, please
            "ええ、そうです", // yes, that's right
            "うん、覚えといて", // yeah, remember it for me
            "ぜひお願いします", // please do, by all means
            "お願いします", // please
            "いいですよ", // sure
            "わかりました", // got it
            "あ、はい、それでお願いします", // ah, yes, please do
        )
        notYes(askJa,
            "住所は張江路100号です", // Address is 100 Zhangjiang Road
            "覚えないでください", // Please don't remember it
            "いいです", // No thanks (possibly a polite decline)
            "それでいいですか？", // Is that okay?
            "覚えておいてください", // Please remember it for me
        )
        no("いいえ、違います", // No, that's wrong
            "覚えないでください", // Please don't remember it
            "結構です", // No thanks
            "要らない", // Not needed
            "やめてください", // Please stop
            "忘れてください", // Please forget it
        )
        mixed(askJa, "はい、でも住所は違います") // Yes, but the address is wrong
        clean("はい、それでいいですよ", // Yes, that's fine
            "はい、間違いないです。覚えてください", // Yes, that's correct. Please remember it
            "住所は間違いなく張江路100号です", // The address is indeed 100 Zhangjiang Road
        )
        proposals("住所を覚えておきましょうか。", "覚えておいたほうがいいですか？", "覚えておくことはできます。", "住所を覚えておきましょう。", "住所は張江路100号ですか？")
        notProposals("住所を覚えました。", "承知しました。", "わかりました。")
    }

    @Test fun korean() {
        val askKo = "주소를 기억해 둘까요?" // Shall I remember the address?
        yes(askKo,
            "네, 주소는 장강로 100호예요", // Yes, the address is 100 Zhangjiang Road
            "예, 기억해 주세요", // Yes, please remember it
            "좋아요", // Okay
            "그래요, 기억해 주세요", // All right, please remember it
            "부탁드려요", // Please do
            "물론이죠", // Of course
            "맞아요, 장강로 100호 맞아요", // Right, it's 100 Zhangjiang Road indeed
        )
        notYes(askKo, "주소는 장강로 100호예요", "기억해 주세요", "어? 뭐라고요?") // The address is 100 Zhangjiang Road / Please remember it / Huh? What did you say?
        no("아니요, 아니에요", // No
            "하지 마세요", // Please don't
            "기억하지 마세요", // Please don't remember it
            "필요 없어요", // Not needed
            "그만둬요", // Forget it
            "아직은요", // Not yet
        )
        mixed(askKo, "네, 하지만 주소가 달라요") // Yes, but the address is different
        clean("네, 주소는 장강로 100호예요", "네, 잊지 마세요", "네, 그만큼은 기억해 주세요") // Yes, please don't forget / Yes, please remember that much
        proposals("주소를 기억해 둘까요?", "제가 기억해 둘게요.", "기억해 두면 좋을 것 같아요.", "원하시면 기억해 드릴게요.")
        notProposals("주소를 기억해 두었어요.") // The address has already been remembered
    }

    @Test fun russian() {
        val askRu = "Могу запомнить ваш адрес." // I can remember your address (a suggestion without a question mark)
        yes(askRu,
            "Да, адрес — Чжанцзянлу 100", // Yes, the address is 100 Zhangjiang Road
            "Конечно", // Of course
            "Давайте", // Sure
            "Хорошо, запомните", // Okay, remember it
            "Согласен", // Agreed
            "Всё верно", // All correct
        )
        notYes(askRu, "Мой адрес Чжанцзянлу 100", "Запомните мой адрес", "Да ну тебя") // My address is 100 Zhangjiang Road / Please remember my address / Come on
        no("Нет, не надо", // No, no need
            "Не сейчас", // Not now
            "Стой", // Wait
            "Забудь", // Forget it
            "Пока нет", // Not for now
            "Спасибо, не надо", // Thanks, no need
        )
        mixed(askRu, "Да, но адрес другой") // Yes, but the address is different
        clean("Да, адрес совпадает", "Да, конечно, запомните") // Yes, the address matches / Yes, of course, remember it
        proposals("Могу запомнить ваш адрес.", "Хотите, я запомню адрес?", "Предлагаю сохранить адрес.", "Стоит ли запомнить адрес?", "Мне запомнить это?")
        notProposals("Я запомнил ваш адрес.", "Адрес сохранён.") // I remembered your address / The address has been saved
    }

    @Test fun spanish() {
        val askEs = "Puedo recordar tu dirección." // I can remember your address (a suggestion without a question mark)
        yes(askEs,
            "Sí, vivo en la calle Zhangjiang 100", // Yes, I live at 100 Zhangjiang Road
            "Si, claro", // Yes, of course (sí without the accent)
            "Vale", // OK
            "Claro", // Of course
            "De acuerdo", // Agreed
            "Perfecto", // Great
            "Me parece bien", // Sounds good to me
            "Correcto", // Right
            "Claro que sí, guárdalo", // Of course, save it
        )
        notYes(askEs, "Si puedes, recuérdalo", "Vivo en la calle Zhangjiang 100", "Recuerda mi dirección") // If you can, remember it for me (si without the accent means "if") / I live at... / Remember my address
        no("Mejor no", // Better not
            "Todavía no", // Not yet
            "Olvídalo", // Forget it
            "Ahora no", // Not now
            "Espera", // Wait
        )
        mixed(askEs, "Sí, pero no la guardes") // Yes, but don't save it for now
        clean("Sí, exactamente") // Yes, exactly
        proposals("Puedo recordar tu dirección.", "¿Quieres que recuerde tu dirección?", "Te sugiero guardarla.", "¿Qué te parece si la guardo?", "Sería buena idea guardarla.")
        notProposals("He guardado tu dirección.", "Tu dirección está guardada.") // I already saved your address / Your address is saved
    }

    @Test fun portuguese() {
        val askPt = "Posso guardar a tua morada." // I can save your address (a suggestion without a question mark)
        yes(askPt,
            "Sim, moro na rua Zhangjiang 100", // Yes, I live at 100 Zhangjiang Road
            "Claro", // Of course
            "Com certeza", // Sure
            "De acordo", // Agreed
            "Tá bom", // OK
            "Está bem", // Fine
            "Pode guardar", // You can save it
            "Sem problema", // No problem
        )
        notYes(askPt, "Moro na rua Zhangjiang 100", "Guarda a minha morada", "Pode ser") // I live at 100 Zhangjiang Road / Save my address / "Sure, maybe" (could also mean "talk later")
        no("Não", "Melhor não", "Esquece", "Ainda não", "Por enquanto não") // No / Better not / Forget it / Not yet / Not for now
        mixed(askPt, "Sim, mas mais tarde") // Yes, but later
        clean("Sim, moro na rua Zhangjiang 100")
        proposals("Posso guardar a tua morada.", "Queres que eu guarde a morada?", "Quer que eu lembre a morada?", "Que tal eu guardar isso?")
        notProposals("Guardei a tua morada.", "A morada está guardada.") // I saved your address / The address is saved
    }

    @Test fun turkish() {
        val askTr = "Kaydedeyim mi" // Shall I save it? (a question without a question mark)
        yes(askTr,
            "Evet, adresim Zhangjiang Caddesi 100", // Yes, my address is 100 Zhangjiang Road
            "Tabii", "Tabi ki", // Of course
            "Tamam", // Okay
            "Olur", // Sure
            "Elbette", // Of course
            "Peki", // Alright
            "Doğru", // Right
        )
        notYes(askTr, "Olur mu?", "Adresim Zhangjiang Caddesi 100") // Is that okay? / My address is 100 Zhangjiang Road
        no("Hayır", // No
            "Yapma", // Don't do it
            "Gerek yok", // No need
            "Unut", // Forget it
            "Olmaz", // Not possible
            "Dur", // Wait
            "Şimdilik değil", // Not for now
        )
        mixed(askTr, "Evet ama sonra") // Yes, but later
        clean("Evet, adresim Zhangjiang Caddesi 100")
        proposals("Kaydedeyim mi?", "Adresinizi hatırlayayım mı?", "Hatırlayabilirim.", "İster misiniz?", "Bunu kaydedeyim mi")
        notProposals("Adresinizi kaydettim.", "Tamam, kaydoldu.") // I saved your address / OK, saved
    }

    @Test fun arabic() {
        val askAr = "هل أحفظ هذا العنوان" // Should I save this address? (question without a question mark, «هل» is an interrogative word)
        yes(askAr,
            "نعم، عنواني هو تشانغجيانغ 100", // Yes, my address is Zhangjiang Road 100
            "بلى", // Yes
            "أجل", // Yes
            "حسناً، احفظه", // OK, save it (with diacritics)
            "طيب", // OK
            "تمام", // OK
            "موافق", // Agree
            "أكيد", // Of course
            "حاضر", // OK
            "لا مشكلة، احفظه", // No problem, save it
            "نَعَمْ، عَنْوانِي هُوَ تْشَانْغْجِيَانْغ", // Yes, my address is Zhangjiang Road (whole sentence with diacritics)
        )
        notYes(askAr, "عنواني هو تشانغجيانغ 100") // My address is Zhangjiang Road 100
        no("لا", // No
            "لا داعي", // No need
            "لن أفعل", // I won't do it
            "إلغاء", // cancel
            "انسَ ذلك", // forget it
            "ليس الآن", // not now
            "بدون", // no
        )
        mixed(askAr, "نعم، لكن لا تحفظ العنوان") // yes, but don't save this address
        mixed("هل أحفظ هذا العنوان؟", "حسناً، لا تحفظ") // OK, but don't save (the Arabic question mark «؟» also counts as a question)
        clean("نعم، عنواني هو تشانغجيانغ 100", "لا مشكلة، احفظه", "نعم، هذا صحيح") // yes, this is correct
        proposals("هل أحفظ هذا العنوان؟", "هل أحفظ هذا العنوان", "أقترح أن أحفظ العنوان.", "يمكنني حفظ العنوان.")
        notProposals("حفظت العنوان.", "تم حفظ العنوان.") // I saved the address / the address has been saved
    }

    @Test fun persian() {
        val askFa = "بهتره آدرس را یادت باشه." // you'd better remember this address (a suggestion without a question mark)
        yes(askFa,
            "بله، آدرسم چانگجیانگ ۱۰۰ است", // yes, my address is 100 Zhangjiang Road
            "آره", // yes
            "باشه", // OK
            "حتماً", // definitely
            "خوبه", // good
            "درسته", // right
            "قبول", // agree
            "مشکلی نیست", // No problem
        )
        notYes(askFa, "آدرسم چانگجیانگ ۱۰۰ است") // My address is Zhangjiang Road 100
        no("نه", // No
            "نکن", // Don't do it
            "یادت نباشه", // Don't remember it
            "لغو", // Cancel
            "فراموش کن", // Forget it
            "لازم نیست", // Not needed
            "الان نه", // Not now
        )
        mixed(askFa, "بله، اما یادت نباشه") // Yes, but don't remember it
        mixed(askFa, "باشه ولی یادت نباشه") // OK, but don't remember it
        clean("بله، آدرسم چانگجیانگ ۱۰۰ است", "بله، خانه‌ات چانگجیانگ ۱۰۰ است") // Yes, your home is at Zhangjiang Road 100 (with zero-width joiner)
        proposals("می‌توانم آدرس را به خاطر بسپارم.", "آیا می‌خواهی آدرس را یادت باشد؟", "بهتره آدرس را یادت باشه.", "این آدرس رو به خاطر بسپارم")
        notProposals("آدرس را به خاطر سپردم.", "به خاطر داشتن آدرس مهم است.") // I remembered this address / Remembering the address is important
    }

    @Test fun vietnamese() {
        val askVi = "Lưu lại nhé" // I'll save it (a question without a question mark)
        yes(askVi,
            "Vâng, địa chỉ của mình là Zhangjiang 100", // Yes, my address is Zhangjiang Road 100
            "Dạ", // yes
            "Được", // sure
            "Đúng rồi", // right
            "Đồng ý", // agree
            "Ổn", // no problem
            "Hay đấy", // nice
            "Ổn, nhớ giúp nhé", // no problem, please remember it for me
        )
        notYes(askVi, "Địa chỉ của mình là Zhangjiang 100", "Được không?", "Cứ nhớ đi", "Vang, ban nho giup dia chi nha") // "my address is..." / "is that okay?" / "just write it down" / "yes, help me note the address" typed without diacritics
        no("Không", "Chưa", "Đừng", "Thôi", "Quên đi", "Chưa cần", "Bỏ đi") // no / not yet / don't / never mind / forget it / not needed yet / drop it
        mixed(askVi, "Vâng, nhưng để sau") // yes, but later
        clean("Không vấn đề gì", "Đúng rồi, hãy nhớ giúp") // no problem / right, please remember it
        proposals("Mình có thể nhớ địa chỉ này.", "Mình nên nhớ địa chỉ này không?", "Lưu lại nhé", "Được không")
        notProposals("Mình đã lưu địa chỉ.", "Địa chỉ đã được lưu.") // I already saved the address / the address has been saved
    }

    @Test fun indonesian() {
        val askId = "Mau saya catat?" // should I write it down?
        yes(askId,
            "Iya, alamat saya Zhangjiang 100", // yes, my address is Zhangjiang Road No. 100
            "Ya, catat", // yes, write it down
            "Boleh", "Boleh, catat", // sure / sure, write it down
            "Silakan catat", // Please note it down
            "Tentu", // Of course
            "Setuju", // Agree
            "Benar", // Right
            "Sip", // Alright
            "Mantap", // Great
        )
        notYes(askId,
            "Boleh tolong catat alamat saya?", // Can you note down my address? ("boleh" is followed by more words; it's a request, not an affirmation)
            "Yang tadi jangan dicatat", // Don't note down the one from just now
            "Alamat saya Zhangjiang 100", // My address is 100 Zhangjiang Road
            "Mas, tolong catat alamatnya", // Bro, help me note down the address ("Mas" is a form of address)
        )
        no("Tidak", "Jangan", "Belum", "Batal", "Salah", "Nanti saja", "Lupakan saja") // No / Don't / Not yet / Cancel / Wrong / Later / Forget it
        mixed(askId, "Iya, tapi jangan alamat kantor") // Yes, but don't note down the office address
        clean("Iya, alamat saya Zhangjiang 100")
        proposals("Apakah kamu ingin saya mencatatnya?", "Maukah saya catat?", "Saya bisa mencatat alamatmu.", "Sebaiknya alamat ini dicatat.", "Boleh saya catat?")
        notProposals("Saya sudah mencatat alamatmu.", "Alamat sudah tersimpan.") // I've already noted down your address / Address saved
    }

    /**
     * One group per language (language block): if the user affirms in that language and the assistant proposed in that language in the previous turn without a question mark, it must also be registered.
     * Recognizing a proposal can't rely on question marks alone; when adding a new language block, its phrasings must be added here too, otherwise the first assertion fails.
     */
    private val unpunctuatedNativeTurns: Map<String, Pair<List<String>, List<String>>> = mapOf(
        "zh-en" to (listOf("好的，我家住张江路100号", "Sure, it's Zhangjiang 100") to
            listOf("我建议把这个地址记下来", "I can remember it for you")),
        "zh-Hant" to (listOf("好的，我住在張江路100號", "沒錯") to
            listOf("我建議把這個地址記下來", "我可以幫你記住")),
        "ja" to (listOf("はい、住所は張江路100号です", "ええ") to
            listOf("住所を覚えておきましょう。", "覚えておくことはできます。")),
        "ko" to (listOf("네, 주소는 장강로 100호예요", "좋아요") to
            listOf("제가 기억해 둘게요.", "원하시면 기억해 드릴게요.")),
        "ru" to (listOf("Да, адрес — Чжанцзянлу 100", "Конечно") to
            listOf("Могу запомнить ваш адрес.", "Предлагаю сохранить адрес.")),
        "es" to (listOf("Sí, vivo en la calle Zhangjiang 100", "Claro") to
            listOf("Puedo recordar tu dirección.", "Te sugiero guardarla.")),
        "pt" to (listOf("Sim, moro na rua Zhangjiang 100", "Claro") to
            listOf("Posso guardar a tua morada.", "Sugiro guardar a morada.")),
        "tr" to (listOf("Evet, adresim Zhangjiang Caddesi 100", "Tamam") to
            listOf("Adresini kaydedeyim mi", "Hatırlayabilirim.")),
        "ar" to (listOf("نعم، عنواني هو تشانغجيانغ 100", "موافق") to // Yes, my address is 100 Zhangjiang Road / Agree
            listOf("هل أحفظ هذا العنوان", "يمكنني حفظ العنوان.", "أقترح أن أحفظ العنوان.")), // Should I save this address / I can save the address / I suggest saving the address
        "fa" to (listOf("بله، آدرسم چانگجیانگ ۱۰۰ است", "باشه") to // Yes, my address is 100 Zhangjiang Road / OK
            listOf("می‌توانم آدرس را ذخیره کنم.", "می‌توانم آدرس را به خاطر بسپارم.", "بهتره آدرس را یادت باشه.")), // I can save the address / I can remember the address / You'd better remember the address
        "vi" to (listOf("Vâng, địa chỉ của mình là Zhangjiang 100", "Đồng ý") to
            listOf("Mình lưu địa chỉ này nhé", "Mình có thể nhớ địa chỉ này.")),
        "id" to (listOf("Iya, alamat saya Zhangjiang 100", "Setuju") to
            listOf("Saya bisa mencatat alamat ini.", "Sebaiknya alamat ini dicatat.")),
    )

    @Test fun everyLanguageRegistersAnUnpunctuatedNativeProposal() {
        assertEquals(MemoryConfirmations.languages.toSet(), unpunctuatedNativeTurns.keys)
        for ((lang, turns) in unpunctuatedNativeTurns) {
            val (replies, proposals) = turns
            for (proposal in proposals) {
                assertFalse("$lang 的提议不该带问号: $proposal", proposal.any { it in "?？؟" })
                for (reply in replies) assertTrue("$lang: 「$reply」 ← 「$proposal」", registered(reply, proposal))
            }
        }
    }

    // Single-character confirmations (the Chinese "OK" character, Korean 예) are registered, but fewer than 2 characters can't be used as a quote — that's the existing quoting rule, not a recognition failure
    @Test fun oneLetterConfirmationsAreRecognisedButTooShortToQuote() {
        for (text in listOf("行", "예", "응")) assertTrue(text, MemoryConfirmations.confirms(text))
        assertFalse(UserUtterances().apply { addPreviousConfirmation("行", ask, "succeeded") }.containsMemoryQuote("行"))
    }

    // A negation in any language vetoes, regardless of which language the sentence is in
    @Test fun aNegationInAnyLanguageVetoes() {
        for (text in listOf("Yes, pero no lo guardes", "Sure, ama sonra", "Okay, nhưng để sau", "好的, tapi jangan", "はい、but not now", "네, no")) {
            assertTrue(text, MemoryConfirmations.negates(text))
            assertFalse(text, registered(text, ask))
        }
    }
}
