package com.tamer.tomaside

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * سجل المكالمات: سطر لكل مكالمة (بداية، مدة، اتجاه، الحالة، ملخص).
 * بيتكتب من الشاشة لما المكالمة تقفل، وبيتقري في شاشة السجل.
 */
object CallLog {

    private const val MAX = 60

    data class Entry(
        val ts: Long,
        val kind: String,      // direct | live | file | missed
        val seconds: Int,
        val summary: String
    )

    private fun file(ctx: Context) = File(ctx.filesDir, "calls.json")

    fun load(ctx: Context): List<Entry> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Entry>()
        try {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Entry(o.optLong("ts"), o.optString("kind"), o.optInt("sec"), o.optString("summary")))
            }
        } catch (e: Exception) {
        }
        return out
    }

    fun add(ctx: Context, kind: String, seconds: Int, summary: String) {
        val list = ArrayList(load(ctx))
        list.add(0, Entry(System.currentTimeMillis(), kind, seconds, summary.take(120)))
        val arr = JSONArray()
        for (e in list.take(MAX)) {
            arr.put(JSONObject().put("ts", e.ts).put("kind", e.kind).put("sec", e.seconds).put("summary", e.summary))
        }
        runCatching { file(ctx).writeText(arr.toString()) }
        TLog.line(ctx, "SIDE", "call-log", "$kind | $seconds ث | ${summary.take(40)}")
    }
}
