package com.example.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object CallLogStore {
    private const val MAX = 60

    data class Entry(
        val id: String,
        val ts: Long,
        val kind: String, // direct | live | file | missed | sim
        val seconds: Int,
        val summary: String
    ) {
        val isMissed: Boolean get() = kind == "missed"
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "calls.json")

    fun load(ctx: Context): List<Entry> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Entry>()
        runCatching {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ts = o.optLong("ts")
                out.add(
                    Entry(
                        id = o.optString("id").ifEmpty { "${ts}_$i" },
                        ts = ts,
                        kind = o.optString("kind"),
                        seconds = o.optInt("sec"),
                        summary = o.optString("summary")
                    )
                )
            }
        }
        return out
    }

    fun add(ctx: Context, kind: String, seconds: Int, summary: String): List<Entry> {
        val now = System.currentTimeMillis()
        val list = ArrayList(load(ctx))
        list.add(0, Entry(id = "${now}_${list.size}", ts = now, kind = kind, seconds = seconds, summary = summary.take(120)))
        val trimmed = list.take(MAX)
        val arr = JSONArray()
        for (e in trimmed) {
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("ts", e.ts)
                    .put("kind", e.kind)
                    .put("sec", e.seconds)
                    .put("summary", e.summary)
            )
        }
        runCatching { file(ctx).writeText(arr.toString()) }
        TLog.line(ctx, "SIDE", "call-log", "$kind | ${seconds}s | ${summary.take(40)}")
        return trimmed
    }

    fun clear(ctx: Context) {
        runCatching {
            val f = file(ctx)
            if (f.exists()) f.writeText("[]")
        }
        TLog.line(ctx, "SIDE", "call-log-cleared", "")
    }
}
