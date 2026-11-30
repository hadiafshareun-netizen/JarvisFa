package ir.jarvis.assistant

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.media.AudioManager
import android.net.Uri
import android.provider.MediaStore
import android.view.KeyEvent
import java.net.URLEncoder
import java.util.Locale

object Apps {
    val aliases = mapOf(
        "اینستاگرام" to listOf("instagram"), "اینستا" to listOf("instagram"),
        "تلگرام" to listOf("telegram"), "واتساپ" to listOf("whatsapp"), "واتساب" to listOf("whatsapp"),
        "کروم" to listOf("chrome"), "گوگل" to listOf("google"), "یوتیوب" to listOf("youtube"),
        "دوربین" to listOf("camera"), "تنظیمات" to listOf("settings"),
        "گالری" to listOf("gallery", "photos"), "عکس" to listOf("gallery", "photos"),
        "ماشینحساب" to listOf("calculator"), "ساعت" to listOf("clock"),
        "تقویم" to listOf("calendar"), "مخاطبین" to listOf("contacts"),
        "تماس" to listOf("dialer"), "شمارهگیر" to listOf("dialer"),
        "پیامک" to listOf("messag", "mms"), "نقشه" to listOf("maps"),
        "بازار" to listOf("bazaar"), "کافهبازار" to listOf("bazaar"),
        "ایتا" to listOf("eitaa"), "روبیکا" to listOf("rubika"), "سروش" to listOf("soroush"),
        "بله" to listOf("bale", "ir.nasim"), "اسنپ" to listOf("snapp"), "دیجیکالا" to listOf("digikala"),
        "ترمکس" to listOf("termux"), "گیتهاب" to listOf("github"),
        "فیلیمو" to listOf("filimo"), "نماوا" to listOf("namava"), "اسپاتیفای" to listOf("spotify"),
        "فایل" to listOf("files", "filemanager"), "مرورگر" to listOf("browser", "chrome"),
        "توییتر" to listOf("twitter"), "فیسبوک" to listOf("facebook")
    )

    private fun norm(s: String) = Persian.normalize(s).lowercase(Locale.ROOT).replace(" ", "")

    private fun launchables(ctx: Context): List<ResolveInfo> =
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)

    /** پیدا کردن بسته نصب‌شده با کلمات کلیدی (در نام یا اسم بسته). */
    fun findPackage(ctx: Context, keys: List<String>): String? {
        val pm = ctx.packageManager
        val ks = keys.map { norm(it) }.filter { it.isNotEmpty() }
        return launchables(ctx).filter { a ->
            val label = norm(a.loadLabel(pm).toString())
            val pkg = a.activityInfo.packageName.lowercase(Locale.ROOT)
            ks.any { k -> label.contains(k) || pkg.contains(k) }
        }.minByOrNull { norm(it.loadLabel(pm).toString()).length }?.activityInfo?.packageName
    }

    fun open(ctx: Context, nameRaw: String): String {
        val q = norm(nameRaw)
        if (q.length < 2) return "کدام برنامه؟"
        val pm = ctx.packageManager
        val apps = launchables(ctx)
        val keys = aliases.filterKeys { q.contains(it) || it.contains(q) }.values.flatten() + q
        var best = apps.filter { a ->
            val label = norm(a.loadLabel(pm).toString())
            val pkg = a.activityInfo.packageName.lowercase(Locale.ROOT)
            keys.any { k -> label.contains(k) || pkg.contains(k) }
        }.minByOrNull { norm(it.loadLabel(pm).toString()).length }
        if (best == null && q.length >= 4) {
            best = apps.filter { Fa.dist(norm(it.loadLabel(pm).toString()), q) <= 2 }
                .minByOrNull { Fa.dist(norm(it.loadLabel(pm).toString()), q) }
        }
        if (best == null) return "برنامه $nameRaw را پیدا نکردم"
        val label = best.loadLabel(pm).toString()
        val i = pm.getLaunchIntentForPackage(best.activityInfo.packageName) ?: return "نشد $label را باز کنم"
        return try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "$label باز شد" }
        catch (e: Exception) { "اجازه نمایش روی برنامه‌ها را بده" }
    }
}

/** موسیقی فقط از برنامه‌های آنلاین (اسپاتیفای، یوتیوب موزیک، ...) پخش می‌شود. */
object Media {
    private val players = listOf(
        "com.spotify.music" to "اسپاتیفای",
        "com.google.android.apps.youtube.music" to "یوتیوب موزیک",
        "deezer.android.app" to "دیزر",
        "com.anghami" to "انغامی"
    )

    fun key(ctx: Context, code: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    fun play(ctx: Context, query: String): String {
        if (query.isBlank()) {
            key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
            Thread.sleep(1500)
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return if (am.isMusicActive) "پخش شد" else "پخش‌کننده‌ای فعال نیست. اسم خواننده یا آهنگ را بگو"
        }
        val pm = ctx.packageManager
        fun mk(pkg: String?) = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(SearchManager.QUERY, query)
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            if (pkg != null) setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            for ((pkg, name) in players) {
                val i = mk(pkg)
                if (i.resolveActivity(pm) != null) { ctx.startActivity(i); return "در $name دنبال $query می‌گردم" }
            }
            val any = mk(null)
            if (any.resolveActivity(pm) != null) { ctx.startActivity(any); return "$query را پخش می‌کنم" }
            ctx.startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8")))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "برنامه موسیقی پیدا نشد، نتایج یوتیوب را باز کردم"
        } catch (e: Exception) { "نتوانستم برنامه موسیقی را باز کنم. اجازه نمایش روی برنامه‌ها را بده" }
    }
}
