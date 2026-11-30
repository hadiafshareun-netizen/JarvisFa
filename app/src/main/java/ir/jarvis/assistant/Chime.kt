package ir.jarvis.assistant

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/** صدای خیلی کوتاه دو نتی هنگام بیدار شدن (حدود ۱۴۰ میلی‌ثانیه). */
object Chime {
    fun play() {
        Thread {
            try {
                val sr = 22050
                val n = (sr * 0.07).toInt()
                val freqs = intArrayOf(700, 1050)
                val data = ShortArray(n * 2)
                for (k in 0..1) for (i in 0 until n) {
                    val env = minOf(1f, i / 150f, (n - i) / 150f)
                    data[k * n + i] = (Math.sin(2.0 * Math.PI * freqs[k] * i / sr) * env * 11000).toInt().toShort()
                }
                val at = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(data.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC).build()
                at.write(data, 0, data.size)
                at.play()
                Thread.sleep(200)
                at.release()
            } catch (e: Exception) { }
        }.start()
    }
}
