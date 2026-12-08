package ir.jarvis.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** هوش آنلاین (Claude) با کلید API خود کاربر. فقط وقتی کاربر فعالش کرده باشد استفاده می‌شود. */
object OnlineAi {
    private const val SYSTEM = "تو «دستیار گوشی» هستی، یک دستیار صوتی فارسی. جواب را کوتاه، روان و محاوره‌ای به فارسی بده " +
        "(حداکثر چهار جمله). از فهرست، علامت‌های خاص، لینک و ایموجی استفاده نکن، چون جواب با صدا خوانده می‌شود."

    fun ask(ctx: Context, history: List<Pair<String, String>>, user: String): String? {
        val key = Cfg.aiKey(ctx)
        if (key.isBlank() || !DataUsage.allowed(ctx)) return null
        val msgs = JSONArray()
        history.dropWhile { it.first != "user" }.forEach { (r, t) -> msgs.put(JSONObject().put("role", r).put("content", t)) }
        msgs.put(JSONObject().put("role", "user").put("content", user))
        val body = JSONObject().put("model", Cfg.aiModel(ctx)).put("max_tokens", 400)
            .put("system", SYSTEM).put("messages", msgs).toString()
        val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        return try {
            c.requestMethod = "POST"
            c.connectTimeout = 10000
            c.readTimeout = 40000
            c.doOutput = true
            c.setRequestProperty("content-type", "application/json")
            c.setRequestProperty("x-api-key", key)
            c.setRequestProperty("anthropic-version", "2023-06-01")
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode !in 200..299) return null
            val txt = c.inputStream.bufferedReader().use { it.readText() }
            DataUsage.add((body.length + txt.length).toLong())
            val arr = JSONObject(txt).optJSONArray("content") ?: return null
            val sb = StringBuilder()
            for (i in 0 until arr.length()) sb.append(arr.getJSONObject(i).optString("text"))
            sb.toString().trim().ifBlank { null }
        } catch (e: Exception) { null } finally { c.disconnect() }
    }
}
