package ir.jarvis.assistant

object Persian {
    fun normalize(s: String): String = s
        .replace('ي', 'ی').replace('ك', 'ک').replace('\u200c', ' ')
        .replace("[\u064B-\u065F]".toRegex(), "")
        .replace("\\s+".toRegex(), " ").trim()

    /** برای تشخیص کلمه بیدارباش: آ و ا یکی حساب می‌شوند (هم‌طول با ورودی). */
    fun loose(s: String): String = normalize(s).replace('آ', 'ا').replace('أ', 'ا').replace('إ', 'ا')
}
