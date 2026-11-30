package ir.jarvis.assistant

import kotlinx.coroutines.flow.MutableStateFlow

enum class Status { OFF, LOADING, LISTENING, AWAKE, THINKING, SPEAKING, ERROR }

data class ChatMsg(val fromUser: Boolean, val text: String, val voice: Boolean, val t: Long = System.currentTimeMillis())

object JarvisState {
    val status = MutableStateFlow(Status.OFF)
    val log = MutableStateFlow("")
    val ttsOk = MutableStateFlow<Boolean?>(null)
    val voice = MutableStateFlow("")
    @Volatile var wakeRequest = false
    @Volatile var stopRequest = false
}

/** تاریخچه گفتگو فقط در حافظه می‌ماند و جایی ذخیره نمی‌شود. */
object ChatLog {
    val msgs = MutableStateFlow<List<ChatMsg>>(emptyList())
    fun add(m: ChatMsg) { msgs.value = (msgs.value + m).takeLast(200) }
    fun clear() { msgs.value = emptyList() }
}
