package ir.jarvis.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLEncoder

object Messenger {
    enum class App(val fa: String, val keys: List<String>) {
        WHATSAPP("واتساپ", listOf("whatsapp")),
        TELEGRAM("تلگرام", listOf("telegram")),
        RUBIKA("روبیکا", listOf("rubika", "روبیکا")),
        EITAA("ایتا", listOf("eitaa", "ایتا")),
        BALE("بله", listOf("ir.nasim", "bale", "بله")),
        SMS("پیامک", emptyList())
    }

    /** c باید با Fa.norm یکدست شده باشد. */
    fun parse(c: String, standalone: Boolean): App? = when {
        c.contains("واتس") || c.contains("whatsapp") -> App.WHATSAPP
        c.contains("تلگرام") || c.contains("telegram") -> App.TELEGRAM
        c.contains("روبیکا") -> App.RUBIKA
        c.contains("ایتا") -> App.EITAA
        c.contains("پیامک") -> App.SMS
        Regex("(?:^|\\s)(?:در|توی|تو|با|داخل|از|روی)\\s+بله(?:\\s|$)").containsMatchIn(c) -> App.BALE
        standalone && c.trim() == "بله" -> App.BALE
        else -> null
    }

    fun send(ctx: Context, app: App, contact: Contacts.C, text: String, sim: Int?): String {
        if (app == App.SMS) return Telephony.sms(ctx, contact.number, text, sim)
        val pkg = Apps.findPackage(ctx, app.keys) ?: return "${app.fa} روی گوشی نصب نیست"
        val svc = ScreenReaderService.instance
        return try {
            val intent: Intent
            val pick: String?
            if (app == App.WHATSAPP) {
                intent = Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://wa.me/" + Telephony.intl(contact.number) + "?text=" + URLEncoder.encode(text, "UTF-8")))
                pick = null
            } else {
                intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                pick = contact.name
            }
            intent.setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            if (svc == null) return "پیام را در ${app.fa} آماده کردم ولی سرویس خواندن صفحه فعال نیست. خودت دکمه ارسال را بزن"
            if (svc.autoSend(pick, 12000)) "پیام در ${app.fa} ارسال شد"
            else "پیام در ${app.fa} آماده است ولی دکمه ارسال را پیدا نکردم. خودت بزن"
        } catch (e: Exception) { "نتوانستم ${app.fa} را باز کنم. اجازه نمایش روی برنامه‌ها را بده" }
    }
}
