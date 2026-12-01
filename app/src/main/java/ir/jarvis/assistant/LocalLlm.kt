package ir.jarvis.assistant

import android.content.Context

/** مدل زبانی روی گوشی (آزمایشی). اگر پیاده‌سازی LlmEngine به برنامه اضافه شده باشد استفاده می‌شود. */
interface LocalLlm {
    /** history: جفت‌های (user|assistant, متن). برمی‌گرداند: پاسخ فارسی، یا null اگر نتوانست. */
    fun chat(history: List<Pair<String, String>>, user: String): String?
}

object LocalLlmLoader {
    @Volatile private var tried = false
    @Volatile private var inst: LocalLlm? = null

    @Synchronized fun get(ctx: Context): LocalLlm? {
        if (!tried) {
            tried = true
            inst = try {
                Class.forName("ir.jarvis.assistant.LlmEngine").getConstructor(Context::class.java)
                    .newInstance(ctx.applicationContext) as LocalLlm
            } catch (e: Throwable) { null }
        }
        return inst
    }
}
