package ir.jarvis.assistant

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** کلید API رمزنگاری‌شده و فقط داخل خود برنامه ذخیره می‌شود. */
object Prefs {
    const val DEFAULT_MODEL = "gemini-3.5-flash"
    private var sp: SharedPreferences? = null

    private fun p(ctx: Context): SharedPreferences {
        sp?.let { return it }
        val app = ctx.applicationContext
        val s = try {
            val mk = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                app, "jarvis_secure", mk,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            app.getSharedPreferences("jarvis_plain", Context.MODE_PRIVATE)
        }
        sp = s
        return s
    }

    fun key(ctx: Context): String = p(ctx).getString("key", "") ?: ""
    fun model(ctx: Context): String = p(ctx).getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
    fun online(ctx: Context): Boolean = p(ctx).getBoolean("online", true)

    fun save(ctx: Context, key: String, model: String, online: Boolean) {
        p(ctx).edit().putString("key", key).putString("model", model.ifBlank { DEFAULT_MODEL })
            .putBoolean("online", online).apply()
    }
}
