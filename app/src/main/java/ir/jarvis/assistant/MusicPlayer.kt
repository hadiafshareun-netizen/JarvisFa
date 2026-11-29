package ir.jarvis.assistant

import android.Manifest
import android.app.SearchManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import android.view.KeyEvent
import java.net.URLEncoder

object MusicPlayer {
    data class Track(val uri: Uri, val title: String, val artist: String)

    private var mp: MediaPlayer? = null
    private var queue: List<Track> = emptyList()
    private var idx = 0
    private var errors = 0
    private var app: Context? = null

    private val onlineApps = listOf(
        "com.spotify.music" to "اسپاتیفای",
        "com.google.android.apps.youtube.music" to "یوتیوب موزیک",
        "deezer.android.app" to "دیزر",
        "com.anghami" to "انغامی"
    )

    private fun norm(s: String) = Persian.normalize(s).lowercase()

    private fun hasPerm(ctx: Context): Boolean {
        val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        return ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    }

    fun search(ctx: Context, queries: List<String>): List<Track> {
        if (!hasPerm(ctx)) return emptyList()
        val qs = queries.map { norm(it) }.filter { it.isNotBlank() }
        val out = mutableListOf<Track>()
        val proj = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM)
        ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, null)?.use { c ->
            while (c.moveToNext()) {
                val title = c.getString(1) ?: ""; val artist = c.getString(2) ?: ""; val album = c.getString(3) ?: ""
                val hay = norm("$title $artist $album")
                val ok = qs.isEmpty() || qs.any { q ->
                    val tk = q.split(" ").filter { it.length > 1 }
                    hay.contains(q) || (tk.isNotEmpty() && tk.all { hay.contains(it) })
                }
                if (ok) out += Track(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0)), title, artist)
            }
        }
        return out
    }

    private fun stopPlayer() {
        try { mp?.stop() } catch (e: Exception) {}
        try { mp?.release() } catch (e: Exception) {}
        mp = null
    }

    private fun startCurrent() {
        val ctx = app ?: return
        if (queue.isEmpty()) return
        stopPlayer()
        val t = queue[idx % queue.size]
        try {
            val m = MediaPlayer()
            m.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            m.setDataSource(ctx, t.uri)
            m.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK)
            m.setOnPreparedListener { errors = 0; it.start() }
            m.setOnCompletionListener { nextLocal() }
            m.setOnErrorListener { _, _, _ -> if (++errors <= queue.size) nextLocal(); true }
            m.prepareAsync()
            mp = m
        } catch (e: Exception) { if (++errors <= queue.size) nextLocal() }
    }

    private fun nextLocal() { idx++; startCurrent() }

    private fun startQueue(ctx: Context, list: List<Track>) {
        app = ctx.applicationContext; queue = list; idx = 0; errors = 0; startCurrent()
    }

    private val builtIn get() = mp != null && queue.isNotEmpty()

    fun mediaKey(ctx: Context, code: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    fun pause(ctx: Context) {
        if (builtIn) { try { mp?.pause() } catch (e: Exception) {} }
        else mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE)
    }
    fun resume(ctx: Context) {
        if (builtIn) { try { mp?.start() } catch (e: Exception) {} }
        else mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
    }
    fun next(ctx: Context) {
        if (builtIn) nextLocal() else mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
    }
    fun prev(ctx: Context) {
        if (builtIn) { idx = maxOf(0, idx - 1); startCurrent() }
        else mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    /** هنگام صحبت کردن صدای موسیقی داخلی کم می‌شود. */
    fun duck(on: Boolean) { try { val v = if (on) 0.2f else 1f; mp?.setVolume(v, v) } catch (e: Exception) {} }

    fun play(ctx: Context, q: String, qEn: String): String {
        val local = search(ctx, listOf(q, qEn))
        val blank = q.isBlank() && qEn.isBlank()
        if (local.isNotEmpty()) {
            startQueue(ctx, if (blank) local.shuffled() else local)
            return if (blank) "پخش می‌کنم" else "از حافظه گوشی پخش می‌کنم، ${local.first().title}"
        }
        if (blank) {
            mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
            Thread.sleep(1500)
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return if (am.isMusicActive) "پخش شد"
            else "پخش‌کننده‌ای فعال نیست. اسم خواننده یا آهنگ را بگو، یا اجازه دسترسی به موسیقی گوشی را بده"
        }
        return if (Net.online(ctx)) playOnline(ctx, if (qEn.isNotBlank()) qEn else q)
        else "این آهنگ در گوشی نیست و اینترنت هم وصل نیست"
    }

    private fun playOnline(ctx: Context, query: String): String {
        val pm = ctx.packageManager
        fun mk(pkg: String?) = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(SearchManager.QUERY, query)
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            if (pkg != null) setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            for ((pkg, name) in onlineApps) {
                val i = mk(pkg)
                if (i.resolveActivity(pm) != null) { ctx.startActivity(i); return "در $name دنبال $query می‌گردم و پخش می‌کنم" }
            }
            val any = mk(null)
            if (any.resolveActivity(pm) != null) { ctx.startActivity(any); return "$query را پخش می‌کنم" }
            val yt = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8")))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(yt)
            return "برنامه موسیقی پیدا نشد، نتایج یوتیوب برای $query را باز کردم"
        } catch (e: Exception) {
            return "نتوانستم برنامه را باز کنم. اجازه نمایش روی برنامه‌ها را بده"
        }
    }
}
