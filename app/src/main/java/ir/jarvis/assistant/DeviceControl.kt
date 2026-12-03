package ir.jarvis.assistant

import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.provider.Settings
import android.telephony.TelephonyManager

/** وای‌فای، اینترنت همراه، بلوتوث و حالت بی‌صدا. */
object DeviceControl {
    enum class Toggle(val fa: String, val keys: List<String>) {
        WIFI("وای‌فای", listOf("wi-fi", "wifi", "وای‌فای", "وای فای", "وایفای")),
        BLUETOOTH("بلوتوث", listOf("bluetooth", "بلوتوث")),
        DATA("اینترنت همراه", listOf("mobile data", "cellular", "اینترنت همراه", "داده همراه", "داده"))
    }

    private fun state(ctx: Context, t: Toggle): Boolean? = try {
        when (t) {
            Toggle.WIFI -> ctx.getSystemService(WifiManager::class.java)?.isWifiEnabled
            Toggle.BLUETOOTH -> ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled
            Toggle.DATA -> ctx.getSystemService(TelephonyManager::class.java)?.isDataEnabled
        }
    } catch (e: Throwable) { null }

    private fun openPanel(ctx: Context, t: Toggle) {
        val i = if (t == Toggle.BLUETOOTH) Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        else Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
    }

    fun set(ctx: Context, t: Toggle, on: Boolean): String {
        if (!Security.unlocked(ctx)) return "گوشی قفل است. اول قفل را باز کن"
        val word = if (on) "روشن" else "خاموش"
        if (state(ctx, t) == on) return t.fa + " از قبل " + word + " است"
        val svc = ScreenReaderService.instance
        if (svc != null && svc.toggleQuickTile(t.keys)) {
            Thread.sleep(1200)
            val now = state(ctx, t)
            if (now == null || now == on) return t.fa + " " + word + " شد"
        }
        openPanel(ctx, t)
        return "نتوانستم خودکار انجام بدهم؛ صفحه تنظیمات " + t.fa + " را باز کردم"
    }

    fun silent(ctx: Context, on: Boolean): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return try {
            if (on) {
                if (nm.isNotificationPolicyAccessGranted) { am.ringerMode = AudioManager.RINGER_MODE_SILENT; "حالت بی‌صدا فعال شد" }
                else { am.ringerMode = AudioManager.RINGER_MODE_VIBRATE; "حالت لرزش فعال شد. برای بی‌صدای کامل، در تنظیمات دستیار اجازه مزاحم نشوید را بده" }
            } else {
                am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                "از حالت بی‌صدا خارج شد"
            }
        } catch (e: Exception) { "تغییر حالت صدا ممکن نشد" }
    }
}
