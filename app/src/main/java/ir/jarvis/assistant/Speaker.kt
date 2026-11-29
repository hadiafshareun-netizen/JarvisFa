package ir.jarvis.assistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class Speaker(ctx: Context) {
    @Volatile var speaking = false
    private var ready = false
    private val tts: TextToSpeech = TextToSpeech(ctx) { st ->
        if (st == TextToSpeech.SUCCESS) {
            ready = tts.setLanguage(Locale("fa", "IR")) >= TextToSpeech.LANG_AVAILABLE
            if (!ready) JarvisState.log.value = "صدای فارسی روی گوشی نصب نیست (تنظیمات > تبدیل متن به گفتار)"
        }
    }
    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { speaking = true; JarvisState.status.value = Status.SPEAKING }
            override fun onDone(id: String?) { speaking = false; JarvisState.status.value = Status.LISTENING }
            override fun onError(id: String?) { speaking = false; JarvisState.status.value = Status.LISTENING }
        })
    }
    fun speak(text: String) {
        JarvisState.log.value = text
        if (ready) tts.speak(text.take(3500), TextToSpeech.QUEUE_FLUSH, null, "u")
        else JarvisState.status.value = Status.LISTENING
    }
    fun shutdown() { tts.stop(); tts.shutdown() }
}
