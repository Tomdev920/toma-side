package com.tamer.tomaside

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * بولّ مفاتيح جيميني — نفس فكرة الديسكتوب: كذا مفتاح في لستة، بنفضل آخر
 * واحد نجح، وبننقل لغيره بس لما جوجل ترفضه فعلاً.
 *
 * المنطق هنا كله دوال عادية (من غير أندرويد) عشان يتجرّب على الكمبيوتر.
 */
object KeyPool {

    data class Entry(val label: String, val key: String, var dropped: Boolean = false)

    /** سطر لكل مفتاح: «label=key» أو المفتاح لوحده. */
    fun parse(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        for (raw in text.split("\n", "\r\n")) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            val label: String
            val key: String
            if (eq > 0) {
                label = line.substring(0, eq).trim()
                key = line.substring(eq + 1).trim()
            } else {
                label = ""
                key = line
            }
            // المفتاح بيتنضف من أي مسافة أو علامة تنصيص أو حرف مخفي:
            // مفتاح فيه حرف زيادة بيرجع ١٠٠٨ ومن غير ما يبان في اللوج.
            val clean = key.filter { it.code in 33..126 }
            if (clean.length < 20) continue
            out.add(Entry(label.ifEmpty { "key-${out.size + 1}" }, clean))
        }
        return out
    }

    /** ٤٢٩/الحصة = نقل للمفتاح اللي بعده. مفتاح غلط = يتشال. */
    fun classify(message: String): String {
        val t = message.lowercase()
        if (t.contains("429") || t.contains("resource_exhausted") || t.contains("quota") ||
            t.contains("rate limit") || t.contains("too many requests")
        ) return "spent"
        if (t.contains("1008") || t.contains("permission denied on the service") ||
            t.contains("permission_denied") || t.contains("service_disabled")) return "refused"
        if (t.contains("401") || t.contains("403") || t.contains("400") ||
            t.contains("api_key_invalid") || t.contains("api key not valid") ||
            t.contains("invalid api key")
        ) return "invalid"
        return "other"
    }

    /** المفتاح اللي بعده اللي لسه مااتشالش، ويلف على الأول. */
    fun nextIndex(list: List<Entry>, from: Int): Int {
        if (list.isEmpty()) return -1
        for (step in 1..list.size) {
            val i = (from + step) % list.size
            if (!list[i].dropped) return i
        }
        return -1
    }

    fun firstUsable(list: List<Entry>, preferred: Int): Int {
        if (list.isEmpty()) return -1
        if (preferred in list.indices && !list[preferred].dropped) return preferred
        for (i in list.indices) if (!list[i].dropped) return i
        return -1
    }

    // ------------------------------------------------------------ التخزين
    fun load(ctx: Context): MutableList<Entry> {
        val raw = Settings.get(ctx, "gemini_keys_json", "")
        val out = ArrayList<Entry>()
        if (raw.isEmpty()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Entry(o.optString("label"), o.optString("key"), o.optBoolean("dropped", false)))
            }
        } catch (e: Exception) {
        }
        return out
    }

    fun save(ctx: Context, list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(JSONObject().put("label", e.label).put("key", e.key).put("dropped", e.dropped))
        }
        Settings.set(ctx, "gemini_keys_json", arr.toString())
    }

    /** بصمة قصيرة للمفتاح — للمقارنة في اللوج من غير ما المفتاح يظهر. */
    fun fingerprint(key: String): String {
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        for (i in 0 until 4) sb.append(String.format("%02x", d[i]))
        return sb.toString()
    }

    fun activeIndex(ctx: Context): Int = Settings.get(ctx, "gemini_active", "0").toIntOrNull() ?: 0

    fun markGood(ctx: Context, index: Int) = Settings.set(ctx, "gemini_active", index.toString())

    /** عدد المفاتيح الصالحة — بيتعرض في الشاشة، من غير أي مفتاح. */
    fun usableCount(ctx: Context): Int = load(ctx).count { !it.dropped }
}
