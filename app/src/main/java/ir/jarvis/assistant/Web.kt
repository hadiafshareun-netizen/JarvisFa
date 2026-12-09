package ir.jarvis.assistant

import android.text.Html
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** جستجو و تحقیق در وب. فقط چند دامنه مجاز و فقط HTTPS؛ خروجی فقط متن است و هیچ دستوری از وب اجرا نمی‌شود. */
object Web {
    private val allowed = setOf("fa.wikipedia.org", "html.duckduckgo.com", "www.isna.ir", "www.mehrnews.com", "snn.ir", "call4.tgju.org", "call.tgju.org")
    private val stop = setOf("که", "این", "برای", "با", "از", "در", "را", "به", "و", "است", "شد", "شده", "می", "های", "ها",
        "یک", "بر", "تا", "هم", "آن", "ان", "یا", "کرد", "خود", "باید", "برخی", "درباره", "گفت", "کشور")

    class Item(val title: String, val desc: String, val src: String) { var score = 0 }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String, maxBytes: Int = 1_500_000): String {
        val u = URL(url)
        require(u.protocol == "https" && u.host in allowed) { "دامنه مجاز نیست" }
        val c = u.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 12000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) DastyarGoshi/1.0")
            c.setRequestProperty("Accept-Language", "fa,en;q=0.5")
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP " + c.responseCode)
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { s ->
                while (out.size() < maxBytes) {
                    val n = s.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            DataUsage.add(out.size().toLong())
            return out.toString("UTF-8")
        } finally { c.disconnect() }
    }

    fun fetchText(url: String): String = get(url)

    private fun clean(s: String): String =
        Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()

    private fun sentences(s: String, n: Int): String =
        s.split(Regex("(?<=[.؟!])\\s+")).filter { it.isNotBlank() }.take(n).joinToString(" ")

    // ---------- پرسش و پاسخ ----------
    fun answer(queryRaw: String): String {
        val q = queryRaw.trim()
        if (q.isEmpty()) return "چه چیزی را جستجو کنم؟"
        try {
            val wiki = wikipedia(q)
            if (wiki != null) return wiki
        } catch (e: Exception) { }
        try {
            val w = Fa.norm(q).split(" ").filter { it.length > 2 }
            val hits = duck(q)
            if (hits.isNotEmpty()) {
                val best = hits.maxByOrNull { h -> w.count { Fa.norm(h.second + " " + h.first).contains(it) } } ?: hits[0]
                val txt = if (best.second.isNotBlank()) best.second else best.first
                return sentences(txt, 6) + " . این را از جستجوی وب پیدا کردم"
            }
        } catch (e: Exception) { }
        return "نتوانستم پاسخی پیدا کنم. شاید اینترنت یا فیلترشکن مشکل دارد"
    }

    private fun wikipedia(q: String): String? {
        val entity = q.replace(Regex("(کیست|چیست|چیه|کی بود|چی بود|کی هست|چی هست|یعنی چی|درباره|توضیح بده|بگو|را|رو)"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (entity.length < 2) return null
        val s = JSONObject(get("https://fa.wikipedia.org/w/api.php?action=query&list=search&srlimit=1&format=json&utf8=1&srsearch=" + enc(entity)))
        val arr = s.getJSONObject("query").getJSONArray("search")
        if (arr.length() == 0) return null
        val title = arr.getJSONObject(0).getString("title")
        val sum = JSONObject(get("https://fa.wikipedia.org/api/rest_v1/page/summary/" + enc(title.replace(' ', '_'))))
        val ex = sum.optString("extract")
        if (ex.isBlank()) return null
        return title + ": " + sentences(ex, 8)
    }

    private fun duck(q: String): List<Pair<String, String>> {
        val html = get("https://html.duckduckgo.com/html/?q=" + enc(q))
        val re = Regex("class=\"result__a\"[^>]*>(.*?)</a>.*?class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        return re.findAll(html).take(5).map { clean(it.groupValues[1]) to clean(it.groupValues[2]) }.toList()
    }

    // ---------- اخبار ----------
    private fun parseRss(xml: String, src: String): List<Item> {
        val p = Xml.newPullParser()
        p.setInput(StringReader(xml))
        val out = ArrayList<Item>()
        var inItem = false
        var title = ""
        var desc = ""
        var tag = ""
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && out.size < 25) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    tag = p.name
                    if (tag == "item") { inItem = true; title = ""; desc = "" }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (inItem) {
                    if (tag == "title") title += p.text
                    else if (tag == "description") desc += p.text
                }
                XmlPullParser.END_TAG -> {
                    if (p.name == "item") {
                        inItem = false
                        var t = clean(title)
                        if (src == "Google" && t.contains(" - ")) t = t.substringBeforeLast(" - ")
                        if (t.isNotBlank()) out.add(Item(t, clean(desc), src))
                    }
                    tag = ""
                }
            }
            ev = p.next()
        }
        return out
    }

    private fun toks(s: String): Set<String> =
        Fa.norm(s).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 && it !in stop }.toSet()

    private fun jac(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return a.intersect(b).size.toDouble() / a.union(b).size
    }

    /** اخبار فقط از خبرگزاری‌های داخلی (ایسنا، مهر، دانشجو) گرفته می‌شود. */
    fun news(topic: String): String {
        val feeds = listOf(
            "ISNA" to "https://www.isna.ir/rss",
            "Mehr" to "https://www.mehrnews.com/rss",
            "SNN" to "https://snn.ir/fa/rss/allnews"
        )
        val all = java.util.Collections.synchronizedList(ArrayList<Item>())
        val threads = feeds.map { (src, url) ->
            Thread { try { all.addAll(parseRss(get(url), src)) } catch (e: Exception) { } }.also { it.start() }
        }
        threads.forEach { it.join(15000) }
        var items = ArrayList(all)
        if (topic.isNotBlank()) {
            val tt = Fa.norm(topic).split(" ").filter { it.length > 1 }
            items = ArrayList(items.filter { i -> val h = Fa.norm(i.title + " " + i.desc); tt.all { h.contains(it) } })
        }
        if (items.isEmpty()) return if (topic.isBlank()) "نتوانستم خبری بگیرم. اینترنت را بررسی کن" else "خبری درباره $topic پیدا نکردم"

        // تحلیل ساده: خبری که چند رسانه مختلف درباره‌اش نوشته‌اند مهم‌تر است
        val tk = items.map { toks(it.title) }
        for (i in items.indices) for (j in items.indices) {
            if (i != j && items[i].src != items[j].src && jac(tk[i], tk[j]) >= 0.25) items[i].score++
        }
        val order = items.indices.sortedWith(compareByDescending<Int> { items[it].score }.thenBy { it })
        val chosen = ArrayList<Int>()
        for (i in order) {
            if (chosen.none { jac(tk[i], tk[it]) >= 0.5 }) chosen.add(i)
            if (chosen.size == 5) break
        }
        val ord = listOf("اول", "دوم", "سوم", "چهارم", "پنجم")
        val sb = StringBuilder(if (topic.isBlank()) "مهم‌ترین خبرهای امروز را برایتان می‌خوانم. " else "خبرهای مرتبط با $topic را برایتان می‌خوانم. ")
        chosen.forEachIndexed { k, i ->
            sb.append("خبر ").append(ord[k]).append("، ").append(items[i].title.trimEnd('.')).append(". ")
        }
        if (items[chosen[0]].score >= 1) {
            sb.append("خبر اول در چند رسانه مختلف تکرار شده و به نظر مهم‌ترین موضوع است.")
        }
        sb.append(" این بود خلاصه خبرها.")
        return sb.toString()
    }
}
