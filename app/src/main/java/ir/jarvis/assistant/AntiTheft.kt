package ir.jarvis.assistant

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.provider.Telephony as AndroidTelephony
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * ضد سرقت: وقتی از «شماره فرستنده» پیامکی شامل کد هشت‌رقمی مخصوص این گوشی برسد،
 * گوشی قفل می‌شود، تلاش می‌کند موقعیت مکانی و اینترنت را روشن کند و هر ۵ دقیقه موقعیت را
 * با پیامک برای «شماره دریافت موقعیت» می‌فرستد. پیام «پیدا شد» + کد، ردیابی را متوقف می‌کند.
 */
object AntiTheft {
    private fun on(ctx: Context) = AppPrefs.str(ctx, "at_on") == "1"
    fun isEnabled(ctx: Context): Boolean = on(ctx)
    fun setEnabled(ctx: Context, v: Boolean) { AppPrefs.setStr(ctx, "at_on", if (v) "1" else "0") }
    fun isStolen(ctx: Context): Boolean = AppPrefs.str(ctx, "at_stolen") == "1"
    private fun setStolen(ctx: Context, v: Boolean) { AppPrefs.setStr(ctx, "at_stolen", if (v) "1" else "0") }

    fun triggerNumber(ctx: Context): String = AppPrefs.str(ctx, "at_trig")
    fun setTriggerNumber(ctx: Context, v: String) { AppPrefs.setStr(ctx, "at_trig", v.trim()) }
    fun reportNumber(ctx: Context): String = AppPrefs.str(ctx, "at_rep")
    fun setReportNumber(ctx: Context, v: String) { AppPrefs.setStr(ctx, "at_rep", v.trim()) }

    /** کد هشت‌رقمی همیشگی این گوشی (از شناسه گوشی ساخته می‌شود). */
    fun deviceCode(ctx: Context): String {
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        val h = MessageDigest.getInstance("SHA-256").digest(("dastyar-goshi|" + id).toByteArray())
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (h[i].toLong() and 0xFF)
        v = v and Long.MAX_VALUE
        return String.format(Locale.US, "%08d", v % 100_000_000L)
    }

    private fun same(a: String, b: String): Boolean {
        val x = a.filter { it.isDigit() }.takeLast(10)
        val y = b.filter { it.isDigit() }.takeLast(10)
        return x.isNotEmpty() && x == y
    }

    // ---------- وضعیت مجوزها ----------
    private fun granted(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun adminActive(ctx: Context): Boolean = try {
        ctx.getSystemService(DevicePolicyManager::class.java).isAdminActive(ComponentName(ctx, AdminReceiver::class.java))
    } catch (e: Exception) { false }
    fun hasSms(ctx: Context) = granted(ctx, "android.permission.RECEIVE_SMS") && granted(ctx, "android.permission.SEND_SMS")
    fun hasLocation(ctx: Context) = granted(ctx, "android.permission.ACCESS_FINE_LOCATION")
    fun hasBackgroundLocation(ctx: Context) =
        if (Build.VERSION.SDK_INT >= 29) granted(ctx, "android.permission.ACCESS_BACKGROUND_LOCATION") else hasLocation(ctx)
    fun canExactAlarm(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() else true

    // ---------- دریافت پیامک ----------
    fun onSms(ctx: Context, from: String, body: String) {
        if (!on(ctx)) return
        if (!same(from, triggerNumber(ctx))) return
        val b = Fa.norm(body)
        if (!b.contains(deviceCode(ctx))) return
        if (b.contains("پیدا شد") || b.contains("پیداشد")) found(ctx) else startTheftMode(ctx)
    }

    private fun send(ctx: Context, to: String, text: String) {
        if (to.isBlank()) return
        try { Telephony.sms(ctx, to, text, Cfg.atSim(ctx).takeIf { it > 0 }) } catch (e: Exception) { }
    }

    // ---------- حالت سرقت ----------
    fun startTheftMode(ctx: Context) {
        if (isStolen(ctx)) return
        setStolen(ctx, true)
        try { ctx.stopService(Intent(ctx, JarvisService::class.java)) } catch (e: Exception) { }
        Music.stop()
        JarvisState.status.value = Status.OFF

        val (locOk, netOk) = enableLocationAndInternet(ctx)
        val locked = lockScreen(ctx)
        val sb = StringBuilder("ضد سرقت فعال شد. ")
        sb.append(if (locked) "گوشی قفل شد. " else "نتوانستم گوشی را قفل کنم (دسترسی مدیر دستگاه لازم است). ")
        if (!netOk || !locOk) {
            sb.append("نتوانستم ")
            sb.append(listOfNotNull(if (!netOk) "اینترنت" else null, if (!locOk) "موقعیت مکانی" else null).joinToString(" و "))
            sb.append(" را روشن کنم.")
        }
        send(ctx, reportNumber(ctx), sb.toString())
        sendLocation(ctx)
        scheduleNext(ctx)
    }

    fun found(ctx: Context) {
        if (!isStolen(ctx)) return
        setStolen(ctx, false)
        cancelAlarm(ctx)
        send(ctx, reportNumber(ctx), "پیدا شد؛ ردیابی متوقف شد.")
    }

    /** پایان حالت سرقت از داخل برنامه با وارد کردن کد. */
    fun foundWithCode(ctx: Context, code: String): Boolean {
        if (Fa.norm(code).trim() != deviceCode(ctx)) return false
        found(ctx)
        return true
    }

    /** بعد از روشن شدن دوباره گوشی. */
    fun resume(ctx: Context) {
        if (!isStolen(ctx)) return
        lockScreen(ctx)
        scheduleNext(ctx, 60_000L)
    }

    fun tick(ctx: Context) {
        if (!isStolen(ctx)) return
        sendLocation(ctx)
        scheduleNext(ctx)
    }

    // ---------- موقعیت ----------
    private fun sendLocation(ctx: Context) {
        val to = reportNumber(ctx)
        if (to.isBlank()) return
        val pm = ctx.getSystemService(PowerManager::class.java)
        val wl = try { pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dastyar:antitheft").also { it.acquire(40_000L) } } catch (e: Exception) { null }
        try {
            val loc = Locator.get(ctx, 12_000)
            val time = SimpleDateFormat("HH:mm", Locale.US).format(Date())
            val text = if (loc != null)
                String.format(Locale.US, "موقعیت گوشی (%s): https://maps.google.com/?q=%.6f,%.6f دقت %d متر", time, loc.latitude, loc.longitude, loc.accuracy.toInt())
            else "موقعیت مکانی گوشی در دسترس نیست (%s)".format(time)
            send(ctx, to, text)
        } finally { try { wl?.release() } catch (e: Exception) { } }
    }

    private fun alarmIntent(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(ctx, 77, Intent(ctx, AlarmReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun scheduleNext(ctx: Context, delayMs: Long = 5 * 60_000L) {
        try {
            val am = ctx.getSystemService(AlarmManager::class.java)
            val at = System.currentTimeMillis() + delayMs
            if (canExactAlarm(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(ctx))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(ctx))
        } catch (e: Exception) { }
    }

    private fun cancelAlarm(ctx: Context) {
        try { ctx.getSystemService(AlarmManager::class.java).cancel(alarmIntent(ctx)) } catch (e: Exception) { }
    }

    // ---------- قفل ----------
    fun lockScreen(ctx: Context): Boolean = try {
        val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
        if (dpm.isAdminActive(ComponentName(ctx, AdminReceiver::class.java))) { dpm.lockNow(); true } else false
    } catch (e: Exception) { false }

    // ---------- روشن کردن موقعیت مکانی و اینترنت (تا حد ممکن) ----------
    private fun locationOn(ctx: Context): Boolean = try {
        ctx.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
    } catch (e: Throwable) { false }

    fun enableLocationAndInternet(ctx: Context): Pair<Boolean, Boolean> {
        val svc = ScreenReaderService.instance
        if (!locationOn(ctx)) {
            // با مجوز ویژه (که یک بار با adb داده می‌شود) مستقیم روشن می‌شود
            try {
                if (granted(ctx, "android.permission.WRITE_SECURE_SETTINGS"))
                    Settings.Secure.putInt(ctx.contentResolver, "location_mode", 3)
            } catch (e: Throwable) { }
            if (!locationOn(ctx) && svc != null) {
                svc.toggleQuickTile(listOf("location", "موقعیت", "مکان", "gps"))
                Thread.sleep(1500)
            }
        }
        if (!Net.online(ctx) && svc != null) {
            if (DeviceControl.state(ctx, DeviceControl.Toggle.DATA) == false) {
                svc.toggleQuickTile(DeviceControl.Toggle.DATA.keys); Thread.sleep(2500)
            }
            if (!Net.online(ctx) && DeviceControl.state(ctx, DeviceControl.Toggle.WIFI) == false) {
                svc.toggleQuickTile(DeviceControl.Toggle.WIFI.keys); Thread.sleep(2500)
            }
        }
        return locationOn(ctx) to Net.online(ctx)
    }
}

@SuppressLint("MissingPermission")
object Locator {
    fun get(ctx: Context, timeoutMs: Long): Location? {
        if (ctx.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) return null
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { try { lm.isProviderEnabled(it) } catch (e: Exception) { false } }
        if (providers.isEmpty()) return null
        val best = AtomicReference<Location?>(null)
        val latch = CountDownLatch(1)
        if (Build.VERSION.SDK_INT >= 30) {
            for (p in providers) {
                try {
                    lm.getCurrentLocation(p, null, ctx.mainExecutor) { loc ->
                        if (loc != null) {
                            val cur = best.get()
                            if (cur == null || loc.accuracy < cur.accuracy) best.set(loc)
                            latch.countDown()
                        }
                    }
                } catch (e: Exception) { }
            }
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }
        return best.get() ?: providers.mapNotNull { try { lm.getLastKnownLocation(it) } catch (e: Exception) { null } }.maxByOrNull { it.time }
    }
}

class AdminReceiver : DeviceAdminReceiver()

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != AndroidTelephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val msgs = AndroidTelephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val from = msgs.firstOrNull()?.originatingAddress ?: return
        val body = msgs.joinToString("") { it.messageBody ?: "" }
        val pr = goAsync()
        Thread { try { AntiTheft.onSms(ctx.applicationContext, from, body) } finally { pr.finish() } }.start()
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pr = goAsync()
        Thread { try { AntiTheft.tick(ctx.applicationContext) } finally { pr.finish() } }.start()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pr = goAsync()
        Thread { try { AntiTheft.resume(ctx.applicationContext) } finally { pr.finish() } }.start()
    }
}
