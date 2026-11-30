package ir.jarvis.assistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class Speaker(ctx: Context) {
    @Volatile var speaking = false
    @Volatile var ready = false
    @Volatile private var lastId = ""
    private val counter = AtomicInteger()
    private val callbacks = ConcurrentHashMap<String, () -> Unit>()

    private val initListener = TextToSpeech.OnInitListener { st ->
        if (st == TextToSpeech.SUCCESS) {
            var r = tts.setLanguage(Locale("fa", "IR"))
            if (r < TextToSpeech.LANG_AVAILABLE) r = tts.setLanguage(Locale("fa"))
            ready = r >= TextToSpeech.LANG_AVAILABLE
            JarvisState.ttsOk.value = ready
            if (ready) tts.setSpeechRate(0.95f)
            else JarvisState.log.value = "صدای فارسی روی گوشی نصب نیست"
        } else {
            JarvisState.ttsOk.value = false
        }
    }

    /** اگر موتور صدای Sherpa (با صدای فارسی) نصب باشد، مستقیم از همان استفاده می‌شود. */
    private fun enginePkg(ctx: Context): String? = try {
        ctx.packageManager.getInstalledPackages(0).map { it.packageName }
            .firstOrNull { it.startsWith("com.k2fsa.sherpa.onnx.tts") }
    } catch (e: Exception) { null }

    private val tts: TextToSpeech = enginePkg(ctx).let { pkg ->
        if (pkg != null) TextToSpeech(ctx, initListener, pkg) else TextToSpeech(ctx, initListener)
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { speaking = true; JarvisState.status.value = Status.SPEAKING }
            override fun onDone(id: String?) { finish(id) }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { finish(id) }
        })
    }

    private fun finish(id: String?) {
        if (id != null && id == lastId) {
            speaking = false
            JarvisState.status.value = Status.LISTENING
            callbacks.remove(id)?.invoke()
        }
    }

    fun awaitReady(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (!ready && System.currentTimeMillis() < end) Thread.sleep(100)
    }

    private fun chunk(s: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (ch in s) {
            sb.append(ch)
            if ((ch in ".؟!؛\n" && sb.length > 40) || sb.length > 220) { out.add(sb.toString().trim()); sb.setLength(0) }
        }
        if (sb.isNotBlank()) out.add(sb.toString().trim())
        return out.filter { it.isNotBlank() }
    }

    fun speak(text: String, after: (() -> Unit)? = null) {
        JarvisState.log.value = text.take(300)
        val clean = Fa.speakable(text).trim()
        if (!ready || clean.isEmpty()) {
            JarvisState.status.value = Status.LISTENING
            after?.invoke()
            return
        }
        val chunks = chunk(clean).take(40)
        val base = "u" + counter.incrementAndGet()
        callbacks.clear()
        lastId = base + "-" + (chunks.size - 1)
        if (after != null) callbacks[lastId] = after
        speaking = true
        chunks.forEachIndexed { i, c ->
            tts.speak(c, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, base + "-" + i)
        }
    }

    fun stop() {
        callbacks.clear()
        tts.stop()
        speaking = false
        JarvisState.status.value = Status.LISTENING
    }

    fun shutdown() { tts.stop(); tts.shutdown() }
}
