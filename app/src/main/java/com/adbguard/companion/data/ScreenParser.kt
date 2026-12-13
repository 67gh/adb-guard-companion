package com.adbguard.companion.data

/** Transforme le XML d'uiautomator en liste compacte d'éléments, avec le centre de chaque zone. */
object ScreenParser {
    private val node = Regex("<node\\s([^>]*?)/?>")
    private val attr = Regex("([A-Za-z][\\w-]*)=\"([^\"]*)\"")
    private val bounds = Regex("\\[(\\d+),(\\d+)]\\[(\\d+),(\\d+)]")

    fun parse(xml: String, maxNodes: Int = 120): String {
        val lines = mutableListOf<String>()
        for (m in node.findAll(xml)) {
            val a = attr.findAll(m.groupValues[1]).associate { it.groupValues[1] to decode(it.groupValues[2]) }
            val text = a["text"].orEmpty().trim()
            val desc = a["content-desc"].orEmpty().trim()
            val id = a["resource-id"].orEmpty().substringAfter(":id/")
            val clickable = a["clickable"] == "true"
            if (text.isEmpty() && desc.isEmpty() && id.isEmpty() && !clickable) continue
            val b = bounds.find(a["bounds"].orEmpty()) ?: continue
            val (l, t, r, bt) = b.destructured
            val cx = (l.toInt() + r.toInt()) / 2
            val cy = (t.toInt() + bt.toInt()) / 2
            val parts = buildList {
                if (text.isNotEmpty()) add("\"${text.take(80)}\"")
                if (desc.isNotEmpty() && desc != text) add("desc=\"${desc.take(80)}\"")
                if (id.isNotEmpty()) add("id=$id")
                if (clickable) add("cliquable")
                if (a["checked"] == "true") add("coché")
                if (a["focused"] == "true") add("focus")
            }
            lines += "($cx,$cy) ${parts.joinToString(" ")}"
            if (lines.size >= maxNodes) break
        }
        return if (lines.isEmpty()) "Aucun élément lisible (écran verrouillé, noir ou application protégée)."
        else "Éléments visibles (x,y = centre, en pixels) :\n" + lines.joinToString("\n")
    }

    private fun decode(s: String): String = s
        .replace("&#10;", " ").replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
}
