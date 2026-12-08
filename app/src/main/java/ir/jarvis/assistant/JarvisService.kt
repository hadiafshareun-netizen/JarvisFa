package ir.jarvis.assistant

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.IBinder
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import kotlin.concurrent.thread

class JarvisService : Service() {
    companion object {
        @Volatile var alive = false
        @Volatile private var lastLoop: Thread? = null
    }

    @Volatile private var running = false
    @Volatile private var busy = false
    @Volatile private var awakeUntil = 0L      // 0 = بیدار نیست، MAX = منتظر پایان صحبت
    @Volatile private var muteUntil = 0L
    @Volatile private var singleMode = false
    private lateinit var speaker: Speaker

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); alive = true; DataUsage.init(this) }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        if (AntiTheft.isStolen(this)) { stopSelf(); return START_NOT_STICKY }
        if (!Gate.isOpen()) { stopSelf(); return START_NOT_STICKY }   // بدون اینترنت و ساعت معتبر کار نمی‌کند
        val ch = "assistant"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ch, "دستیار گوشی", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, ch).setContentTitle("دستیار گوشی در حال گوش دادن است")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (!running) {
            running = true
            speaker = SpeakerHolder.get(applicationContext)
            val prev = lastLoop
            // اگر نمونه قبلی هنوز در حال بستن میکروفون است، صبر می‌کنیم تا تداخل پیش نیاید
            lastLoop = thread(name = "assistant-loop") {
                try { prev?.join(4000) } catch (e: Exception) { }
                loop()
            }
        }
        return START_STICKY
    }

    private fun rms(buf: ShortArray, n: Int): Double {
        var s = 0.0
        for (i in 0 until n) { val v = buf[i].toDouble(); s += v * v }
        return Math.sqrt(s / n)
    }

    private fun loop() {
        var ns: NoiseSuppressor? = null
        var aec: AcousticEchoCanceler? = null
        try {
            JarvisState.status.value = Status.LOADING
            val eco = AppPrefs.eco(this)
            val focus = AppPrefs.focus(this)
            val tapMode = Cfg.tapMode(this)      // میکروفون فقط با لمس باز می‌شود
            singleMode = Cfg.single(this)       // هر بار «گوشی» فقط یک دستور
            Alarms.load(this)
            val model = Model(ModelLoader.prepare(this).path)
            val full = Recognizer(model, 16000f)
            val wakeRec: Recognizer? = if (eco && !tapMode) Recognizer(model, 16000f, "[\"گوشی\", \"[unk]\"]") else null
            val bufSize = maxOf(AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 8192)
            val ar = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
            // حذف نویز و پژواک سخت‌افزاری
            try { if (NoiseSuppressor.isAvailable()) { ns = NoiseSuppressor.create(ar.audioSessionId); ns?.enabled = true } } catch (e: Throwable) { }
            try { if (AcousticEchoCanceler.isAvailable()) { aec = AcousticEchoCanceler.create(ar.audioSessionId); aec?.enabled = true } } catch (e: Throwable) { }
            if (!tapMode) ar.startRecording()
            JarvisState.status.value = Status.LISTENING
            speaker.awaitReady(40_000)
            speaker.speak("دستیار گوشی آماده است")

            val buf = ShortArray(1024)   // هر بار ۶۴ میلی‌ثانیه
            val ring = ArrayDeque<ShortArray>()
            var cmdMode = false
            var cmdStart = 0L
            var skipped = false
            var micOn = !tapMode
            var amb = 500.0          // میانگین بلندی محیط
            var peakRecent = 0.0     // اوج بلندی در حدود یک ثانیه اخیر
            var utterPeak = 0.0      // اوج بلندی جمله در حال گفتن

            while (running) {
                if (JarvisState.stopRequest) { JarvisState.stopRequest = false; speaker.stop() }
                if (AntiTheft.isStolen(this)) { running = false; stopSelf(); break }
                JarvisState.sayRequest?.let { JarvisState.sayRequest = null; speaker.speak(it) }
                JarvisState.status.value.let { st -> Music.duck(st == Status.AWAKE || st == Status.THINKING || st == Status.SPEAKING) }
                if (JarvisState.wakeRequest) {
                    JarvisState.wakeRequest = false
                    if (Music.current.value == null) {
                        if (tapMode && !micOn) { ar.startRecording(); micOn = true; full.reset() }
                        wakeUp()
                    }
                }
                if (tapMode && !micOn) { Thread.sleep(80); continue }
                val n = ar.read(buf, 0, buf.size)
                if (n <= 0) continue
                val now = System.currentTimeMillis()

                // هنگام پخش موسیقی دستورات صوتی غیرفعال است (فقط دستی)
                if (Music.current.value != null) {
                    skipped = true; ring.clear(); cmdMode = false; utterPeak = 0.0
                    continue
                }
                if (speaker.speaking || busy || now < muteUntil) { skipped = true; ring.clear(); cmdMode = false; continue }
                if (skipped) { full.reset(); wakeRec?.reset(); skipped = false; utterPeak = 0.0 }
                if (awakeUntil in 1 until Long.MAX_VALUE && now > awakeUntil) expire()
                if (tapMode && micOn && !busy && !speaker.speaking && awakeUntil == 0L && !Assistant.inDialog && now >= muteUntil) {
                    ar.stop(); micOn = false; full.reset(); JarvisState.status.value = Status.LISTENING
                    continue
                }
                val awake = awakeUntil != 0L && now <= awakeUntil

                val level = rms(buf, n)
                amb = if (level < amb) amb * 0.99 + level * 0.01 else amb * 0.9995 + level * 0.0005
                peakRecent = maxOf(level, peakRecent * 0.93)
                val gate = maxOf(650.0, amb * 2.2)

                if (wakeRec == null || awake || cmdMode || Assistant.inDialog) {
                    ring.clear()
                    utterPeak = maxOf(utterPeak, level)
                    if (full.acceptWaveForm(buf, n)) {
                        val wasCmd = cmdMode
                        cmdMode = false
                        val g = if (awake || Assistant.inDialog) gate * 0.7 else gate
                        val ok = wasCmd || !focus || utterPeak >= g
                        utterPeak = 0.0
                        val text = JSONObject(full.result).optString("text")
                        if (ok) handle(text, wasCmd)
                        else if (text.isNotBlank()) JarvisState.log.value = "صدای دور نادیده گرفته شد"
                    } else if (cmdMode && now - cmdStart > 8000) {
                        cmdMode = false
                        full.reset()
                    }
                } else {
                    ring.addLast(buf.copyOf(n))
                    while (ring.size > 24) ring.removeFirst()
                    val txt = if (wakeRec.acceptWaveForm(buf, n)) JSONObject(wakeRec.result).optString("text")
                    else JSONObject(wakeRec.partialResult).optString("partial")
                    if (Persian.loose(txt).contains("گوشی")) {
                        if (focus && peakRecent < gate) {
                            wakeRec.reset(); ring.clear()     // صدای دور یا ضعیف
                        } else {
                            Chime.play()
                            JarvisState.understood.value = now
                            cmdMode = true
                            cmdStart = now
                            utterPeak = peakRecent
                            full.reset()
                            wakeRec.reset()
                            var finalTxt: String? = null
                            for (c in ring) {
                                if (full.acceptWaveForm(c, c.size)) finalTxt = JSONObject(full.result).optString("text")
                            }
                            ring.clear()
                            if (finalTxt != null) { cmdMode = false; handle(finalTxt, true) }
                        }
                    }
                }
            }
            ar.stop(); ar.release(); full.close(); wakeRec?.close(); model.close()
        } catch (e: Throwable) {
            if (running) {
                JarvisState.status.value = Status.ERROR
                JarvisState.log.value = "خطا: ${e.message} (مدل را در assets/model-fa گذاشته‌ای؟)"
            }
        } finally {
            try { ns?.release() } catch (e: Throwable) { }
            try { aec?.release() } catch (e: Throwable) { }
        }
    }

    private fun beep() { muteUntil = System.currentTimeMillis() + 300; Chime.play() }

    private fun openWindow(ms: Long) {
        awakeUntil = System.currentTimeMillis() + ms
        JarvisState.status.value = Status.AWAKE
    }

    private fun askCommand() {
        awakeUntil = Long.MAX_VALUE
        JarvisState.status.value = Status.AWAKE
        thread(name = "wake-reply") {
            Thread.sleep(150)
            speaker.speak("بله") { openWindow(10_000) }
        }
    }

    private fun wakeUp() { beep(); askCommand() }

    private fun expire() {
        awakeUntil = 0
        val r = Assistant.onTimeout()
        if (r != null) {
            awakeUntil = Long.MAX_VALUE
            speaker.speak(r.say) { openWindow(12_000) }
            return
        }
        if (Assistant.inDialog) {
            Assistant.cancel()
            speaker.speak("منتظر ماندم، لغو شد")
        } else {
            JarvisState.status.value = Status.LISTENING
        }
    }

    /** forced = کلمه «گوشی» قبلاً با تشخیص سبک شنیده شده و صدای بیدارشدن پخش شده است. */
    private fun handle(text: String, forced: Boolean) {
        val t = Persian.normalize(text)
        if (t.isBlank()) return
        JarvisState.log.value = t
        val now = System.currentTimeMillis()
        val lt = Persian.loose(t).split(" ").filter { it.isNotEmpty() }
        val tt = t.split(" ").filter { it.isNotEmpty() }
        val wi = lt.take(3).indexOfFirst { it == "گوشی" || it == "کوشی" }
        val awake = awakeUntil != 0L && now <= awakeUntil
        if (wi >= 0) {
            if (!forced) beep()
            JarvisState.understood.value = System.currentTimeMillis()
            val cmd = tt.drop(wi + 1).joinToString(" ")
            if (cmd.isBlank()) askCommand() else execute(cmd, false)
        } else if (forced) {
            execute(t, false)
        } else if (awake) {
            execute(t, true)
        }
    }

    private fun execute(cmd: String, fromWindow: Boolean) {
        busy = true
        awakeUntil = 0
        JarvisState.status.value = Status.THINKING
        thread(name = "assistant-cmd") {
            try {
                val wasDialog = Assistant.inDialog
                val r = try { Assistant.handle(applicationContext, cmd) }
                catch (e: Exception) { Assistant.Reply("مشکلی پیش آمد، دوباره بگو") }
                if (fromWindow && !wasDialog && r.say.contains("متوجه")) {
                    Assistant.cancel()
                    openWindow(5_000)
                    return@thread
                }
                if (r.say.contains("متوجه")) JarvisState.confused.value = System.currentTimeMillis()
                else if (r.say.isNotBlank()) JarvisState.understood.value = System.currentTimeMillis()
                ChatLog.add(ChatMsg(true, cmd, true))
                if (r.say.isNotBlank()) ChatLog.add(ChatMsg(false, r.say, true))
                deliver(r)
            } finally { busy = false }
        }
    }

    /** بعد از هر جواب، چند ثانیه بدون گفتن «گوشی» آماده دستور بعدی می‌ماند. */
    private fun deliver(r: Assistant.Reply) {
        val w = muteUntil - System.currentTimeMillis()
        if (w > 0) Thread.sleep(w)
        if (r.say.isBlank()) {
            if (r.listen) openWindow(7_000)   // گوش دادن بی‌صدا (مثلاً نوشتن متن یادآوری)
            else { awakeUntil = 0; JarvisState.status.value = Status.LISTENING }
            return
        }
        awakeUntil = Long.MAX_VALUE
        speaker.speak(r.say) {
            if (r.listen) openWindow(12_000)
            else if (singleMode) { awakeUntil = 0; JarvisState.status.value = Status.LISTENING }
            else openWindow(7_000)
        }
    }

    override fun onDestroy() {
        running = false
        alive = false
        if (::speaker.isInitialized) speaker.stop()
        Music.stop()
        Assistant.cancel()
        ChatLog.clear()
        JarvisState.status.value = Status.OFF
        super.onDestroy()
    }
}
