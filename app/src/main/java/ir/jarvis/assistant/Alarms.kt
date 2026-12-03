package ir.jarvis.assistant

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** آلارم‌ها از طریق برنامه ساعت گوشی تنظیم می‌شوند و فهرستشان برای «یادآوری‌ها» اینجا نگه داشته می‌شود. */
object Alarms {
    data class Reminder(val hour: Int, val minute: Int, val label: String, val createdAt: Long)

    val list = MutableStateFlow<List<Reminder>>(emptyList())

    fun load(ctx: Context) {
        try {
            val a = JSONArray(AppPrefs.str(ctx, "reminders").ifBlank { "[]" })
            list.value = (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Reminder(o.getInt("h"), o.getInt("m"), o.optString("l"), o.optLong("t"))
            }
        } catch (e: Exception) { list.value = emptyList() }
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        list.value.forEach { r -> a.put(JSONObject().put("h", r.hour).put("m", r.minute).put("l", r.label).put("t", r.createdAt)) }
        AppPrefs.setStr(ctx, "reminders", a.toString())
    }

    fun add(ctx: Context, r: Reminder) {
        if (list.value.isEmpty()) load(ctx)
        list.value = list.value + r
        save(ctx)
    }

    fun remove(ctx: Context, r: Reminder) {
        list.value = list.value.filter { it != r }
        save(ctx)
    }

    fun set(ctx: Context, h: Int, m: Int, label: String): Boolean = try {
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h)
            .putExtra(AlarmClock.EXTRA_MINUTES, m)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    } catch (e: Exception) { false }

    // ---------- فهمیدن ساعت از گفتار فارسی ----------
    private val ones = mapOf(
        "صفر" to 0, "یک" to 1, "دو" to 2, "سه" to 3, "چهار" to 4, "پنج" to 5, "شش" to 6, "شیش" to 6, "هفت" to 7,
        "هشت" to 8, "نه" to 9, "ده" to 10, "یازده" to 11, "دوازده" to 12, "سیزده" to 13, "چهارده" to 14,
        "پانزده" to 15, "شانزده" to 16, "هفده" to 17, "هجده" to 18, "نوزده" to 19
    )
    private val tens = mapOf("بیست" to 20, "سی" to 30, "چهل" to 40, "پنجاه" to 50)

    private fun num(t: String): Int? = t.toIntOrNull() ?: ones[t] ?: tens[t]

    /** عدد را از جایگاه i می‌خواند. خروجی: (مقدار، تعداد کلمه‌های مصرف‌شده) */
    private fun parseNum(tk: List<String>, i: Int): Pair<Int, Int>? {
        val a = tk.getOrNull(i) ?: return null
        val v = num(a) ?: return null
        if (tens.containsKey(a) && tk.getOrNull(i + 1) == "و") {
            val b = tk.getOrNull(i + 2)?.let { ones[it] }
            if (b != null && b in 1..9) return (v + b) to 3
        }
        return v to 1
    }

    /** c باید با Fa.norm یکدست شده باشد. خروجی: (ساعت ۰ تا ۲۳، دقیقه) */
    fun parseTime(c: String): Pair<Int, Int>? {
        val tk = c.split(" ").filter { it.isNotBlank() }
        var h: Int
        var m = 0
        val clock = Regex("(\\d{1,2})[:.](\\d{2})").find(c)
        if (clock != null) {
            h = clock.groupValues[1].toInt(); m = clock.groupValues[2].toInt()
        } else {
            val start = tk.indexOf("ساعت").let { if (it >= 0) it + 1 else 0 }
            if (tk.getOrNull(start) == "ربع" && tk.getOrNull(start + 1) == "به") {
                val x = parseNum(tk, start + 2)?.first ?: return null
                h = (x + 23) % 24; m = 45
            } else {
                val hp = parseNum(tk, start) ?: return null
                h = hp.first
                var i = start + hp.second
                if (tk.getOrNull(i) == "و") i++
                when {
                    tk.getOrNull(i) == "نیم" -> m = 30
                    tk.getOrNull(i) == "ربع" -> m = 15
                    else -> parseNum(tk, i)?.let { m = it.first }
                }
            }
        }
        if (h !in 0..24 || m !in 0..59) return null
        if (h == 24) h = 0

        val joined = " " + tk.joinToString(" ") + " "
        val pm = joined.contains(" عصر ") || joined.contains(" بعد از ظهر ") || joined.contains(" بعدازظهر ")
        val noon = !pm && joined.contains(" ظهر ")
        val night = joined.contains(" شب ")
        val am = joined.contains(" صبح ") || joined.contains(" بامداد ")
        val h24 = when {
            h >= 13 -> h
            pm -> if (h < 12) h + 12 else h
            am -> if (h == 12) 0 else h
            noon -> if (h == 12) 12 else if (h < 6) h + 12 else h
            night -> when { h == 12 -> 0; h >= 6 -> h + 12; else -> h }
            else -> {
                // مبهم: نزدیک‌ترین زمان آینده
                val now = Calendar.getInstance()
                val cur = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
                val a = (h % 12) * 60 + m
                val b = ((h % 12) + 12) * 60 + m
                val da = (a - cur + 1440) % 1440
                val db = (b - cur + 1440) % 1440
                if (da <= db) h % 12 else (h % 12) + 12
            }
        }
        return h24 to m
    }
}
