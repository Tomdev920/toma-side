package com.example.data

import android.content.Context
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONArray
import org.json.JSONObject

/**
 * قراءة بس: مهام السيرفر والمكالمات المجدولة وآخر المكالمات.
 * كل نداء بيرجع null لو فشل — الشاشة بتتعامل مع الغياب بهدوء ومبتقعش.
 */
object BrainFeed {
    const val BASE = "https://toma-brain.tom-salawat.workers.dev"

    data class Source(val title: String, val url: String)

    data class Task(
        val id: String,
        val what: String,
        val state: String,
        val createdAt: Long,
        val finishedAt: Long,
        val result: String,
        val sources: List<Source>,
        /**
         * `target` زي ما السيرفر بيبعته: "desktop" لمهام الكمبيوتر،
         * والحقل **غايب خالص** في مهام البحث.
         */
        val target: String = "",
        /** السؤال اللي المنفّذ سأله لما المهمة محتاجة قرار (`state = needs_input`) */
        val question: String = ""
    ) {
        val isComputer: Boolean get() = target.equals("desktop", true)

        val needsDecision: Boolean get() = state.equals("needs_input", true)
        val done: Boolean
            get() = state.equals("done", true) || state.equals("finished", true) ||
                state.equals("completed", true)
        val failed: Boolean
            get() = state.equals("failed", true) || state.equals("error", true)
        val running: Boolean
            get() = state.equals("running", true) || state.equals("working", true)
    }

    data class Call(
        val id: String,
        val at: String,
        val atMs: Long,
        val reason: String,
        val state: String,
        val endedBy: String,
        val repeat: String = "once"
    ) {
        val activeNow: Boolean
            get() = state.equals("active", true) || state.equals("in_call", true) || state.equals("ringing", true)
        val scheduled: Boolean
            get() = state.equals("scheduled", true) || state.equals("pending", true) ||
                state.equals("waiting", true)
    }

    private fun fetch(ctx: Context, path: String): JSONObject? {
        val key = SettingsStore.relayKey(ctx)
        if (key.isEmpty()) return null
        return try {
            val req = Request.Builder()
                .url(BASE + path)
                .header("X-Toma-Key", key)
                .get()
                .build()
            NetworkClient.http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                runCatching { JSONObject(body) }.getOrNull()?.takeIf { it.optBoolean("ok", true) }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun ts(v: Any?): Long = when (v) {
        is Number -> {
            val n = v.toLong()
            if (n in 1..9_999_999_999L) n * 1000L else n
        }
        is String -> {
            if (v.isBlank()) 0L
            else v.toLongOrNull()?.let { if (it in 1..9_999_999_999L) it * 1000L else it }
                ?: runCatching { java.time.Instant.parse(v).toEpochMilli() }.getOrDefault(0L)
        }
        else -> 0L
    }

    fun tasks(ctx: Context, limit: Int = 50): List<Task>? {
        val o = fetch(ctx, "/tasks?limit=$limit") ?: return null
        val arr: JSONArray = o.optJSONArray("tasks") ?: return emptyList()
        val out = ArrayList<Task>(arr.length())
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val srcArr = t.optJSONArray("sources")
            val src = ArrayList<Source>()
            if (srcArr != null) {
                for (j in 0 until srcArr.length()) {
                    val s = srcArr.optJSONObject(j) ?: continue
                    src.add(Source(s.optString("title"), s.optString("url")))
                }
            }
            out.add(
                Task(
                    id = t.optString("id"),
                    what = t.optString("what").ifEmpty { t.optString("title") },
                    state = t.optString("state").ifEmpty { t.optString("status") },
                    createdAt = ts(t.opt("created_at")),
                    finishedAt = ts(t.opt("finished_at")),
                    result = t.optString("result").ifEmpty { t.optString("search") },
                    sources = src,
                    target = t.optString("target"),
                    question = t.optString("question").ifEmpty { t.optString("ask") }
                        .ifEmpty { t.optString("prompt") }
                        .ifEmpty { t.optString("needs") }
                        .ifEmpty { t.optString("result") }
                        .ifEmpty { t.optString("error") }
                )
            )
        }
        return out.sortedByDescending { it.createdAt }
    }

    /** كل المكالمات: الجداول + اللي في الطابور + اللي شغالة + التاريخ. */
    data class Calls(
        val active: List<Call> = emptyList(),
        val scheduled: List<Call> = emptyList(),
        val queue: List<Call> = emptyList(),
        val history: List<Call> = emptyList()
    )

    fun callGroups(ctx: Context): Calls? {
        val o = fetch(ctx, "/calls") ?: return null
        val active = parseCalls(o.optJSONArray("active"))
        val scheduled = parseCalls(o.optJSONArray("scheduled"))
        val queue = parseCalls(o.optJSONArray("queue"))
        val history = parseCalls(o.optJSONArray("history"))
        if (scheduled.isEmpty() && queue.isEmpty() && history.isEmpty() && active.isEmpty()) {
            // شكل قديم: {"ok":true,"calls":[...]}
            val legacy = parseCalls(o.optJSONArray("calls"))
            return Calls(active = legacy.filter { it.activeNow }, scheduled = legacy.filter { it.scheduled }, history = legacy)
        }
        return Calls(active, scheduled, queue, history)
    }

    private fun parseCalls(arr: JSONArray?): List<Call> {
        if (arr == null) return emptyList()
        val out = ArrayList<Call>(arr.length())
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val atRaw = c.optString("at").ifEmpty {
                c.optString("scheduled_at").ifEmpty { c.optString("time") }
            }
            out.add(
                Call(
                    id = c.optString("id"),
                    at = atRaw,
                    atMs = ts(c.opt("at_ms") ?: c.opt("at_epoch") ?: c.opt("scheduled_at_ms") ?: c.opt("at")),
                    reason = c.optString("reason"),
                    state = c.optString("state").ifEmpty { c.optString("status") },
                    endedBy = c.optString("ended_by").ifEmpty {
                        c.optString("endedBy").ifEmpty { c.optString("closed_by") }
                    },
                    repeat = c.optString("repeat").ifEmpty { "once" }
                )
            )
        }
        return out
    }

    /**
     * POST /tasks/clear — بيمسح المنتهية (done/failed) ويسيب الشغالة واللي محتاج قرار.
     * بيرجع true لو السيرفر قبل.
     */
    fun clearFinished(ctx: Context, target: String = ""): Boolean {
        val key = SettingsStore.relayKey(ctx)
        if (key.isEmpty()) {
            TLog.line(ctx, "BRAIN", "tasks-clear", "nokey")
            return false
        }
        return try {
            val req = Request.Builder()
                .url(BASE + "/tasks/clear" + if (target.isBlank()) "" else "?target=" + target)
                .header("X-Toma-Key", key)
                .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            NetworkClient.http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    TLog.line(ctx, "BRAIN", "tasks-clear", "sent | ${resp.code} | ${body.take(80)}")
                    true
                } else {
                    TLog.line(ctx, "BRAIN", "tasks-clear", "failed | ${resp.code} | ${body.replace("\n", " ").take(100)}")
                    false
                }
            }
        } catch (e: Exception) {
            TLog.line(ctx, "BRAIN", "tasks-clear", "failed | ${(e.message ?: e.javaClass.simpleName).take(100)}")
            false
        }
    }

    fun calls(ctx: Context): List<Call>? {
        val o = fetch(ctx, "/calls") ?: return null
        val arr: JSONArray = o.optJSONArray("calls") ?: return emptyList()
        val out = ArrayList<Call>(arr.length())
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val atRaw = c.optString("at").ifEmpty {
                c.optString("scheduled_at").ifEmpty { c.optString("time") }
            }
            out.add(
                Call(
                    id = c.optString("id"),
                    at = atRaw,
                    atMs = ts(c.opt("at_ms") ?: c.opt("at_epoch") ?: c.opt("scheduled_at_ms")),
                    reason = c.optString("reason"),
                    state = c.optString("state").ifEmpty { c.optString("status") },
                    endedBy = c.optString("ended_by").ifEmpty {
                        c.optString("endedBy").ifEmpty { c.optString("closed_by") }
                    }
                )
            )
        }
        return out.sortedByDescending { it.atMs }
    }
}
