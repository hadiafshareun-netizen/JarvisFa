package ir.jarvis.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CommandEngine {

    /** اسم فارسی (بدون فاصله) -> کلمات انگلیسی داخل نام برنامه یا بسته */
    private val aliases = mapOf(
        "اینستاگرام" to listOf("instagram"), "اینستا" to listOf("instagram"),
        "تلگرام" to listOf("telegram"), "واتساپ" to listOf("whatsapp"), "واتساب" to listOf("whatsapp"),
        "کروم" to listOf("chrome"), "گوگل" to listOf("google"), "یوتیوب" to listOf("youtube"),
        "دوربین" to listOf("camera"), "تنظیمات" to listOf("settings"),
        "گالری" to listOf("gallery", "photos"), "عکس" to listOf("gallery", "photos"),
        "ماشینحساب" to listOf("calculator"), "ساعت" to listOf("clock"),
        "تقویم" to listOf("calendar"), "مخاطبین" to listOf("contacts"),
        "تماس" to listOf("dialer"), "شمارهگیر" to listOf("dialer"),
        "پیام" to listOf("messag", "mms"), "پیامک" to listOf("messag", "mms"),
        "نقشه" to listOf("maps"), "بازار" to listOf("bazaar"), "کافهبازار" to listOf("bazaar"),
        "ایتا" to listOf("eitaa"), "روبیکا" to listOf("rubika"), "سروش" to listOf("soroush"),
        "بله" to listOf("bale"), "اسنپ" to listOf("snapp"), "دیجیکالا" to listOf("digikala"),
        "ترموکس" to listOf("termux"), "ترمکس" to listOf("termux"), "گیتهاب" to listOf("github"),
        "فیلیمو" to listOf("filimo"), "نماوا" to listOf("namava"), "اسپاتیفای" to listOf("spotify"),
        "موزیک" to listOf("music"), "موسیقی" to listOf("music"), "فایل" to listOf("files", "filemanager"),
        "مرورگر" to listOf("browser", "chrome"), "توییتر" to listOf("twitter"), "ایکس" to listOf("twitter"),
        "فیسبوک" to listOf("facebook"), "اسکایپ" to listOf("skype"), "زوم" to listOf("zoom")
    )

    // ---------- اجرای فرمان‌های JSON که Gemini می‌دهد ----------
    fun perform(ctx: Context, r: AiBrain.Result): String {
        val rep = r.reply
        return when (r.action) {
            "ignore" -> ""
            "torch_on" -> { torch(ctx, true); rep.ifBlank { "چراغ روشن شد" } }
            "torch_off" -> { torch(ctx, false); rep.ifBlank { "چراغ خاموش شد" } }
            "music_play" -> MusicPlayer.play(ctx, r.query, r.queryEn)
            "music_pause" -> { MusicPlayer.pause(ctx); rep.ifBlank { "متوقف شد" } }
            "music_next" -> { MusicPlayer.next(ctx); rep.ifBlank { "آهنگ بعدی" } }
            "music_prev" -> { MusicPlayer.prev(ctx); rep.ifBlank { "آهنگ قبلی" } }
            "volume_up" -> { vol(ctx, AudioManager.ADJUST_RAISE); rep.ifBlank { "صدا بیشتر شد" } }
            "volume_down" -> { vol(ctx, AudioManager.ADJUST_LOWER); rep.ifBlank { "صدا کمتر شد" } }
            "open_app" -> {
                val a = openApp(ctx, r.query.ifBlank { r.queryEn })
                if (a.contains("پیدا نکردم") && r.queryEn.isNotBlank()) openApp(ctx, r.queryEn) else a
            }
            "read_screen" -> readScreen()
            "go_home" -> global(AccessibilityService.GLOBAL_ACTION_HOME, "رفتم صفحه اصلی")
            "go_back" -> global(AccessibilityService.GLOBAL_ACTION_BACK, "برگشتم")
            "battery" -> battery(ctx)
            "time" -> "ساعت ${SimpleDateFormat("H:mm", Locale.US).format(Date())} است"
            "date" -> persianDate()
            else -> rep.ifBlank { "متوجه نشدم، دوباره بگو" }
        }
    }

    // ---------- حالت آفلاین (کلمات کلیدی) ----------
    fun run(ctx: Context, raw: String): String {
        val c = Persian.normalize(raw)
        fun has(vararg w: String) = w.any { c.contains(it) }
        return when {
            has("باز کن", "بازکن", "باز کنید", "اجرا کن") -> openApp(ctx, c)
            has("چراغ", "فلاش") && has("روشن") -> { torch(ctx, true); "چراغ روشن شد" }
            has("چراغ", "فلاش") && has("خاموش") -> { torch(ctx, false); "چراغ خاموش شد" }
            has("صدا", "ولوم") && has("زیاد", "بلند", "بالا") -> { vol(ctx, AudioManager.ADJUST_RAISE); "صدا بیشتر شد" }
            has("صدا", "ولوم") && has("کم", "آهسته", "پایین") -> { vol(ctx, AudioManager.ADJUST_LOWER); "صدا کمتر شد" }
            has("باتری", "شارژ") -> battery(ctx)
            has("خانه") && has("برو", "برگرد") -> global(AccessibilityService.GLOBAL_ACTION_HOME, "رفتم صفحه اصلی")
            has("برگرد", "عقب") -> global(AccessibilityService.GLOBAL_ACTION_BACK, "برگشتم")
            has("بعدی") && has("آهنگ", "موسیقی") -> { MusicPlayer.next(ctx); "آهنگ بعدی" }
            has("قبلی") && has("آهنگ", "موسیقی") -> { MusicPlayer.prev(ctx); "آهنگ قبلی" }
            has("قطع", "توقف", "بایست", "پاز", "مکث") -> { MusicPlayer.pause(ctx); "متوقف شد" }
            has("ادامه") -> { MusicPlayer.resume(ctx); "ادامه می‌دهم" }
            has("پخش", "آهنگ", "موسیقی") -> MusicPlayer.play(ctx, musicQuery(c), "")
            has("صفحه") && has("بخون", "بخوان", "بخوانی") -> readScreen()
            has("تاریخ", "چندمه") -> persianDate()
            has("ساعت") -> "ساعت ${SimpleDateFormat("H:mm", Locale.US).format(Date())} است"
            else -> "متوجه نشدم، دوباره بگو"
        }
    }

    private fun musicQuery(c: String): String {
        val stop = setOf("پخش", "کن", "کنید", "آهنگ", "موسیقی", "موزیک", "رو", "را", "از", "لطفا", "یه", "یک",
            "برام", "برای", "من", "مرد", "اهنی", "آهنی", "جارویس")
        return c.split(" ").filter { it.isNotBlank() && it !in stop }.joinToString(" ")
    }

    private fun torch(ctx: Context, on: Boolean) {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return
        cm.setTorchMode(id, on)
    }

    private fun vol(ctx: Context, dir: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        repeat(3) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI) }
    }

    private fun battery(ctx: Context): String {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return "باتری ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} درصد است"
    }

    private fun global(action: Int, ok: String): String {
        val s = ScreenReaderService.instance ?: return "سرویس خواندن صفحه فعال نیست"
        s.performGlobalAction(action); return ok
    }

    private fun readScreen(): String {
        val svc = ScreenReaderService.instance ?: return "سرویس خواندن صفحه فعال نیست"
        val t = svc.readScreen()
        return if (t.isBlank()) "متنی روی صفحه پیدا نکردم" else t.take(1500)
    }

    private fun persianDate(): String = try {
        val f = android.icu.text.SimpleDateFormat("EEEE d MMMM y", android.icu.util.ULocale("fa_IR@calendar=persian"))
        "امروز " + f.format(Date())
    } catch (e: Throwable) { SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date()) }

    private fun norm(s: String) = Persian.normalize(s).lowercase(Locale.ROOT).replace(" ", "")

    private fun dist(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length)
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        return d[a.length][b.length]
    }

    private fun openApp(ctx: Context, c: String): String {
        val stop = setOf("باز", "کن", "کنید", "بازکن", "رو", "را", "برنامه", "اپ", "اپلیکیشن",
            "نرم", "افزار", "اجرا", "لطفا", "جارویس", "مرد", "اهنی", "آهنی")
        val q = Persian.normalize(c).split(" ").filter { it.isNotBlank() && it !in stop }.joinToString("")
        if (q.length < 2) return "کدام برنامه؟"
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val keys = aliases.filterKeys { q.contains(it) || it.contains(q) }.values.flatten() + q.lowercase(Locale.ROOT)

        var best = apps.filter { a ->
            val label = norm(a.loadLabel(pm).toString())
            val pkg = a.activityInfo.packageName.lowercase(Locale.ROOT)
            keys.any { k -> label.contains(k) || pkg.contains(k) }
        }.minByOrNull { norm(it.loadLabel(pm).toString()).length }

        if (best == null && q.length >= 4) {
            best = apps.filter { dist(norm(it.loadLabel(pm).toString()), q) <= 2 }
                .minByOrNull { dist(norm(it.loadLabel(pm).toString()), q) }
        }
        if (best == null) return "برنامه $q را پیدا نکردم"
        val label = best.loadLabel(pm).toString()
        val i = pm.getLaunchIntentForPackage(best.activityInfo.packageName) ?: return "نشد $label را باز کنم"
        return try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "$label باز شد" }
        catch (e: Exception) { "اجازه نمایش روی برنامه‌ها را بده" }
    }
}
