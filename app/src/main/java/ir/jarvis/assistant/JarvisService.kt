package ir.jarvis.assistant

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import kotlin.concurrent.thread

class JarvisService : Service() {
    @Volatile private var running = false
    @Volatile private var busy = false
    @Volatile private var awakeUntil = 0L      // 0 = بیدار نیست، MAX = منتظر پایان صحبت
    @Volatile private var muteUntil = 0L
    private lateinit var speaker: Speaker

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        val ch = "assistant"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ch, "دستیار گوشی", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, ch).setContentTitle("دستیار گوشی در حال گوش دادن است")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (!running) { running = true; speaker = Speaker(this); thread(name = "assistant-loop") { loop() } }
        return START_STICKY
    }

    private fun loop() {
        try {
            JarvisState.status.value = Status.LOADING
            val eco = AppPrefs.eco(this)
            val model = Model(ModelLoader.prepare(this).path)
            val full = Recognizer(model, 16000f)
            // حالت کم‌مصرف: در بیکاری فقط کلمه «گوشی» شنیده می‌شود (رمزگشایی بسیار سبک)
            val wakeRec: Recognizer? = if (eco) Recognizer(model, 16000f, "[\"گوشی\", \"[unk]\"]") else null
            val bufSize = maxOf(AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 8192)
            val ar = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
            ar.startRecording()
            JarvisState.status.value = Status.LISTENING
            speaker.awaitReady(40_000)
            speaker.speak("دستیار گوشی آماده است")

            val buf = ShortArray(1024)   // هر بار ۶۴ میلی‌ثانیه
            val ring = ArrayDeque<ShortArray>()   // حدود ۱.۵ ثانیه صدای قبل از تشخیص «گوشی»
            var cmdMode = false
            var cmdStart = 0L
            var skipped = false

            while (running) {
                if (JarvisState.stopRequest) { JarvisState.stopRequest = false; speaker.stop() }
                JarvisState.sayRequest?.let { JarvisState.sayRequest = null; speaker.speak(it) }
                JarvisState.status.value.let { st -> Music.duck(st == Status.AWAKE || st == Status.THINKING || st == Status.SPEAKING) }
                if (JarvisState.wakeRequest) { JarvisState.wakeRequest = false; wakeUp() }
                val n = ar.read(buf, 0, buf.size)
                if (n <= 0) continue
                val now = System.currentTimeMillis()
                if (speaker.speaking || busy || now < muteUntil) { skipped = true; ring.clear(); cmdMode = false; continue }
                if (skipped) { full.reset(); wakeRec?.reset(); skipped = false }
                if (awakeUntil in 1 until Long.MAX_VALUE && now > awakeUntil) expire()
                val awake = awakeUntil != 0L && now <= awakeUntil

                if (wakeRec == null || awake || cmdMode || Assistant.inDialog) {
                    ring.clear()
                    if (full.acceptWaveForm(buf, n)) {
                        val wasCmd = cmdMode
                        cmdMode = false
                        handle(JSONObject(full.result).optString("text"), wasCmd)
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
                        Chime.play()
                        cmdMode = true
                        cmdStart = now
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
            ar.stop(); ar.release(); full.close(); wakeRec?.close(); model.close()
        } catch (e: Throwable) {
            JarvisState.status.value = Status.ERROR
            JarvisState.log.value = "خطا: ${e.message} (مدل را در assets/model-fa گذاشته‌ای؟)"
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
            Thread.sleep(150)   // بعد از صدای کوتاه بیدارشدن
            speaker.speak("بله") { openWindow(10_000) }
        }
    }

    private fun wakeUp() { beep(); askCommand() }

    private fun expire() {
        awakeUntil = 0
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
                // حرف‌های اطراف بعد از جواب (که دستور نبودند) بی‌صدا نادیده گرفته می‌شوند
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
        if (r.say.isBlank()) { awakeUntil = 0; JarvisState.status.value = Status.LISTENING; return }
        awakeUntil = Long.MAX_VALUE
        speaker.speak(r.say) { openWindow(if (r.listen) 12_000 else 7_000) }
    }

    override fun onDestroy() {
        running = false
        if (::speaker.isInitialized) speaker.shutdown()
        Music.stop()
        Assistant.cancel()
        ChatLog.clear()
        JarvisState.status.value = Status.OFF
        super.onDestroy()
    }
}
