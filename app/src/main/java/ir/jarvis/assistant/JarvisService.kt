package ir.jarvis.assistant

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

class JarvisService : Service() {
    @Volatile private var running = false
    @Volatile private var busy = false
    private lateinit var speaker: Speaker
    private var awakeUntil = 0L
    private val utt = ByteArrayOutputStream()
    private val wakeWords = listOf("مرد اهنی", "اهنی", "جارویس", "جاروس", "جارویز", "ژارویس", "جارویش", "چارویس")

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        val ch = "jarvis"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ch, "جارویس", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, ch).setContentTitle("جارویس در حال گوش دادن است")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (!running) { running = true; speaker = Speaker(this); thread(name = "jarvis-loop") { loop() } }
        return START_STICKY
    }

    private fun loop() {
        try {
            JarvisState.status.value = Status.LOADING
            val model = Model(ModelLoader.prepare(this).path)
            val rec = Recognizer(model, 16000f)
            val bufSize = maxOf(AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 8192)
            val ar = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
            ar.startRecording()
            JarvisState.status.value = Status.LISTENING
            val buf = ShortArray(4096)
            val bytes = ByteArray(buf.size * 2)
            var skipped = false
            while (running) {
                if (JarvisState.wakeRequest) {
                    JarvisState.wakeRequest = false
                    awakeUntil = System.currentTimeMillis() + 10_000
                    JarvisState.status.value = Status.AWAKE
                    MusicPlayer.duck(true); unduckLater()
                    speaker.speak("بله؟")
                }
                val n = ar.read(buf, 0, buf.size)
                if (n <= 0) continue
                if (speaker.speaking || busy) { utt.reset(); skipped = true; continue }
                if (skipped) { rec.reset(); skipped = false }

                for (k in 0 until n) { bytes[2 * k] = (buf[k].toInt() and 0xFF).toByte(); bytes[2 * k + 1] = (buf[k].toInt() shr 8).toByte() }
                utt.write(bytes, 0, n * 2)
                if (utt.size() > 640_000) { val b = utt.toByteArray(); utt.reset(); utt.write(b, b.size - 320_000, 320_000) }

                if (rec.acceptWaveForm(buf, n)) {
                    val text = JSONObject(rec.result).optString("text")
                    val pcm = utt.toByteArray(); utt.reset()
                    handle(text, pcm)
                }
            }
            ar.stop(); ar.release(); rec.close(); model.close()
        } catch (e: Throwable) {
            JarvisState.status.value = Status.ERROR
            JarvisState.log.value = "خطا: ${e.message} (مدل را در assets/model-fa گذاشته‌ای؟)"
        }
    }

    private fun unduckLater() { Handler(Looper.getMainLooper()).postDelayed({ MusicPlayer.duck(false) }, 8000) }

    private fun handle(text: String, pcm: ByteArray) {
        val t = Persian.normalize(text)
        if (t.isBlank()) return
        JarvisState.log.value = t
        val now = System.currentTimeMillis()
        val loose = Persian.loose(t)
        var cmd = t
        val lw = wakeWords.firstOrNull { loose.contains(Persian.loose(it)) }
        if (lw != null) {
            val lwl = Persian.loose(lw)
            cmd = t.substring(loose.indexOf(lwl) + lwl.length).trim()
            MusicPlayer.duck(true); unduckLater()
            if (cmd.isEmpty()) { awakeUntil = now + 10_000; JarvisState.status.value = Status.AWAKE; speaker.speak("بله؟"); return }
        } else if (now > awakeUntil) return
        awakeUntil = 0
        busy = true
        thread(name = "jarvis-cmd") {
            try { process(cmd, pcm) } finally { busy = false }
        }
    }

    private fun process(cmd: String, pcm: ByteArray) {
        var reply: String
        try {
            val useAi = Prefs.online(this) && Prefs.key(this).isNotBlank() && Net.online(this)
            if (useAi) {
                JarvisState.status.value = Status.THINKING
                val r = AiBrain.ask(this, pcm, cmd)
                if (r.transcript.isNotBlank()) JarvisState.log.value = "«${r.transcript}»"
                reply = CommandEngine.perform(this, r)
            } else {
                reply = CommandEngine.run(this, cmd)
            }
        } catch (e: Exception) {
            JarvisState.log.value = "هوش مصنوعی در دسترس نبود: ${e.message}"
            reply = try { CommandEngine.run(this, cmd) } catch (e2: Exception) { "نتوانستم انجام بدهم" }
        }
        if (reply.isNotBlank()) speaker.speak(reply) else JarvisState.status.value = Status.LISTENING
    }

    override fun onDestroy() {
        running = false
        if (::speaker.isInitialized) speaker.shutdown()
        JarvisState.status.value = Status.OFF
        super.onDestroy()
    }
}
