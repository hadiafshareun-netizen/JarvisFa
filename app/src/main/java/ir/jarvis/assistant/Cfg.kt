package ir.jarvis.assistant

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** ذخیره رمزنگاری‌شده (کلید داخل Android Keystore) برای مقدارهای حساس مثل کلید API. */
object SecureStore {
    private const val ALIAS = "dastyar_secure_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return kg.generateKey()
    }

    fun put(ctx: Context, name: String, value: String) {
        if (value.isEmpty()) { AppPrefs.setStr(ctx, "sec_$name", ""); return }
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            val enc = c.doFinal(value.toByteArray())
            AppPrefs.setStr(ctx, "sec_$name", Base64.encodeToString(c.iv + enc, Base64.NO_WRAP))
        } catch (e: Exception) { }
    }

    fun get(ctx: Context, name: String): String {
        val s = AppPrefs.str(ctx, "sec_$name")
        if (s.isEmpty()) return ""
        return try {
            val raw = Base64.decode(s, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            String(c.doFinal(raw, 12, raw.size - 12))
        } catch (e: Exception) { "" }
    }
}

/** تنظیمات کاربر. */
object Cfg {
    fun aiOnline(ctx: Context): Boolean = AppPrefs.str(ctx, "ai_mode") == "online"
    fun setAiOnline(ctx: Context, v: Boolean) { AppPrefs.setStr(ctx, "ai_mode", if (v) "online" else "offline") }
    fun aiModel(ctx: Context): String = AppPrefs.str(ctx, "ai_model").ifBlank { "claude-haiku-5-5" }
    fun setAiModel(ctx: Context, v: String) { AppPrefs.setStr(ctx, "ai_model", v.trim()) }
    fun aiKey(ctx: Context): String = SecureStore.get(ctx, "ai_key")
    fun setAiKey(ctx: Context, v: String) { SecureStore.put(ctx, "ai_key", v.trim()) }
    fun aiReady(ctx: Context): Boolean = aiOnline(ctx) && aiKey(ctx).isNotBlank()

    fun tapMode(ctx: Context): Boolean = AppPrefs.str(ctx, "listen") == "tap"
    fun setTapMode(ctx: Context, v: Boolean) { AppPrefs.setStr(ctx, "listen", if (v) "tap" else "always") }
    fun single(ctx: Context): Boolean = AppPrefs.str(ctx, "single") == "1"
    fun setSingle(ctx: Context, v: Boolean) { AppPrefs.setStr(ctx, "single", if (v) "1" else "0") }

    fun wifiOnly(ctx: Context): Boolean = AppPrefs.str(ctx, "wifi_only") == "1"
    fun setWifiOnly(ctx: Context, v: Boolean) { AppPrefs.setStr(ctx, "wifi_only", if (v) "1" else "0") }
    fun limitMb(ctx: Context): Int = AppPrefs.str(ctx, "limit_mb").toIntOrNull() ?: 0
    fun setLimitMb(ctx: Context, v: Int) { AppPrefs.setStr(ctx, "limit_mb", v.coerceAtLeast(0).toString()) }

    fun atSim(ctx: Context): Int = AppPrefs.str(ctx, "at_sim").toIntOrNull() ?: 0
    fun setAtSim(ctx: Context, v: Int) { AppPrefs.setStr(ctx, "at_sim", v.toString()) }
}

/** شمارش مصرف اینترنت روزانه (پاسخ‌های وب و هوش آنلاین؛ پخش آنلاین موسیقی شمرده نمی‌شود). */
object DataUsage {
    @Volatile private var app: Context? = null
    fun init(ctx: Context) { app = ctx.applicationContext }

    private fun day(): Long = TrustedTime.now() / 86_400_000L

    fun usedBytes(ctx: Context): Long {
        val p = AppPrefs.str(ctx, "du").split(":")
        return if (p.size == 2 && p[0].toLongOrNull() == day()) p[1].toLongOrNull() ?: 0L else 0L
    }

    fun add(bytes: Long) {
        val c = app ?: return
        AppPrefs.setStr(c, "du", day().toString() + ":" + (usedBytes(c) + bytes))
    }

    private fun onWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val n = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    fun allowed(ctx: Context): Boolean {
        if (Cfg.wifiOnly(ctx) && !onWifi(ctx)) return false
        val lim = Cfg.limitMb(ctx)
        return lim <= 0 || usedBytes(ctx) < lim * 1_000_000L
    }
}
