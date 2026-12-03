package ir.jarvis.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ScreenReaderService : AccessibilityService() {
    companion object { @Volatile var instance: ScreenReaderService? = null }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private class Piece(val text: String, val r: Rect)

    /** متن‌های قابل‌دیدن صفحه را به ترتیب خواندن (راست به چپ برای فارسی) برمی‌گرداند. */
    fun readScreen(): String {
        val root = rootInActiveWindow ?: return ""
        val out = ArrayList<Piece>()
        collect(root, out, 0)
        if (out.isEmpty()) return ""
        val rtl = out.count { p -> p.text.any { it in '\u0600'..'\u06FF' } } * 2 >= out.size
        val sorted = out.sortedWith(compareBy<Piece>({ it.r.top / 60 }, { if (rtl) -it.r.right else it.r.left }))
        val sb = StringBuilder()
        var last = ""
        for (p in sorted) {
            val t = p.text.trim()
            if (t.isEmpty() || t == last) continue
            sb.append(t).append(". ")
            last = t
        }
        return sb.toString()
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<Piece>, depth: Int) {
        if (depth > 40 || !n.isVisibleToUser || n.isPassword) return
        val t = n.text?.toString() ?: n.contentDescription?.toString()
        if (!t.isNullOrBlank()) { val r = Rect(); n.getBoundsInScreen(r); out.add(Piece(t, r)) }
        for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, out, depth + 1) }
    }

    private fun find(n: AccessibilityNodeInfo, pred: (AccessibilityNodeInfo) -> Boolean, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 40) return null
        if (pred(n)) return n
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val f = find(c, pred, depth + 1)
            if (f != null) return f
        }
        return null
    }

    private fun click(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n
        var d = 0
        while (c != null && d < 6) {
            if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            c = c.parent
            d++
        }
        return false
    }

    private val sendWords = setOf("send", "ارسال", "ارسال پیام")

    private fun isSend(x: AccessibilityNodeInfo): Boolean {
        val id = x.viewIdResourceName ?: ""
        if (id.endsWith(":id/send") || id.endsWith(":id/send_button")) return x.isEnabled
        val d = (x.contentDescription ?: x.text)?.toString()?.trim()?.lowercase() ?: return false
        return d in sendWords && x.isEnabled
    }

    /** اگر contactName داده شود اول آن مخاطب را انتخاب می‌کند، بعد دکمه ارسال را می‌زند. */
    fun autoSend(contactName: String?, timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        var picked = contactName == null
        val want = contactName?.let { Fa.norm(it) }
        while (System.currentTimeMillis() < end) {
            Thread.sleep(600)
            val root = rootInActiveWindow ?: continue
            if (!picked) {
                val n = find(root, { x ->
                    val t = (x.text ?: x.contentDescription)?.toString()
                    t != null && want != null && Fa.norm(t).contains(want)
                })
                if (n != null && click(n)) picked = true
            } else {
                val s = find(root, { x -> isSend(x) })
                if (s != null && click(s)) return true
            }
        }
        return false
    }

    fun global(action: Int): Boolean = performGlobalAction(action)

    /** پنل تنظیمات سریع را باز می‌کند و کاشی‌ای را که نامش شامل یکی از کلمات باشد می‌زند. */
    fun toggleQuickTile(keys: List<String>): Boolean {
        performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        Thread.sleep(900)
        val end = System.currentTimeMillis() + 4500
        var done = false
        while (System.currentTimeMillis() < end && !done) {
            val roots = ArrayList<AccessibilityNodeInfo>()
            try { windows.forEach { w -> w.root?.let { roots.add(it) } } } catch (e: Exception) { }
            rootInActiveWindow?.let { roots.add(it) }
            for (root in roots) {
                val n = find(root, { x ->
                    val t = ((x.contentDescription ?: x.text)?.toString() ?: "").lowercase()
                    t.isNotEmpty() && keys.any { k -> t.contains(k.lowercase()) }
                })
                if (n != null && click(n)) { done = true; break }
            }
            if (!done) Thread.sleep(400)
        }
        Thread.sleep(400)
        performGlobalAction(GLOBAL_ACTION_BACK)
        return done
    }
}
