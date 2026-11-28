package ir.jarvis.assistant

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CommandEngine {
    private var torch = false

    /** دستور فارسی را اجرا می‌کند و جمله پاسخ را برمی‌گرداند. */
    fun run(ctx: Context, raw: String): String {
        val c = Persian.normalize(raw)
        fun has(vararg w: String) = w.any { c.contains(it) }
        return when {
            has("چراغ", "فلاش", "چراغ قوه") && has("روشن") -> { torch(ctx, true); "چراغ روشن شد" }
            has("چراغ", "فلاش") && has("خاموش") -> { torch(ctx, false); "چراغ خاموش شد" }
            has("بعدی") && has("آهنگ", "موسیقی") -> { media(ctx, KeyEvent.KEYCODE_MEDIA_NEXT); "آهنگ بعدی" }
            has("قبلی") && has("آهنگ", "موسیقی") -> { media(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS); "آهنگ قبلی" }
            has("قطع", "توقف", "بایست", "پاز", "مکث") -> { media(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE); "متوقف شد" }
            has("پخش", "آهنگ", "موسیقی") -> { media(ctx, KeyEvent.KEYCODE_MEDIA_PLAY); "پخش می‌کنم" }
            has("صفحه") && has("بخون", "بخوان", "بخوانی") -> readScreen()
            has("ساعت") -> "ساعت ${SimpleDateFormat("H:mm", Locale.US).format(Date())} است"
            has("باز کن", "باز کنید", "اجرا کن") -> openApp(ctx, c)
            else -> "متوجه نشدم، دوباره بگو"
        }
    }

    private fun torch(ctx: Context, on: Boolean) {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return
        cm.setTorchMode(id, on); torch = on
    }

    private fun media(ctx: Context, code: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun readScreen(): String {
        val svc = ScreenReaderService.instance ?: return "سرویس خواندن صفحه فعال نیست"
        val t = svc.readScreen()
        return if (t.isBlank()) "متنی روی صفحه پیدا نکردم" else t.take(1500)
    }

    private fun openApp(ctx: Context, c: String): String {
        val q = c.split(" ").filter { it !in setOf("باز", "کن", "کنید", "رو", "را", "برنامه", "اپ", "اجرا", "لطفا") }
            .joinToString(" ").trim()
        if (q.isEmpty()) return "کدام برنامه؟"
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val app = pm.queryIntentActivities(main, 0).firstOrNull {
            Persian.normalize(it.loadLabel(pm).toString()).contains(q, ignoreCase = true)
        } ?: return "برنامه $q را پیدا نکردم"
        val i = pm.getLaunchIntentForPackage(app.activityInfo.packageName) ?: return "نشد باز کنم"
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "$q باز شد"
    }
}
