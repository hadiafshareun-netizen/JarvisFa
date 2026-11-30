package ir.jarvis.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone

object Contacts {
    data class C(val name: String, val number: String)

    fun has(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun fuzzyMatch(name: String, qt: List<String>): Boolean {
        val nt = name.split(" ").filter { it.isNotBlank() }
        return qt.all { q -> nt.any { n -> n == q || (q.length >= 4 && n.length >= 4 && Fa.dist(n, q) <= 1) } }
    }

    fun find(ctx: Context, query: String): List<C> {
        if (!has(ctx)) return emptyList()
        val q = Fa.norm(query).replace(Regex("\\s+"), " ").trim()
        if (q.isEmpty()) return emptyList()
        val qt = q.split(" ").filter { it.isNotBlank() }
        val all = LinkedHashMap<String, MutableList<Pair<String, Int>>>()
        ctx.contentResolver.query(Phone.CONTENT_URI,
            arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: continue
                val num = c.getString(1) ?: continue
                all.getOrPut(n) { mutableListOf() }.add(num to c.getInt(2))
            }
        }
        val scored = ArrayList<Triple<Int, String, List<Pair<String, Int>>>>()
        for ((name, nums) in all) {
            val nn = Fa.norm(name).replace(Regex("\\s+"), " ").trim()
            val score = when {
                nn == q -> 0
                nn.startsWith(q) -> 1
                qt.all { nn.contains(it) } -> 2
                fuzzyMatch(nn, qt) -> 3
                else -> -1
            }
            if (score >= 0) scored.add(Triple(score, name, nums))
        }
        if (scored.isEmpty()) return emptyList()
        val best = scored.minOf { it.first }
        return scored.filter { it.first == best }.take(5).map { (_, name, nums) ->
            C(name, (nums.firstOrNull { it.second == Phone.TYPE_MOBILE } ?: nums.first()).first)
        }
    }
}
