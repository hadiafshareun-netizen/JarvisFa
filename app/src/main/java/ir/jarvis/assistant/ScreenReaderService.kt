package ir.jarvis.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ScreenReaderService : AccessibilityService() {
    companion object { @Volatile var instance: ScreenReaderService? = null }
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun readScreen(): String {
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder(); walk(root, sb); return sb.toString()
    }
    private fun walk(n: AccessibilityNodeInfo, sb: StringBuilder) {
        val t = n.text ?: n.contentDescription
        if (!t.isNullOrBlank()) sb.append(t).append("، ")
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, sb) }
    }
}
