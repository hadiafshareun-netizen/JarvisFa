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
import android.text.Html
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.concurrent.thread

/**
 * پخش‌کننده موسیقی داخل برنامه.
 * جستجو: سایت‌های موسیقی (آدرس پیش‌فرض + آدرس دلخواه در تنظیمات) ← پیش‌نمایش iTunes ← برنامه‌های موسیقی گوشی.
 */
object Music {
    class Track(val title: String, val artist: String, var url: String?, val pageUrl: String?, val preview: Boolean = false)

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

    private val sites = listOf("https://nex1music.ir/?s={q}", "https://download1music.ir/?s={q}")
    private const val UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"

    fun hasTrack(): Boolean = current.value != null

    // ---------- شبکه ----------
    private fun get(url: String, referer: String? = null): String {
        val u = URL(url)
        require(u.protocol == "https") { "فقط https مجاز است" }
        val c = u.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 12000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept-Language", "fa,en;q=0.5")
            if (referer != null) c.setRequestProperty("Referer", referer)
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
            return out.toString("UTF-8")
        } finally { c.disconnect() }
    }

    private fun clean(s: String): String =
        Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()

    /** آدرس‌های دارای حروف فارسی را برای پخش و دانلود درصدگذاری می‌کند. */
    private fun enc(u: String): String {
        if (u.all { it.code < 128 }) return u
        return try {
            val x = URL(u)
            java.net.URI(x.protocol, x.userInfo, x.host, x.port, x.path, x.query, x.ref).toASCIIString()
        } catch (e: Exception) { u }
    }

    // ---------- جستجو در سایت موسیقی ----------
    private fun searchSite(template: String, q: String): List<Track> {
        val url = template.replace("{q}", URLEncoder.encode(q, "UTF-8"))
        val html = get(url)
        val host = URL(url).host
        val qt = Fa.norm(q).split(" ").filter { it.length > 1 }
        val re = Regex("<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val seen = LinkedHashMap<String, String>()
        for (m in re.findAll(html)) {
            val link = try { URL(URL(url), m.groupValues[1].trim()).toString() } catch (e: Exception) { continue }
            val u = try { URL(link) } catch (e: Exception) { continue }
            if (u.host != host) continue
            val path = try { URLDecoder.decode(u.path, "UTF-8") } catch (e: Exception) { u.path }
            if (path.length < 6) continue
            if (listOf("/category/", "/tag/", "/page/", "/author/", "/singers/", "/feed", "/wp-").any { path.contains(it) }) continue
            val text = clean(m.groupValues[2])
            val hay = Fa.norm("$path $text")
            if (qt.isNotEmpty() && qt.count { hay.contains(it) } * 2 < qt.size) continue
            val title = if (text.length >= 4) text else path.trim('/').replace('-', ' ')
            seen.putIfAbsent(link.substringBefore("#"), title)
            if (seen.size >= 6) break
        }
        return seen.map { (l, t) -> Track(t.take(90), "", null, l) }
    }

    private fun resolveMp3(t: Track): String? {
        val page = t.pageUrl ?: return t.url
        val html = get(page, page)
        val all = Regex("https?://[^\"'\\s<>\\\\]+?\\.mp3", RegexOption.IGNORE_CASE)
            .findAll(html).map { it.value.replace("&amp;", "&") }.distinct().toList()
        if (all.isEmpty()) return null
        val pick = all.firstOrNull { it.contains("128") } ?: all[0]
        return pick.replaceFirst("http://", "https://")
    }

    private fun searchPreview(q: String): List<Track> {
        val j = JSONObject(get("https://itunes.apple.com/search?media=music&limit=5&term=" + URLEncoder.encode(q, "UTF-8")))
        val arr = j.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Track>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val p = o.optString("previewUrl")
            if (p.isNotBlank()) out.add(Track(o.optString("trackName"), o.optString("artistName"), p, null, true))
        }
        return out
    }

    // ---------- فرمان اصلی: آهنگ را پیدا و پخش کن ----------
    fun playQuery(ctx: Context, query: String): String {
        app = ctx.applicationContext
        val q = query.trim()
        if (q.isEmpty()) {
            return if (hasTrack()) { resume(); "ادامه می‌دهم" } else "کدام آهنگ یا خواننده را پخش کنم؟"
        }
        loading.value = true
        message.value = ""
        try {
            val custom = AppPrefs.site(ctx).trim()
            val templates = listOfNotNull(custom.takeIf { it.startsWith("https://") && it.contains("{q}") }) + sites
            for (tpl in templates) {
                val cands = try { searchSite(tpl, q) } catch (e: Exception) { emptyList() }
                for ((i, t) in cands.take(3).withIndex()) {
                    val mp3 = try { resolveMp3(t) } catch (e: Exception) { null } ?: continue
                    t.url = mp3
                    queue = cands.drop(i)
                    startIndex(0)
                    return "در حال پخش " + t.title
                }
            }
            val pv = try { searchPreview(q) } catch (e: Exception) { emptyList() }
            if (pv.isNotEmpty()) {
                queue = pv
                startIndex(0)
                return "در سایت‌ها پیدا نشد. فقط پیش‌نمایش سی ثانیه‌ای " + pv[0].title + " را پخش می‌کنم"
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
        thread(name = "music-start") {
            try {
                if (t.url == null) t.url = resolveMp3(t)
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
                m.setDataSource(enc(u))
                m.setOnPreparedListener {
                    if (my == gen) { it.start(); playing.value = true; loading.value = false; applyVolume() }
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

    private fun skipOrStop() {
        if (idx + 1 < queue.size) startIndex(idx + 1) else stop()
    }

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

    /** وقتی دستیار گوش می‌دهد یا حرف می‌زند، صدای موسیقی کم می‌شود. */
    fun duck(on: Boolean) {
        if (ducked != on) { ducked = on; applyVolume() }
    }

    // ---------- کنترل‌ها ----------
    fun toggle(): Boolean {
        val m = mp ?: return false
        return try {
            if (m.isPlaying) { m.pause(); playing.value = false } else { m.start(); playing.value = true }
            true
        } catch (e: Exception) { false }
    }

    fun pause() { try { mp?.pause() } catch (e: Exception) { }; playing.value = false }
    fun resume() { try { mp?.start(); playing.value = mp != null } catch (e: Exception) { } }

    fun next() {
        if (idx + 1 < queue.size) startIndex(idx + 1) else message.value = "آهنگ بعدی‌ای نیست"
    }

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
    }

    // ---------- دانلود ----------
    fun download(ctx: Context): String {
        val t = current.value ?: return "آهنگی در حال پخش نیست"
        val u = t.url ?: return "لینک آهنگ آماده نیست"
        return try {
            val ext = if (t.preview) ".m4a" else ".mp3"
            val base = (t.title.ifBlank { "music" }).replace(Regex("[\\\\/:*?\"<>|]"), "_").take(80)
            val req = DownloadManager.Request(Uri.parse(enc(u)))
                .setTitle(t.title)
                .setDescription("دستیار گوشی")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Dastyar/" + base + ext)
                .addRequestHeader("User-Agent", UA)
            t.pageUrl?.let { req.addRequestHeader("Referer", it) }
            ctx.getSystemService(DownloadManager::class.java).enqueue(req)
            "دانلود شروع شد؛ در پوشه Download ذخیره می‌شود"
        } catch (e: Exception) { "دانلود انجام نشد" }
    }
}
