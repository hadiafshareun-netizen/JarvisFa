package ir.jarvis.assistant

import java.util.Calendar

object Fa {
    private val ones = listOf("صفر", "یک", "دو", "سه", "چهار", "پنج", "شش", "هفت", "هشت", "نه", "ده", "یازده",
        "دوازده", "سیزده", "چهارده", "پانزده", "شانزده", "هفده", "هجده", "نوزده")
    private val tens = listOf("", "", "بیست", "سی", "چهل", "پنجاه", "شصت", "هفتاد", "هشتاد", "نود")
    private val hund = listOf("", "صد", "دویست", "سیصد", "چهارصد", "پانصد", "ششصد", "هفتصد", "هشتصد", "نهصد")

    fun digitsToAscii(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) sb.append(when (ch) {
            in '۰'..'۹' -> '0' + (ch - '۰')
            in '٠'..'٩' -> '0' + (ch - '٠')
            else -> ch
        })
        return sb.toString()
    }

    /** نسخه یکدست برای مقایسه: آ=ا، ارقام لاتین، حروف کوچک. */
    fun norm(s: String): String = digitsToAscii(Persian.loose(s)).lowercase()

    fun words(n: Long): String = when {
        n < 0 -> "منفی " + words(-n)
        n < 20 -> ones[n.toInt()]
        n < 100 -> {
            val o = (n % 10).toInt()
            if (o == 0) tens[(n / 10).toInt()] else tens[(n / 10).toInt()] + " و " + ones[o]
        }
        n < 1000 -> {
            val r = n % 100
            hund[(n / 100).toInt()] + (if (r == 0L) "" else " و " + words(r))
        }
        n < 1_000_000 -> {
            val th = n / 1000; val r = n % 1000
            val head = if (th == 1L) "هزار" else words(th) + " هزار"
            head + (if (r == 0L) "" else " و " + words(r))
        }
        n < 1_000_000_000L -> {
            val m = n / 1_000_000; val r = n % 1_000_000
            words(m) + " میلیون" + (if (r == 0L) "" else " و " + words(r))
        }
        n < 1_000_000_000_000L -> {
            val b = n / 1_000_000_000; val r = n % 1_000_000_000
            words(b) + " میلیارد" + (if (r == 0L) "" else " و " + words(r))
        }
        else -> n.toString().map { ones[it - '0'] }.joinToString(" ")
    }

    private fun speakNum(d: String): String =
        if (d.length <= 12) words(d.toLong()) else d.map { ones[it - '0'] }.joinToString(" ")

    /** همه اعداد را به حروف فارسی تبدیل می‌کند تا موتور گفتار درست بخواند. */
    fun speakable(text: String): String {
        var s = digitsToAscii(text)
            .replace(Regex("https?://\\S+"), " ")
            .replace(Regex("[*#_`~|<>\\[\\]{}]"), " ")
            .replace(Regex("[\\p{So}\\p{Cs}]"), " ")
            .replace("%", " درصد ")
        s = Regex("(\\d+)\\.(\\d+)").replace(s) { m -> speakNum(m.groupValues[1]) + " ممیز " + speakNum(m.groupValues[2]) }
        s = Regex("\\d+").replace(s) { m -> speakNum(m.value) }
        return s
    }

    fun timeSpeech(h24: Int, m: Int): String = timeWords(h24, m) + " است"

    fun timeWords(h24: Int, m: Int): String {
        val h12 = ((h24 + 11) % 12) + 1
        val period = when (h24) {
            in 5..11 -> "صبح"
            12 -> "ظهر"
            in 13..16 -> "بعد از ظهر"
            in 17..19 -> "عصر"
            else -> "شب"
        }
        val minPart = when (m) {
            0 -> ""
            15 -> " و ربع"
            30 -> " و نیم"
            else -> " و " + words(m.toLong()) + " دقیقه"
        }
        return "ساعت " + words(h12.toLong()) + minPart + " " + period
    }

    fun nowSpeech(): String {
        val c = Calendar.getInstance()
        return timeSpeech(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }

    private val months = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
    private val days = listOf("یکشنبه", "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه", "شنبه")

    fun dateSpeech(): String = try {
        val cal = android.icu.util.Calendar.getInstance(android.icu.util.ULocale("fa_IR@calendar=persian"))
        val y = cal.get(android.icu.util.Calendar.YEAR)
        val mo = cal.get(android.icu.util.Calendar.MONTH)
        val d = cal.get(android.icu.util.Calendar.DAY_OF_MONTH)
        val wd = cal.get(android.icu.util.Calendar.DAY_OF_WEEK)
        "امروز " + days[wd - 1] + " " + words(d.toLong()) + " " + months[mo] + " " + words(y.toLong()) + " است"
    } catch (e: Throwable) {
        val c = Calendar.getInstance()
        "امروز " + words(c.get(Calendar.DAY_OF_MONTH).toLong()) + " ام ماه " + words((c.get(Calendar.MONTH) + 1).toLong()) + " میلادی است"
    }

    fun dist(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length)
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        return d[a.length][b.length]
    }
}
