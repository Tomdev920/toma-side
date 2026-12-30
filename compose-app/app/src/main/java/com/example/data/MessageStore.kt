package com.example.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * الرسايل: قسم واحد فيه كل حاجة — مكالمة تمت، مكالمة فاتت، ورسالة لو مردتش.
 * التخزين محلي في ملف JSON ويفضل بعد إعادة التشغيل.
 *
 * قاعدة مهمة: أي نص جاي من السيرفر ممكن يكون فيه تعليمات للموديل في أوله
 * (زي «دي مكالمة تسليم نتيجة. قول الخلاصة…»). دي مش محتوى، وبتتشال قبل العرض.
 */
object MessageStore {
    private const val MAX = 100

    data class Entry(
        val id: String,
        val ts: Long,
        val kind: String,       // delivered | missed | declined | call
        val callId: String,
        val title: String,
        val body: String,
        val sources: List<String>,
        val seconds: Int,
        val unread: Boolean
    )

    /** نفس الجملة اللي بتتكرر في كل سطر — تعليمات للموديل، مش محتوى. */
    private val PREFIXES = listOf(
        "دي مكالمة تسليم نتيجة. قول الخلاصة، ومتعملش أي مهمة جديدة لنفس الطلب.",
        "دي مكالمة تسليم نتيجة. قول الخلاصة ومتعملش أي مهمة جديدة لنفس الطلب.",
        "قول الخلاصة، ومتعملش أي مهمة جديدة لنفس الطلب.",
        "دي مكالمة تسليم نتيجة."
    )

    fun clean(raw: String): String {
        var s = raw.trim()
        var changed = true
        while (changed) {
            changed = false
            for (p in PREFIXES) {
                if (s.startsWith(p)) {
                    s = s.removePrefix(p).trim()
                    changed = true
                }
            }
        }
        return s.trim()
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "messages.json")

    fun load(ctx: Context): List<Entry> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Entry>()
        runCatching {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ts = o.optLong("ts")
                val srcArr = o.optJSONArray("sources")
                val src = ArrayList<String>()
                if (srcArr != null) {
                    for (j in 0 until srcArr.length()) src.add(srcArr.optString(j))
                }
                out.add(
                    Entry(
                        id = o.optString("id").ifEmpty { "${ts}_$i" },
                        ts = ts,
                        kind = o.optString("kind", "call"),
                        callId = o.optString("call_id"),
                        title = o.optString("title"),
                        body = clean(o.optString("body")),
                        sources = src,
                        seconds = o.optInt("sec"),
                        unread = o.optBoolean("unread", false)
                    )
                )
            }
        }
        return out
    }

    private fun save(ctx: Context, list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) {
            val src = JSONArray()
            e.sources.forEach { src.put(it) }
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("ts", e.ts)
                    .put("kind", e.kind)
                    .put("call_id", e.callId)
                    .put("title", e.title)
                    .put("body", e.body)
                    .put("sources", src)
                    .put("sec", e.seconds)
                    .put("unread", e.unread)
            )
        }
        runCatching { file(ctx).writeText(arr.toString()) }
    }

    /**
     * يسجّل مكالمة/رسالة. لو نفس المكالمة مسجلة قبل كده، بيحدّثها بدل ما يكررها.
     */
    fun record(
        ctx: Context,
        kind: String,
        title: String,
        body: String,
        callId: String = "",
        sources: List<String> = emptyList(),
        seconds: Int = 0,
        unread: Boolean = false
    ): List<Entry> {
        val now = System.currentTimeMillis()
        val list = ArrayList(load(ctx))
        val existing = if (callId.isNotEmpty()) list.indexOfFirst { it.callId == callId && it.callId.isNotEmpty() } else -1
        val entry = Entry(
            id = if (existing >= 0) list[existing].id else "m_$now",
            ts = if (existing >= 0) list[existing].ts else now,
            kind = kind,
            callId = callId,
            title = title.take(120),
            body = clean(body),
            sources = sources.take(12),
            seconds = seconds,
            unread = if (existing >= 0) list[existing].unread || unread else unread
        )
        if (existing >= 0) list[existing] = entry else list.add(0, entry)
        val trimmed = list.sortedByDescending { it.ts }.take(MAX)
        save(ctx, trimmed)
        TLog.line(ctx, "SIDE", "message-saved", "$kind | ${title.take(40)} | unread=$unread")
        return trimmed
    }

    fun markRead(ctx: Context, id: String): List<Entry> {
        val next = load(ctx).map { if (it.id == id) it.copy(unread = false) else it }
        save(ctx, next)
        return next
    }

    fun clear(ctx: Context): List<Entry> {
        save(ctx, emptyList())
        TLog.line(ctx, "SIDE", "messages-cleared", "")
        return emptyList()
    }

    fun unreadCount(ctx: Context): Int = load(ctx).count { it.unread }
}
