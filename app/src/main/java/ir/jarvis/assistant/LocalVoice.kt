package ir.jarvis.assistant

import android.content.Context

/** صدای آفلاین داخل برنامه. پیاده‌سازی (PiperVoice) فقط وقتی ساخت موفق باشد به برنامه اضافه می‌شود. */
interface LocalVoice {
    class Audio(val samples: FloatArray, val sampleRate: Int)
    val hasFemale: Boolean
    fun synth(text: String, female: Boolean): Audio?
}

object LocalVoiceLoader {
    fun load(ctx: Context): LocalVoice? = try {
        Class.forName("ir.jarvis.assistant.PiperVoice").getConstructor(Context::class.java)
            .newInstance(ctx.applicationContext) as LocalVoice
    } catch (e: Throwable) { null }
}
