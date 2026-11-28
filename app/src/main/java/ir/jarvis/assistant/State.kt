package ir.jarvis.assistant

import kotlinx.coroutines.flow.MutableStateFlow

enum class Status { OFF, LOADING, LISTENING, AWAKE, SPEAKING, ERROR }

object JarvisState {
    val status = MutableStateFlow(Status.OFF)
    val log = MutableStateFlow("")
}
