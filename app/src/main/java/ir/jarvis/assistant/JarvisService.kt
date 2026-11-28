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
    private lateinit var speaker: Speaker
    private var awakeUntil = 0L
    private val wakeWords = listOf("جارویس", "جاروس", "جارویز", "ژارویس", "مرد آهنی")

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
            while (running) {
                val n = ar.read(buf, 0, buf.size)
                if (n <= 0 || speaker.speaking) continue   // وقتی خودش حرف می‌زند گوش نمی‌دهد
                if (rec.acceptWaveForm(buf, n)) handle(JSONObject(rec.result).optString("text"))
            }
            ar.stop(); ar.release(); rec.close(); model.close()
        } catch (e: Throwable) {
            JarvisState.status.value = Status.ERROR
            JarvisState.log.value = "خطا: ${e.message} (مدل را در assets/model-fa گذاشته‌ای؟)"
        }
    }

    private fun handle(text: String) {
        val t = Persian.normalize(text)
        if (t.isBlank()) return
        JarvisState.log.value = t
        val now = System.currentTimeMillis()
        val wake = wakeWords.firstOrNull { t.contains(it) }
        var cmd = t
        if (wake != null) {
            cmd = t.substringAfter(wake).trim()
            if (cmd.isEmpty()) { awakeUntil = now + 10_000; JarvisState.status.value = Status.AWAKE; speaker.speak("بله؟"); return }
        } else if (now > awakeUntil) return
        awakeUntil = 0
        val reply = try { CommandEngine.run(this, cmd) } catch (e: Exception) { "نتوانستم انجام بدهم" }
        speaker.speak(reply)
    }

    override fun onDestroy() {
        running = false
        if (::speaker.isInitialized) speaker.shutdown()
        JarvisState.status.value = Status.OFF
        super.onDestroy()
    }
}
