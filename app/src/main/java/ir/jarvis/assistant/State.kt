package ir.jarvis.assistant

import kotlinx.coroutines.flow.MutableStateFlow

enum class Status { OFF, LOADING, LISTENING, AWAKE, THINKING, SPEAKING, ERROR }

object JarvisState {
    val status = MutableStateFlow(Status.OFF)
    val log = MutableStateFlow("")
    @Volatile var wakeRequest = false   // با لمس گوی وسط صفحه true می‌شود
}
