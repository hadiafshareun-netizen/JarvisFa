package ir.jarvis.assistant

import android.app.DownloadManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

/**
 * پخش‌کننده موسیقی داخل برنامه.
 * منبع‌ها: Jamendo (آهنگ‌های دارای مجوز آزاد؛ دانلود فقط وقتی خود آهنگ اجازه بدهد) ← پیش‌نمایش iTunes (بدون دانلود)
 * ← برنامه‌های موسیقی نصب‌شده روی گوشی.
 */
object Music {
    /** برای فعال شدن، شناسه رایگان حساب توسعه‌دهنده Jamendo را اینجا بگذار (developer.jamendo.com). */
    private const val JAMENDO_CLIENT_ID = ""

    class Track(
        val title: String, val artist: String, var url: String?,
        val dlUrl: String? = null, val downloadable: Boolean = false, val preview: Boolean = false, val license: String = ""
    )

    val current = MutableStateFlow<Track?>(null)
    val playing = MutableStateFlow(false)
    val loading = MutableStateFlow(false)
    val message = MutableStateFlow("")

    private var mp: MediaPlayer? = null
    private var queue: List<Track> = emptyList()
    private var idx = 0
    @Volatile private var gen = 0
    private var app: Context? = null
    private var focusReq: AudioFocusRequest? = null
    @Volatile private var ducked = false

    private const val UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"

    fun hasTrack(): Boolean = current.value != null

    private fun notifyUpdate() { app?.let { MusicNotifier.update(it, current.value, playing.value) } }

    private fun get(url: String): String {
        val u = URL(url)
        require(u.protocol == "https") { "فقط https مجاز است" }
        val c = u.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 12000
            c.setRequestProperty("User-Agent", UA)
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP " + c.responseCode)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            c.inputStream.use { s ->
                while (out.size() < 1_500_000) {
                    val n = s.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            DataUsage.add(out.size().toLong())
            return out.toString("UTF-8")
        } finally { c.disconnect() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun searchJamendo(q: String): List<Track> {
        if (JAMENDO_CLIENT_ID.isBlank()) return emptyList()
        val j = JSONObject(get("https://api.jamendo.com/v3.0/tracks/?client_id=$JAMENDO_CLIENT_ID&format=json&limit=8&audioformat=mp32&search=" + enc(q)))
        val arr = j.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Track>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val stream = o.optString("audio")
            if (stream.isBlank()) continue
            val dl = o.optString("audiodownload")
            val allowed = o.optBoolean("audiodownload_allowed", false) && dl.isNotBlank()
            out.add(Track(o.optString("name"), o.optString("artist_name"), stream, if (allowed) dl else null, allowed, false, o.optString("license_ccurl")))
        }
        return out
    }

    private fun searchPreview(q: String): List<Track> {
        val j = JSONObject(get("https://itunes.apple.com/search?media=music&limit=5&term=" + enc(q)))
        val arr = j.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Track>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val p = o.optString("previewUrl")
            if (p.isNotBlank()) out.add(Track(o.optString("trackName"), o.optString("artistName"), p, null, false, true))
        }
        return out
    }

    // ---------- فرمان اصلی ----------
    fun playQuery(ctx: Context, query: String): String {
        app = ctx.applicationContext
        val q = query.trim()
        if (q.isEmpty()) {
            return if (hasTrack()) { resume(); "ادامه می‌دهم" } else "کدام آهنگ یا خواننده را پخش کنم؟"
        }
        if (!DataUsage.allowed(ctx)) return "مصرف اینترنت برنامه به حد تنظیم‌شده رسیده است"
        loading.value = true
        message.value = ""
        try {
            val jam = try { searchJamendo(q) } catch (e: Exception) { emptyList() }
            if (jam.isNotEmpty()) {
                queue = jam
                startIndex(0)
                return "در حال پخش " + jam[0].title
            }
            val pv = try { searchPreview(q) } catch (e: Exception) { emptyList() }
            if (pv.isNotEmpty()) {
                queue = pv
                startIndex(0)
                return "فقط پیش‌نمایش سی ثانیه‌ای " + pv[0].title + " پیدا شد و پخش می‌شود"
            }
            return Media.play(ctx, q)
        } finally { loading.value = false }
    }

    // ---------- پخش ----------
    private fun startIndex(i: Int) {
        val ctx = app ?: return
        if (i !in queue.indices) { stop(); return }
        idx = i
        val t = queue[i]
        val my = ++gen
        loading.value = true
        current.value = t
        playing.value = false
        notifyUpdate()
        thread(name = "music-start") {
            try {
                val u = t.url
                if (u == null) {
                    if (my == gen) { message.value = "لینک آهنگ پیدا نشد"; skipOrStop() }
                    return@thread
                }
                if (my != gen) return@thread
                releasePlayer()
                requestFocus(ctx)
                val m = MediaPlayer()
                m.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                m.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK)
                m.setDataSource(u)
                m.setOnPreparedListener {
                    if (my == gen) { it.start(); playing.value = true; loading.value = false; applyVolume(); notifyUpdate() }
                }
                m.setOnCompletionListener { if (my == gen) next() }
                m.setOnErrorListener { _, _, _ ->
                    if (my == gen) { message.value = "پخش این آهنگ ممکن نشد"; skipOrStop() }
                    true
                }
                mp = m
                m.prepareAsync()
            } catch (e: Exception) {
                if (my == gen) { message.value = "خطا در پخش"; skipOrStop() }
            }
        }
    }

    private fun skipOrStop() { if (idx + 1 < queue.size) startIndex(idx + 1) else stop() }

    private fun releasePlayer() {
        try { mp?.stop() } catch (e: Exception) { }
        try { mp?.release() } catch (e: Exception) { }
        mp = null
    }

    private fun requestFocus(ctx: Context) {
        try {
            val am = ctx.getSystemService(AudioManager::class.java)
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener { f -> if (f == AudioManager.AUDIOFOCUS_LOSS) pause() }
                .build()
            focusReq = req
            am.requestAudioFocus(req)
        } catch (e: Exception) { }
    }

    private fun applyVolume() {
        val v = if (ducked) 0.18f else 1f
        try { mp?.setVolume(v, v) } catch (e: Exception) { }
    }

    fun duck(on: Boolean) { if (ducked != on) { ducked = on; applyVolume() } }

    // ---------- کنترل‌ها ----------
    fun toggle(): Boolean {
        val m = mp ?: return false
        return try {
            if (m.isPlaying) { m.pause(); playing.value = false } else { m.start(); playing.value = true }
            notifyUpdate()
            true
        } catch (e: Exception) { false }
    }

    fun pause() { try { mp?.pause() } catch (e: Exception) { }; playing.value = false; notifyUpdate() }
    fun resume() { try { mp?.start(); playing.value = mp != null } catch (e: Exception) { }; notifyUpdate() }

    fun next() { if (idx + 1 < queue.size) startIndex(idx + 1) else message.value = "آهنگ بعدی‌ای نیست" }

    fun prev() {
        val pos = try { mp?.currentPosition ?: 0 } catch (e: Exception) { 0 }
        if (pos > 4000 || idx == 0) { try { mp?.seekTo(0) } catch (e: Exception) { } }
        else startIndex(idx - 1)
    }

    fun stop() {
        gen++
        releasePlayer()
        try { focusReq?.let { app?.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) } } catch (e: Exception) { }
        queue = emptyList()
        current.value = null
        playing.value = false
        loading.value = false
        notifyUpdate()
    }

    // ---------- دانلود (فقط برای آهنگ‌هایی که خودشان اجازه دانلود داده‌اند) ----------
    fun download(ctx: Context): String {
        val t = current.value ?: return "آهنگی در حال پخش نیست"
        if (!t.downloadable) return "این آهنگ اجازه دانلود ندارد"
        val u = t.dlUrl ?: return "لینک دانلود در دسترس نیست"
        return try {
            val base = (t.title.ifBlank { "music" }).replace(Regex("[\\\\/:*?\"<>|]"), "_").take(80)
            val req = DownloadManager.Request(Uri.parse(u))
                .setTitle(t.title)
                .setDescription("دستیار گوشی")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Dastyar/$base.mp3")
                .addRequestHeader("User-Agent", UA)
            ctx.getSystemService(DownloadManager::class.java).enqueue(req)
            "دانلود شروع شد؛ در پوشه Download ذخیره می‌شود"
        } catch (e: Exception) { "دانلود انجام نشد" }
    }
}
