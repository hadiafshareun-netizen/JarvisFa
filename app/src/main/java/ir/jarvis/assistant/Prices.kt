package ir.jarvis.assistant

import org.json.JSONObject

/** قیمت دلار، طلا، سکه و نقره از فید زنده tgju (غیررسمی؛ ممکن است تغییر کند یا بدون فیلترشکن/با فیلترشکن باز نشود). */
object Prices {
    private fun fetch(): JSONObject {
        for (u in listOf("https://call4.tgju.org/ajax.json", "https://call.tgju.org/ajax.json")) {
            try { return JSONObject(Web.fetchText(u)).getJSONObject("current") } catch (e: Exception) { }
        }
        throw java.io.IOException("no price data")
    }

    private fun value(cur: JSONObject, key: String): Long? {
        val o = cur.optJSONObject(key) ?: return null
        return o.optString("p").replace(",", "").trim().toDoubleOrNull()?.toLong()
    }

    private fun toman(rial: Long): String = Fa.words(rial / 10) + " تومان"

    fun summary(): String {
        val cur = fetch()
        val parts = ArrayList<String>()
        value(cur, "price_dollar_rl")?.let { parts.add("دلار " + toman(it)) }
        value(cur, "geram18")?.let { parts.add("هر گرم طلای هجده عیار " + toman(it)) }
        value(cur, "sekee")?.let { parts.add("سکه امامی " + toman(it)) }
        val silverKey = cur.keys().asSequence().firstOrNull { it == "silver" } ?: cur.keys().asSequence().firstOrNull { it.contains("silver") }
        if (silverKey != null) value(cur, silverKey)?.let { parts.add("نقره " + toman(it)) }
        if (parts.isEmpty()) throw java.io.IOException("empty")
        return parts.joinToString("، ")
    }
}
