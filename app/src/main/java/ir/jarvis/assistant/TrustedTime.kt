package ir.jarvis.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * ساعت مورد اعتماد برنامه: از سرصفحه Date چند سایت (فقط HTTPS) گرفته می‌شود و با ساعت پایدار
 * SystemClock.elapsedRealtime جلو می‌رود. تغییر ساعت گوشی روی آن اثری ندارد.
 */
object TrustedTime {
    @Volatile private var base = 0L
    @Volatile private var anchor = 0L
    @Volatile var synced = false
        private set

    fun now(): Long = if (synced) base + (SystemClock.elapsedRealtime() - anchor) else System.currentTimeMillis()

    private val hosts = listOf(
        "https://myket.ir", "https://www.digikala.com", "https://www.aparat.com",
        "https://www.google.com", "https://www.cloudflare.com"
    )

    private fun headDate(url: String): Long? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = "HEAD"
            c.connectTimeout = 4000
            c.readTimeout = 4000
            c.instanceFollowRedirects = false
            val t0 = SystemClock.elapsedRealtime()
            c.responseCode
            val d = c.getHeaderFieldDate("Date", 0L)
            val rtt = SystemClock.elapsedRealtime() - t0
            if (d > 0L) d + rtt / 2 else null
        } catch (e: Exception) { null } finally { try { c?.disconnect() } catch (e: Exception) { } }
    }

    /** حداقل یک نمونه لازم است؛ اگر چند نمونه باشد میانه آن‌ها استفاده می‌شود. */
    fun sync(): Boolean {
        val samples = ArrayList<Long>()
        for (h in hosts) {
            headDate(h)?.let { samples.add(it) }
            if (samples.size >= 3) break
        }
        if (samples.isEmpty()) return false
        samples.sort()
        base = samples[samples.size / 2]
        anchor = SystemClock.elapsedRealtime()
        synced = true
        return true
    }
}

enum class GateState { CHECKING, OK, NO_INTERNET }

/** هر بار که برنامه باز می‌شود، اینترنت و ساعت بررسی می‌شود؛ بدون اینترنت برنامه قفل می‌ماند. */
object Gate {
    val state = MutableStateFlow(GateState.CHECKING)
    @Volatile private var running = false

    fun isOpen(): Boolean = state.value == GateState.OK && TrustedTime.synced

    fun check(ctx: Context) {
        if (running) return
        running = true
        state.value = GateState.CHECKING
        val app = ctx.applicationContext
        thread(name = "gate-check") {
            try {
                val end = System.currentTimeMillis() + 7000
                var ok = false
                var spoke = false
                while (System.currentTimeMillis() < end) {
                    val online = Net.online(app)
                    if (online && TrustedTime.sync()) { ok = true; break }
                    if (!online && !spoke) { spoke = true; SpeakerHolder.speakOnce(app, "اینترنت گوشی را روشن کنید") }
                    Thread.sleep(700)
                }
                state.value = if (ok) GateState.OK else GateState.NO_INTERNET
            } finally { running = false }
        }
    }
}

/** یک نمونه مشترک از گوینده برای کل برنامه (صدای آفلاین فقط یک بار بارگذاری می‌شود). */
object SpeakerHolder {
    @Volatile private var inst: Speaker? = null

    fun get(ctx: Context): Speaker {
        inst?.let { return it }
        val app = ctx.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return synchronized(this) { inst ?: Speaker(app).also { inst = it } }
        }
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            synchronized(this) { if (inst == null) inst = Speaker(app) }
            latch.countDown()
        }
        latch.await(4, TimeUnit.SECONDS)
        return inst ?: synchronized(this) { inst ?: Speaker(app).also { inst = it } }
    }

    fun speakOnce(ctx: Context, text: String) {
        thread(name = "speak-once") {
            val s = get(ctx)
            s.awaitReady(8000)
            s.speak(text)
        }
    }
}
