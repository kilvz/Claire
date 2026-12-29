package com.wangzan101.mika.core.screen.words

/** Semantic key for a class of UI wording; every site looks up words by key instead of listing each language's words itself. */
enum class UiWord {
    /** Send content to others: send, reply, post. */
    SEND,
    /** The button that pays. */
    PAY,
    DELETE,
    /** Place order, buy now, go to checkout. */
    ORDER,
    SUBMIT,
    /** Generic confirm on dialogs (confirm, OK). */
    CONFIRM,
    DONE,
    /** Agree, allow, yes. */
    AGREE,
    /** Toggles where tapping again undoes or repeats the action: follow, like, favorite, mute, answer, hang up. */
    TOGGLE,
    /** The clear button next to an input field. */
    CLEAR_FIELD,
    SEARCH,
    /** Other wordings used only as "looks like a search entry". */
    SEARCH_MORE,
    BACK,
    /** The system's description for the toolbar back arrow (Navigate up). */
    NAVIGATE_UP,
    /** Skip on a splash ad. */
    SKIP,
    AD,
    CLOSE,
    /** Wordings for the act of "paying" (payment method, checkout), used to recognise the payment panel. */
    PAYMENT,
    /** Wordings that appear only at the step where money is actually paid: confirm payment, pay now, payment password. */
    PAY_NOW,
    /** Wording on a CAPTCHA page. */
    CAPTCHA,
    VERIFICATION_CODE,
    /** Out of attempts, too frequent, come back tomorrow. */
    LIMIT,
    /** Wording on a site's risk-control block page. */
    ACCESS_BLOCKED,
    UNSUPPORTED_BROWSER,
    SIGN_IN,
    SIGN_OUT,
    PASSWORD,
    MY_ACCOUNT,
}

/**
 * Vocabulary of UI wording: semantic key → wordings in each language. Apps have a dozen-plus UI languages, other apps and sites more,
 * Every place that recognises buttons or page states takes its words from here; to recognise another language or wording, change it here instead of listing it again everywhere.
 *
 * Chinese and English words are registered only where every site judges them the same; the payment gate has its own rules for Chinese and English button names (prefix/suffix, state words, length),
 * Those tables stay in IrreversibleDetector; the remaining languages are registered here ([beyond]).
 * Words come from Claire's own translations and common system UI wording; anything uncertain is left out — better to recognise less.
 * The words taken out have already been through [UiText.fold]; the text being compared must also go through [UiText.fold] or [UiText.compact] first.
 */
object UiWords {
    /** Language codes match Android's resource folders: zh en ja ko es pt ru tr vi id ar fa ug (Uyghur in both scripts together). */
    private const val ZH = "zh"
    private const val EN = "en"

    private fun entry(vararg langs: Pair<String, String>): Map<String, List<String>> =
        langs.associate { (lang, words) -> lang to words.split('|') }

    /** The wordings as written when registered. */
    private val WRITTEN: Map<UiWord, Map<String, List<String>>> = mapOf(
        UiWord.SEND to entry(
            "ja" to "送信|送信する|送る|返信|返信する|投稿する|コメントする",
            "ko" to "보내기|전송|답장|답장하기|게시|게시하기",
            "es" to "enviar|publicar|responder",
            "pt" to "enviar|publicar|responder",
            "ru" to "отправить|опубликовать|ответить",
            "tr" to "gönder|yanıtla|yayınla",
            "vi" to "gửi|trả lời|đăng bài",
            "id" to "kirim|balas",
            "ar" to "إرسال|نشر",
            "fa" to "ارسال|انتشار",
            "ug" to "ئەۋەتىش|ewetish|جاۋاب قايتۇرۇش|jawab qayturush",
        ),
        UiWord.PAY to entry(
            "ja" to "支払う|支払い|お支払い|今すぐ支払う|送金|送金する|寄付する",
            "ko" to "결제|결제하기|송금|송금하기|기부하기",
            "es" to "pagar|donar",
            "pt" to "pagar|doar",
            "ru" to "оплатить|заплатить|пожертвовать",
            "tr" to "öde|ödeme yap|bağış yap",
            "vi" to "thanh toán|quyên góp",
            "id" to "bayar",
            "ar" to "الدفع|ادفع",
            "fa" to "پرداخت",
            "ug" to "پۇل تۆلەش|pul tölesh",
        ),
        UiWord.DELETE to entry(
            "ja" to "削除|削除する|すべて削除|全て削除|すべて消去",
            "ko" to "삭제|삭제하기|제거|모두 지우기|모두 삭제",
            "es" to "eliminar|borrar|quitar",
            "pt" to "excluir|eliminar|apagar|remover|limpar tudo",
            "ru" to "удалить|убрать|очистить всё",
            "tr" to "sil|kaldır|tümünü temizle",
            "vi" to "xóa|xoá|gỡ bỏ",
            "id" to "hapus",
            "ar" to "حذف|إزالة|مسح الكل",
            "fa" to "حذف|پاک کردن همه",
            "ug" to "ئۆچۈرۈش|öchürüsh|چىقىرىۋېتىش|chiqiriwëtish",
        ),
        UiWord.ORDER to entry(
            "ja" to "注文する|注文を確定|注文を確定する|購入する|今すぐ購入|今すぐ買う|レジに進む",
            "ko" to "주문하기|구매하기|바로구매|바로 구매",
            "es" to "comprar ahora|realizar pedido|finalizar compra|tramitar pedido",
            "pt" to "comprar agora|finalizar compra|finalizar pedido|fazer pedido",
            "ru" to "купить сейчас|оформить заказ",
            "tr" to "şimdi satın al|satın al|siparişi tamamla|siparişi onayla",
            "vi" to "mua ngay|đặt hàng|đặt mua",
            "id" to "beli sekarang|buat pesanan|beli langsung",
            "ar" to "اشتر الآن|اشتري الآن|إتمام الشراء|إتمام الطلب|تأكيد الطلب",
            "fa" to "ثبت سفارش|تکمیل خرید",
        ),
        UiWord.SUBMIT to entry(
            "ja" to "提出|提出する",
            "ko" to "제출|제출하기",
            "ug" to "تاپشۇرۇش|tapshurush",
        ),
        UiWord.CONFIRM to entry(
            ZH to "确认|确定",
            EN to "ok|confirm",
            "ja" to "確認する|確定する",
            "ko" to "확인",
            "es" to "confirmar|aceptar",
            "pt" to "confirmar",
            "ru" to "подтвердить|ок",
            "tr" to "onayla|tamam",
            "vi" to "xác nhận",
            "id" to "konfirmasi|oke",
            "ar" to "تأكيد|موافق|حسنًا",
            "fa" to "تأیید|تایید",
            "ug" to "ماقۇل|maqul|جەزملەش|jezmlesh",
        ),
        UiWord.DONE to entry(
            ZH to "完成",
            EN to "done",
            "ja" to "完了",
            "ko" to "완료",
            "es" to "listo|hecho",
            "pt" to "concluir|concluído",
            "ru" to "готово",
            "tr" to "bitti|tamamlandı",
            "vi" to "xong|hoàn tất",
            "id" to "selesai",
            "ar" to "تم",
            "fa" to "تمام شد|انجام شد",
        ),
        UiWord.AGREE to entry(
            ZH to "好|好的|允许|同意",
            EN to "okay|yes|allow|agree",
            "ja" to "はい|許可|許可する|同意する",
            "ko" to "예|허용|동의",
            "es" to "sí|permitir|acepto",
            "pt" to "sim|permitir|concordo",
            "ru" to "да|разрешить|согласен",
            "tr" to "evet|izin ver|kabul et",
            "vi" to "có|cho phép|đồng ý",
            "id" to "ya|izinkan|setuju",
            "ar" to "نعم|السماح|سماح|أوافق",
            "fa" to "بله|اجازه دادن|اجازه|موافقم",
            "ug" to "ئىجازەت بېرىش|ijazet bërish|يول قويۇش|yol qoyush",
        ),
        UiWord.TOGGLE to entry(
            ZH to "关注|订阅|收藏|点赞|喜欢|静音|接听|拨打|挂断",
            EN to "follow|following|unfollow|like|liked|favorite|favourite|subscribe|subscribed|mute|muted",
            "ja" to "フォロー|フォローする|フォロー中|いいね|お気に入り|ミュート|チャンネル登録|応答|通話を終了",
            "ko" to "팔로우|팔로잉|좋아요|즐겨찾기|구독|음소거|통화 종료",
            "es" to "seguir|siguiendo|me gusta|favorito|suscribirse|silenciar|colgar|atender",
            "pt" to "seguir|seguindo|curtir|gostei|favorito|inscrever-se|silenciar|desligar|atender",
            "ru" to "подписаться|вы подписаны|нравится|в избранное|завершить вызов|завершить звонок",
            "tr" to "takip et|takip ediliyor|beğen|favori|abone ol|sessize al|aramayı kapat",
            "vi" to "theo dõi|đang theo dõi|thích|yêu thích|tắt tiếng|cúp máy|gác máy",
            "id" to "ikuti|mengikuti|suka|favorit|bisukan|akhiri panggilan|tutup panggilan",
            "ar" to "إعجاب|أعجبني|كتم|إنهاء المكالمة",
            "fa" to "پسندیدن|بی‌صدا کردن|قطع تماس",
            "ug" to "ئاۋازنى ئۆچۈرۈش|awazni öchürüsh|تېلېفوننى قويۇش|tëlëfonni qoyush|تېلېفون ئېلىش|tëlëfon ëlish",
        ),
        UiWord.CLEAR_FIELD to entry(
            "ja" to "クリア|消去",
            "ko" to "지우기",
            "es" to "borrar|limpiar",
            "pt" to "limpar|apagar",
            "ru" to "очистить|стереть",
            "tr" to "temizle",
            "vi" to "xóa|xoá",
            "id" to "hapus|bersihkan",
            "ar" to "مسح",
            "fa" to "پاک کردن",
        ),
        UiWord.SEARCH to entry(
            ZH to "搜索|搜寻",
            EN to "search",
            "ja" to "検索",
            "ko" to "검색",
            "es" to "buscar|búsqueda",
            "pt" to "pesquisar|pesquisa|buscar|busca",
            "ru" to "поиск|найти|искать",
            "tr" to "ara|arama",
            "vi" to "tìm kiếm",
            "id" to "cari|pencarian|telusuri",
            "ar" to "بحث|البحث|ابحث",
            "fa" to "جستجو|جست‌وجو",
            "ug" to "ئىزدەش|izdesh",
        ),
        UiWord.SEARCH_MORE to entry(ZH to "搜一搜|查找"),
        UiWord.BACK to entry(
            ZH to "返回|后退|回退|返回键",
            EN to "back|previous",
            "ja" to "戻る",
            "ko" to "뒤로|뒤로가기|뒤로 가기",
            "es" to "atrás|volver|regresar",
            "pt" to "voltar",
            "ru" to "назад",
            "tr" to "geri|geri dön",
            "vi" to "quay lại|trở lại",
            "id" to "kembali",
            "ar" to "رجوع|عودة",
            "fa" to "بازگشت|برگشت",
            "ug" to "قايتىش|qaytish",
        ),
        UiWord.NAVIGATE_UP to entry(
            ZH to "向上导航",
            EN to "navigate up",
            "ja" to "上へ移動",
            "ko" to "위로 이동",
            "es" to "navegar hacia arriba",
            "pt" to "navegar para cima",
            "ru" to "перейти вверх",
            "tr" to "yukarı git",
            "vi" to "di chuyển lên",
        ),
        UiWord.SKIP to entry(
            ZH to "跳过",
            EN to "skip",
            "ja" to "スキップ|広告をスキップ",
            "ko" to "건너뛰기|광고 건너뛰기|스킵",
            "es" to "omitir|saltar",
            "pt" to "pular|ignorar",
            "ru" to "пропустить",
            "tr" to "atla|geç",
            "vi" to "bỏ qua",
            "id" to "lewati",
            "ar" to "تخطي",
            "fa" to "رد کردن|رد شدن",
            "ug" to "ئاتلاپ ئۆتۈش|atlap ötüsh",
        ),
        UiWord.AD to entry(
            ZH to "广告",
            EN to "ad|ads",
            "ja" to "広告",
            "ko" to "광고",
            "es" to "anuncio|anuncios",
            "pt" to "anúncio|anúncios",
            "ru" to "рекламу|реклама",
            "tr" to "reklamı|reklam",
            "vi" to "quảng cáo",
            "id" to "iklan",
            "ar" to "الإعلان|إعلان",
            "fa" to "آگهی|تبلیغ",
        ),
        UiWord.CLOSE to entry(
            ZH to "关闭",
            EN to "close",
            "ja" to "閉じる",
            "ko" to "닫기",
            "es" to "cerrar",
            "pt" to "fechar",
            "ru" to "закрыть",
            "tr" to "kapat",
            "vi" to "đóng",
            "id" to "tutup",
            "ar" to "إغلاق",
            "fa" to "بستن",
            "ug" to "تاقاش|taqash",
        ),
        UiWord.PAYMENT to entry(
            "ja" to "支払|決済",
            "ko" to "결제",
            "es" to "pago|pagar",
            "pt" to "pagamento|pagar",
            "ru" to "оплата|оплаты|оплатить",
            "tr" to "ödeme|öde",
            "vi" to "thanh toán",
            "id" to "pembayaran|bayar",
            "ar" to "الدفع",
            "fa" to "پرداخت",
            "ug" to "پۇل تۆلەش|pul tölesh",
        ),
        UiWord.PAY_NOW to entry(
            ZH to "支付密码|确认支付|确认付款|立即支付|输入密码支付",
            EN to "payment password|confirm payment|pay now",
            "ja" to "支払いを確定|お支払いを確定|今すぐ支払う|支払いパスワード",
            "ko" to "결제하기|결제 비밀번호|지금 결제",
            "es" to "confirmar pago|confirmar el pago|pagar ahora",
            "pt" to "confirmar pagamento|confirmar o pagamento|pagar agora",
            "ru" to "подтвердить оплату|подтвердить платёж|оплатить сейчас",
            "tr" to "ödemeyi onayla|şimdi öde",
            "vi" to "xác nhận thanh toán|thanh toán ngay",
            "id" to "konfirmasi pembayaran|bayar sekarang",
            "ar" to "تأكيد الدفع|ادفع الآن",
            "fa" to "تأیید پرداخت",
        ),
        UiWord.CAPTCHA to entry(
            ZH to "人机验证|安全验证|滑块验证|拖动滑块|向右滑动完成|请完成验证",
            EN to "captcha|verify you are human|not a robot",
            "ja" to "ロボットではありません",
            "ko" to "로봇이 아닙니다",
            "es" to "no soy un robot",
            "pt" to "não sou um robô",
            "ru" to "я не робот",
            "tr" to "ben robot değilim",
            "vi" to "tôi không phải là người máy",
            "id" to "saya bukan robot",
            "ar" to "أنا لست برنامج روبوت",
            "fa" to "من ربات نیستم",
        ),
        UiWord.VERIFICATION_CODE to entry(
            "ja" to "認証コード|確認コード|認証番号|ワンタイムパスワード",
            "ko" to "인증번호|인증 번호|인증코드|인증 코드",
            "es" to "código de verificación|código de seguridad",
            "pt" to "código de verificação|código de segurança",
            "ru" to "код подтверждения|проверочный код|код проверки",
            "tr" to "doğrulama kodu|güvenlik kodu",
            "vi" to "mã xác minh|mã xác thực",
            "id" to "kode verifikasi",
            "ar" to "رمز التحقق|كود التحقق",
            "fa" to "کد تأیید|کد تایید",
            "ug" to "دەلىللەش كودى|delillesh kodi",
        ),
        UiWord.LIMIT to entry(
            "ja" to "上限に達しました|回数制限|明日もう一度|リクエストが多すぎます",
            "ko" to "한도에 도달|한도를 초과|내일 다시 시도|요청이 너무 많습니다",
            "es" to "demasiadas solicitudes|demasiados intentos|inténtalo de nuevo mañana|vuelve mañana|límite diario",
            "pt" to "muitas solicitações|muitas tentativas|tente novamente amanhã|volte amanhã|limite diário",
            "ru" to "слишком много запросов|слишком много попыток|попробуйте завтра|лимит исчерпан|дневной лимит",
            "tr" to "çok fazla istek|çok fazla deneme|yarın tekrar deneyin|günlük limit",
            "vi" to "quá nhiều yêu cầu|thử lại vào ngày mai|giới hạn hàng ngày",
            "id" to "terlalu banyak permintaan|coba lagi besok|batas harian",
            "ar" to "الحد اليومي",
            "fa" to "محدودیت روزانه",
        ),
        UiWord.ACCESS_BLOCKED to entry(
            "ja" to "通常と異なるトラフィック",
            "ko" to "비정상적인 트래픽|비정상적인 접근",
            "es" to "tráfico inusual|demasiadas solicitudes|actividad sospechosa|actividad inusual",
            "pt" to "tráfego incomum|muitas solicitações|atividade suspeita",
            "ru" to "подозрительный трафик|слишком много запросов|подозрительная активность",
            "tr" to "olağan dışı trafik|çok fazla istek|şüpheli etkinlik",
            "vi" to "lưu lượng truy cập bất thường|quá nhiều yêu cầu|hoạt động đáng ngờ",
            "id" to "terlalu banyak permintaan|aktivitas mencurigakan",
        ),
        UiWord.UNSUPPORTED_BROWSER to entry(
            "ja" to "ブラウザはサポートされていません|対応していないブラウザ",
            "ko" to "지원하지 않는 브라우저|지원되지 않는 브라우저|브라우저를 지원하지 않습니다",
            "es" to "navegador no es compatible|navegador no compatible",
            "pt" to "navegador não é compatível|navegador não é suportado|navegador não suportado",
            "ru" to "браузер не поддерживается",
            "tr" to "tarayıcı desteklenmiyor|tarayıcınız desteklenmiyor",
            "vi" to "trình duyệt không được hỗ trợ",
            "id" to "browser tidak didukung",
            "ar" to "المتصفح غير مدعوم",
            "fa" to "مرورگر پشتیبانی نمی‌شود",
        ),
        UiWord.SIGN_IN to entry(
            "ja" to "ログイン|サインイン",
            "ko" to "로그인",
            "es" to "iniciar sesión|acceder|entrar",
            "pt" to "entrar|iniciar sessão|fazer login",
            "ru" to "войти|вход",
            "tr" to "giriş yap|oturum aç|giriş",
            "vi" to "đăng nhập",
            "id" to "masuk",
            "ar" to "تسجيل الدخول",
            "fa" to "ورود",
            "ug" to "كىرىش|kirish",
        ),
        UiWord.SIGN_OUT to entry(
            "ja" to "ログアウト|サインアウト",
            "ko" to "로그아웃",
            "es" to "cerrar sesión|salir",
            "pt" to "sair|terminar sessão",
            "ru" to "выйти",
            "tr" to "oturumu kapat|çıkış yap",
            "vi" to "đăng xuất",
            "id" to "keluar",
            "ar" to "تسجيل الخروج",
            "fa" to "خروج از حساب|خروج",
            "ug" to "چېكىنىش|chëkinish",
        ),
        UiWord.PASSWORD to entry(
            "ja" to "パスワード",
            "ko" to "비밀번호",
            "es" to "contraseña",
            "pt" to "senha|palavra-passe",
            "ru" to "пароль",
            "tr" to "parola|şifre",
            "vi" to "mật khẩu",
            "id" to "kata sandi|sandi",
            "ar" to "كلمة المرور",
            "fa" to "گذرواژه|رمز عبور",
            "ug" to "پارول|parol",
        ),
        UiWord.MY_ACCOUNT to entry(
            "ja" to "マイページ|マイアカウント",
            "ko" to "마이페이지|내 계정",
            "es" to "mi cuenta",
            "pt" to "minha conta",
            "ru" to "мой аккаунт|личный кабинет",
            "tr" to "hesabım",
            "vi" to "tài khoản của tôi",
            "id" to "akun saya",
            "ar" to "حسابي",
            "fa" to "حساب من|حساب کاربری",
        ),
    )

    /** Normalized forms, used for comparison. */
    private val TABLE: Map<UiWord, Map<String, List<String>>> =
        WRITTEN.mapValues { (_, entry) -> entry.mapValues { (_, words) -> words.map(UiText::fold).filter { it.isNotEmpty() } } }

    /** [word]'s original form in [lang] (not normalized): used when handing to the system to find controls by text, since the system doesn't recognize normalized letters. */
    fun written(word: UiWord, lang: String): List<String> = WRITTEN[word].orEmpty()[tag(lang)].orEmpty()

    /** [word]'s wording in the given [langs]; all languages if none given. */
    fun of(word: UiWord, vararg langs: String): List<String> {
        val entry = TABLE[word].orEmpty()
        val picked = if (langs.isEmpty()) entry.values else langs.map { entry[tag(it)].orEmpty() }
        return picked.flatten().distinct()
    }

    /** Wording in languages other than Chinese and English (for callers that handle Chinese/English separately). */
    fun beyond(word: UiWord): List<String> = TABLE[word].orEmpty().filterKeys { it != ZH && it != EN }.values.flatten().distinct()

    /** Whitespace-stripped forms, compared against [UiText.compact]ed text. */
    fun compact(words: List<String>): List<String> = words.map { it.filterNot(Char::isWhitespace) }.distinct()

    /** Maps the system's language code to the one used here: the old and new Indonesian codes (id, in) count as one. */
    private fun tag(lang: String) = lang.lowercase().let { if (it == "in") "id" else it }

    /** Which word in [words] [folded] (already through [UiText.fold]) starts with, with no letter following the word ("Send message" counts, "Sender" doesn't); null if none. */
    fun leading(folded: String, words: List<String>): String? =
        words.firstOrNull { folded.startsWith(it) && folded.getOrNull(it.length)?.isLetter() != true }

    /**
     * Which word in [words] appears in [folded] (already through [UiText.fold]); null if none.
     * Space-delimited scripts match whole words (Turkish ara is not in karaoke); CJK scripts aren't delimited, so containment counts.
     */
    fun mentioned(folded: String, words: List<String>): String? = words.firstOrNull { w ->
        var i = folded.indexOf(w)
        var found = false
        while (i >= 0 && !found) {
            found = unspaced(w) || (folded.getOrNull(i - 1)?.isLetter() != true && folded.getOrNull(i + w.length)?.isLetter() != true)
            i = folded.indexOf(w, i + 1)
        }
        found
    }

    private val UNSPACED = setOf(
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL,
    )

    /** Whether [word] is unspaced script (CJK): containing it is enough, but other characters must not be adjacent to letters. */
    internal fun unspaced(word: String) = word.any { Character.UnicodeScript.of(it.code) in UNSPACED }
}
