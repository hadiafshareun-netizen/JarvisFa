package ir.jarvis.assistant

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

enum class Status { OFF, LOADING, LISTENING, AWAKE, THINKING, SPEAKING, ERROR }

data class ChatMsg(val fromUser: Boolean, val text: String, val voice: Boolean, val t: Long = System.currentTimeMillis())

object JarvisState {
    val status = MutableStateFlow(Status.OFF)
    val log = MutableStateFlow("")
    val ttsOk = MutableStateFlow<Boolean?>(null)
    val voice = MutableStateFlow("")
    val femaleOk = MutableStateFlow<Boolean?>(null)
    val understood = MutableStateFlow(0L)   // زمان آخرین دستور فهمیده‌شده
    val confused = MutableStateFlow(0L)     // زمان آخرین «متوجه نشدم»
    @Volatile var sayRequest: String? = null
    @Volatile var wakeRequest = false
    @Volatile var stopRequest = false
}

/** تاریخچه گفتگو فقط در حافظه می‌ماند و جایی ذخیره نمی‌شود. */
object ChatLog {
    val msgs = MutableStateFlow<List<ChatMsg>>(emptyList())
    fun add(m: ChatMsg) { msgs.value = (msgs.value + m).takeLast(200) }
    fun clear() { msgs.value = emptyList() }
}

object AppPrefs {
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("assistant", Context.MODE_PRIVATE)
    fun female(ctx: Context): Boolean = sp(ctx).getBoolean("female", false)
    fun setFemale(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("female", v).apply() }
    fun site(ctx: Context): String = sp(ctx).getString("site", "") ?: ""
    fun setSite(ctx: Context, v: String) { sp(ctx).edit().putString("site", v).apply() }
    fun str(ctx: Context, k: String): String = sp(ctx).getString(k, "") ?: ""
    fun setStr(ctx: Context, k: String, v: String) { sp(ctx).edit().putString(k, v).apply() }
    fun focus(ctx: Context): Boolean = sp(ctx).getBoolean("focus", true)
    fun setFocus(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("focus", v).apply() }
    fun eco(ctx: Context): Boolean = sp(ctx).getBoolean("eco", true)
    fun setEco(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("eco", v).apply() }
}
