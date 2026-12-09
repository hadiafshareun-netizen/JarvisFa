package ir.jarvis.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * گفتار فارسی. اولویت: صدای آفلاین داخل برنامه (Piper) ← موتور صدای گوشی ← صدای آنلاین.
 * ساخت صدا و پخش هم‌زمان انجام می‌شود تا شروع صحبت سریع باشد.
 */
class Speaker(ctx: Context) {
    @Volatile var speaking = false
    @Volatile var ready = false
    @Volatile private var lastId = ""
    private val app = ctx.applicationContext
    private val counter = AtomicInteger()
    private val callbacks = ConcurrentHashMap<String, () -> Unit>()

    @Volatile private var onlineGen = 0
    @Volatile private var player: MediaPlayer? = null
    @Volatile private var latchRef: CountDownLatch? = null
    @Volatile private var local: LocalVoice? = null
    @Volatile private var loadingLocal = true
    @Volatile private var trackRef: AudioTrack? = null

    private val cache = ConcurrentHashMap<String, LocalVoice.Audio>()
    private val END = LocalVoice.Audio(FloatArray(0), 0)
    private val SKIP = LocalVoice.Audio(FloatArray(0), -1)

    private val initListener = TextToSpeech.OnInitListener { st ->
        if (st == TextToSpeech.SUCCESS) {
            var r = tts.setLanguage(Locale("fa", "IR"))
            if (r < TextToSpeech.LANG_AVAILABLE) r = tts.setLanguage(Locale("fa"))
            ready = r >= TextToSpeech.LANG_AVAILABLE
            JarvisState.ttsOk.value = ready || local != null
            if (ready) tts.setSpeechRate(0.95f)
            if (local == null) JarvisState.voice.value = if (ready) "موتور صدای گوشی" else "فارسی روی گوشی نیست"
        } else {
            JarvisState.ttsOk.value = local != null
        }
    }

    private fun enginePkg(c: Context): String? =
        listOf("org.woheller69.ttsengine", "com.k2fsa.sherpa.onnx.tts.engine").firstOrNull { p ->
            try { c.packageManager.getPackageInfo(p, 0); true } catch (e: Exception) { false }
        }

    private val tts: TextToSpeech = enginePkg(ctx).let { pkg ->
        if (pkg != null) TextToSpeech(ctx, initListener, pkg) else TextToSpeech(ctx, initListener)
    }

    init {
        thread(name = "local-voice-load") {
            val v = LocalVoiceLoader.load(app)
            if (v != null) {
                // جمله‌های پرتکرار از قبل ساخته می‌شوند تا بلافاصله پخش شوند
                try {
                    synthCached(v, "بله", false); synthCached(v, "دستیار گوشی آماده است", false)
                    if (v.hasFemale) { synthCached(v, "بله", true); synthCached(v, "دستیار گوشی آماده است", true) }
                } catch (e: Throwable) { }
                JarvisState.femaleOk.value = v.hasFemale
                local = v
                JarvisState.ttsOk.value = true
                JarvisState.voice.value = "صدای فارسی آفلاین (Piper)"
            }
            loadingLocal = false
        }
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
        while (System.currentTimeMillis() < end && local == null && (loadingLocal || !ready)) Thread.sleep(100)
    }

    /** تکه اول کوتاه است تا صحبت زودتر شروع شود. */
    private fun chunk(s: String, max: Int, firstMax: Int): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (ch in s) {
            sb.append(ch)
            val first = out.isEmpty()
            val lim = if (first) firstMax else max
            val minLen = if (first) 20 else 40
            val enders = if (first) ".؟!؛\n،" else ".؟!؛\n"
            if ((ch in enders && sb.length > minLen) || sb.length >= lim) { out.add(sb.toString().trim()); sb.setLength(0) }
        }
        if (sb.isNotBlank()) out.add(sb.toString().trim())
        return out.filter { it.isNotBlank() }
    }

    // ---------- صدای آفلاین داخل برنامه (Piper) ----------
    private fun synthCached(v: LocalVoice, text: String, female: Boolean): LocalVoice.Audio? {
        val key = (if (female) "f:" else "m:") + text
        cache[key]?.let { return it }
        val a = v.synth(text, female)
        if (a != null && text.length <= 40) cache[key] = a
        return a
    }

    private fun buildTrack(rate: Int): AudioTrack {
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, rate * 2))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
    }

    private fun speakLocal(v: LocalVoice, chunks: List<String>, female: Boolean, after: (() -> Unit)?) {
        latchRef?.countDown()
        try { player?.stop() } catch (e: Exception) { }
        val gen = ++onlineGen
        speaking = true
        JarvisState.status.value = Status.SPEAKING
        val q = LinkedBlockingQueue<LocalVoice.Audio>()

        // تولیدکننده: تکه بعدی را می‌سازد در حالی که تکه قبلی پخش می‌شود
        thread(name = "local-synth") {
            try {
                for (c in chunks) {
                    if (gen != onlineGen) break
                    q.put(synthCached(v, c, female) ?: SKIP)
                }
            } catch (e: Throwable) { }
            q.put(END)
        }

        thread(name = "local-play") {
            var track: AudioTrack? = null
            var frames = 0
            var rate = 0
            var startMs = 0L
            try {
                while (gen == onlineGen) {
                    val a = q.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    if (a === END) break
                    if (a === SKIP) continue
                    rate = a.sampleRate
                    val t = track ?: buildTrack(rate).also { it.play(); track = it; trackRef = it; startMs = System.currentTimeMillis() }
                    var off = 0
                    while (off < a.samples.size && gen == onlineGen) {
                        val n = t.write(a.samples, off, minOf(4096, a.samples.size - off), AudioTrack.WRITE_BLOCKING)
                        if (n <= 0) break
                        off += n
                    }
                    frames += off
                    val gap = FloatArray(a.sampleRate * 16 / 100)   // مکث کوتاه بین جمله‌ها
                    val gw = t.write(gap, 0, gap.size, AudioTrack.WRITE_BLOCKING)
                    if (gw > 0) frames += gw
                }
                val t = track
                if (t != null && gen == onlineGen && rate > 0) {
                    t.stop()   // بقیه صدای داخل بافر را پخش می‌کند و تمام می‌شود
                    val end = startMs + frames * 1000L / rate + 150
                    while (gen == onlineGen && System.currentTimeMillis() < end && t.playbackHeadPosition < frames) Thread.sleep(10)
                }
            } catch (e: Throwable) {
                JarvisState.log.value = "خطا در صدای آفلاین"
            } finally {
                try { track?.stop() } catch (e: Exception) { }
                try { track?.release() } catch (e: Exception) { }
                trackRef = null
            }
            if (gen == onlineGen) {
                speaking = false
                JarvisState.status.value = Status.LISTENING
                after?.invoke()
            }
        }
    }

    // ---------- صدای آنلاین (آخرین راه) ----------
    private fun fetchMp3(text: String): File? {
        val u = URL("https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=fa&q=" + URLEncoder.encode(text, "UTF-8"))
        val c = u.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 12000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            c.setRequestProperty("Referer", "https://translate.google.com/")
            if (c.responseCode != 200) return null
            val f = File.createTempFile("tts", ".mp3", app.cacheDir)
            c.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            return f
        } finally { c.disconnect() }
    }

    private fun playFile(f: File) {
        val latch = CountDownLatch(1)
        latchRef = latch
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener { latch.countDown() }
            mp.setOnErrorListener { _, _, _ -> latch.countDown(); true }
            mp.prepare()
            mp.start()
            latch.await(60, TimeUnit.SECONDS)
        } finally {
            try { mp.release() } catch (e: Exception) { }
            player = null
        }
    }

    private fun speakOnline(chunks: List<String>, after: (() -> Unit)?) {
        latchRef?.countDown()
        try { player?.stop() } catch (e: Exception) { }
        val gen = ++onlineGen
        speaking = true
        JarvisState.status.value = Status.SPEAKING
        thread(name = "online-tts") {
            try {
                for (c in chunks) {
                    if (gen != onlineGen) return@thread
                    val f = fetchMp3(c)
                    if (f == null) { JarvisState.log.value = "صدای آنلاین در دسترس نبود"; break }
                    if (gen != onlineGen) { f.delete(); return@thread }
                    try { playFile(f) } finally { f.delete() }
                }
            } catch (e: Exception) { }
            if (gen == onlineGen) {
                speaking = false
                JarvisState.status.value = Status.LISTENING
                after?.invoke()
            }
        }
    }

    fun speak(text: String, after: (() -> Unit)? = null) {
        JarvisState.log.value = text.take(300)
        val clean = Fa.speakable(text).trim()
        if (clean.isEmpty()) {
            JarvisState.status.value = Status.LISTENING
            after?.invoke()
            return
        }
        val lv = local
        if (lv != null) {
            val female = AppPrefs.female(app) && lv.hasFemale
            speakLocal(lv, chunk(clean, 200, 70).take(40), female, after)
            return
        }
        if (!ready) {
            if (Net.online(app)) speakOnline(chunk(clean, 180, 180).take(25), after)
            else { JarvisState.status.value = Status.LISTENING; after?.invoke() }
            return
        }
        val chunks = chunk(clean, 220, 220).take(40)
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
        onlineGen++
        try { trackRef?.pause(); trackRef?.flush() } catch (e: Exception) { }
        latchRef?.countDown()
        try { player?.stop() } catch (e: Exception) { }
        callbacks.clear()
        tts.stop()
        speaking = false
        JarvisState.status.value = Status.LISTENING
    }

    fun shutdown() { stop(); tts.shutdown() }
}
