package com.example.data

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * السيرفر اللي بيدي الشخصية وبيشغّل المهام.
 * كل النداءات بتمشي بنفس مفتاح الريلاي المخزّن في التطبيق في هيدر X-Toma-Key.
 * مفيش أي نداء هنا مسموح إنه يوقّع مكالمة: أي فشل بيرجع تفاصيل، والتطبيق بيكمل عادي.
 */
object BrainClient {
    private const val BASE = "https://toma-brain.tom-salawat.workers.dev"
    private const val PERSONA_TTL_MS = 10 * 60 * 1000L
    private val CAIRO: ZoneId = ZoneId.of("Africa/Cairo")

    // مهلة قصيرة للشخصية: مكالمة ما تستناش السيرفر
    private val fast by lazy {
        NetworkClient.http.newBuilder()
            .callTimeout(2, TimeUnit.SECONDS)
            .build()
    }

    @Volatile private var personaText: String = ""
    @Volatile private var personaAt: Long = 0L

    /** نتيجة أي نداء كتابة: نجاح بـid، أو فشل بتفصيل يتحط في اللوج. */
    data class Res(
        val id: String?,
        val detail: String,
        val warning: String = "",
        val iso: String = ""
    ) {
        val ok: Boolean get() = id != null
    }

    private fun key(ctx: Context): String = SettingsStore.relayKey(ctx)

    /** الشخصية من السيرفر، مع كاش ١٠ دقايق. سترينج فاضي معناه: استخدم الشخصية المحلية. */
    fun persona(ctx: Context): String {
        val now = System.currentTimeMillis()
        if (personaText.isNotEmpty() && now - personaAt < PERSONA_TTL_MS) {
            val age = (now - personaAt) / 1000
            TLog.line(ctx, "BRAIN", "persona-fetch", "cache | ${personaText.length} chars | age=${age}s")
            return personaText
        }
        if (personaText.isNotEmpty()) {
            TLog.line(ctx, "BRAIN", "persona-fetch", "cache-stale | refetch")
        }
        val k = key(ctx)
        if (k.isEmpty()) {
            TLog.line(ctx, "BRAIN", "persona-fetch", "fallback | مفيش مفتاح ريلاي")
            return ""
        }
        return try {
            val req = Request.Builder()
                .url("$BASE/memory")
                .header("X-Toma-Key", k)
                .get()
                .build()
            fast.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val o = runCatching { JSONObject(body) }.getOrNull()
                val text = o?.optString("text").orEmpty().trim()
                if (resp.isSuccessful && text.isNotEmpty()) {
                    // السيرفر بيرجّع عدد الحروف في حقل chars؛ لو مش موجود بنعدّ النص بنفسنا
                    val chars = if (o != null && o.has("chars")) o.optInt("chars", text.length) else text.length
                    personaText = text
                    personaAt = System.currentTimeMillis()
                    TLog.line(ctx, "BRAIN", "persona-fetch", "ok | $chars chars")
                    if (chars < 1000) {
                        TLog.line(ctx, "BRAIN", "persona-fetch", "WARN | short persona | $chars chars")
                    }
                    text
                } else {
                    TLog.line(ctx, "BRAIN", "persona-fetch", "fallback | HTTP ${resp.code}")
                    ""
                }
            }
        } catch (e: Exception) {
            val why = (e.message ?: e.javaClass.simpleName).take(80)
            TLog.line(ctx, "BRAIN", "persona-fetch", "fallback | $why")
            ""
        }
    }

    /** POST /task. الوقت اختياري: لو مش مفهوم أو فاضي، الحقل مايتبعتش خالص. */
    fun runTask(ctx: Context, what: String, callBackAt: String): Res {
        val body = JSONObject().put("what", what)
        val iso = isoCairo(callBackAt)
        if (iso != null) body.put("call_back_at", iso)
        return post(ctx, "/task", body, "task_id")
    }

    /**
     * بلاغ إن المكالمة خلصت: POST /call/<call_id>/end.
     *
     * الـcall_id هنا هو بتاع **السيرفر** (`call_...` اللي في GET /calls → active.id)،
     * مش الـ`c_...` بتاع الريلاي. بنجيبه من /calls وبنطابقه بالسبب (hint).
     * لو ملقيناش مكالمة شغالة عند السيرفر، مبنبعتش حاجة — بنسجّل وخلاص.
     *
     * 404 معناها إنها كانت مقفولة خلاص — دي مش مشكلة، بنسجّلها already-ended.
     */
    fun endCall(ctx: Context, hint: String, note: String, preferredId: String = ""): Boolean {
        // الأولوية للـcall_id اللي جاي في الـpayload نفسه، والبحث fallback بس.
        val fromPayload = preferredId.trim()
        val id = fromPayload.ifEmpty { serverCallId(ctx, hint) }
        if (id.isEmpty()) {
            TLog.line(ctx, "BRAIN", "call-end", "no-id | skipped | hint=${hint.take(40)}")
            return false
        }
        val k = key(ctx)
        if (k.isEmpty()) {
            TLog.line(ctx, "BRAIN", "call-end", "nokey | id=$id")
            return false
        }
        return try {
            val body = JSONObject().put("note", note.take(60))
            val req = Request.Builder()
                .url(BASE + "/call/" + URLEncoder.encode(id, "UTF-8") + "/end")
                .header("X-Toma-Key", k)
                .header("Content-Type", "application/json; charset=utf-8")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            NetworkClient.http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val o = runCatching { JSONObject(raw) }.getOrNull()
                val code = o?.optString("code").orEmpty()
                val err = o?.optString("error").orEmpty()
                when {
                    resp.isSuccessful -> {
                        val what = o?.optString("cancelled").orEmpty()
                        TLog.line(ctx, "BRAIN", "call-end", "sent | id=$id | ${resp.code} | cancelled=$what | $note")
                        true
                    }
                    resp.code == 404 || code == "not_found" -> {
                        TLog.line(ctx, "BRAIN", "call-end", "already-ended | id=$id | 404")
                        true
                    }
                    else -> {
                        TLog.line(
                            ctx, "BRAIN", "call-end",
                            "failed | id=$id | ${resp.code} | ${err.ifEmpty { code }.ifEmpty { raw }.replace("\n", " ").take(100)}"
                        )
                        false
                    }
                }
            }
        } catch (e: Exception) {
            TLog.line(ctx, "BRAIN", "call-end", "failed | id=$id | ${(e.message ?: e.javaClass.simpleName).take(100)}")
            false
        }
    }

    /**
     * بيدوّر على الـcall_id بتاع السيرفر: المكالمة الشغالة اللي سببها بيطابق hint،
     * ولو مفيش تطابق وواحدة بس شغالة بناخدها، ولو مش واضح بنرجع فاضي (منبعتش غلط).
     */
    private fun serverCallId(ctx: Context, hint: String): String {
        val groups = runCatching { BrainFeed.callGroups(ctx) }.getOrNull() ?: return ""
        val pool = groups.active.ifEmpty { groups.queue.ifEmpty { groups.scheduled } }
        if (pool.isEmpty()) return ""
        val h = hint.trim()
        if (h.isNotEmpty()) {
            val exact = pool.filter { it.reason.trim() == h }
            if (exact.size == 1) return exact[0].id
            val loose = pool.filter {
                val r = it.reason.trim()
                r.isNotEmpty() && (r.contains(h) || h.contains(r))
            }
            if (loose.size == 1) return loose[0].id
        }
        return if (pool.size == 1) pool[0].id else ""
    }

    /**
     * POST /call/at.
     * الوقت بيتبعت خام زي ما الموديل قاله — «in 2 minutes»، «بعد دقيقتين» — والسيرفر
     * هو اللي بيفهمه. مفيش أي تحويل ولا تخمين هنا.
     */
    fun scheduleCall(ctx: Context, at: String, reason: String, repeat: String = "once"): Res {
        val rep = when (repeat.trim().lowercase()) {
            "daily", "weekdays" -> repeat.trim().lowercase()
            else -> "once"
        }
        val body = JSONObject()
            .put("at", at.trim())
            .put("reason", reason)
            .put("repeat", rep)
        return post(ctx, "/call/at", body, "call_id")
    }

    /** نتيجة مهمة الكمبيوتر: نجحت، أو الكمبيوتر مش شغال، أو فشل تاني. */
    data class PcRes(val ok: Boolean, val offline: Boolean, val id: String, val detail: String)

    /**
     * POST /tasks بمهمة موجّهة للكمبيوتر (target=desktop).
     * 409 أو code=offline معناه إن الديسكتوب مش شغال — وساعتها لازم تومة تقول كده
     * ومتقولش إنها عملت الحاجة.
     */
    fun pcTask(ctx: Context, what: String, callId: String): PcRes {
        val w = what.trim()
        if (w.isEmpty()) {
            TLog.line(ctx, "BRAIN", "pc_task", "empty | مفيش مهمة")
            return PcRes(false, false, "", "مفيش مهمة")
        }
        val k = key(ctx)
        if (k.isEmpty()) {
            TLog.line(ctx, "BRAIN", "pc_task", "nokey")
            return PcRes(false, false, "", "مفيش مفتاح ريلاي")
        }
        return try {
            val body = JSONObject().put("target", "desktop").put("what", w)
            if (callId.isNotBlank()) body.put("call_id", callId)
            val req = Request.Builder()
                .url(BASE + "/tasks")
                .header("X-Toma-Key", k)
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            NetworkClient.http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val o = runCatching { JSONObject(raw) }.getOrNull()
                val code = o?.optString("code").orEmpty()
                val offline = resp.code == 409 || code == "offline"
                val id = o?.optString("id").orEmpty().ifEmpty { o?.optString("task_id").orEmpty() }
                val ok = resp.isSuccessful && o?.optBoolean("ok", false) == true
                val detail = o?.optString("error").orEmpty().ifEmpty { raw }.replace("\n", " ").take(120)
                TLog.line(
                    ctx, "BRAIN", "pc_task",
                    when {
                        ok -> "sent | id=$id | ${w.take(50)}"
                        offline -> "offline | ${resp.code} | $detail"
                        else -> "failed | ${resp.code} | $detail"
                    }
                )
                PcRes(ok, offline, id, detail)
            }
        } catch (e: Exception) {
            val d = (e.message ?: e.javaClass.simpleName).take(120)
            TLog.line(ctx, "BRAIN", "pc_task", "failed | $d")
            PcRes(false, false, "", d)
        }
    }

    /**
     * حفظ حقيقة في ذاكرة السيرفر. بيرجع true بس لو السيرفر أكّد إنها اتسجلت.
     * الفشل مش بيكسر المكالمة: بيتكتب في اللوج وخلاص.
     */
    fun remember(ctx: Context, text: String, callId: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) {
            TLog.line(ctx, "BRAIN", "remember", "empty | مفيش نص")
            return false
        }
        val k = key(ctx)
        if (k.isEmpty()) {
            TLog.line(ctx, "BRAIN", "remember", "nokey")
            return false
        }
        return try {
            val body = JSONObject().put("text", t)
            if (callId.isNotBlank()) body.put("call_id", callId)
            val req = Request.Builder()
                .url(BASE + "/memory/remember")
                .header("X-Toma-Key", k)
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            NetworkClient.http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val o = runCatching { JSONObject(raw) }.getOrNull()
                val ok = resp.isSuccessful && o?.optBoolean("ok", false) == true
                if (ok) {
                    TLog.line(
                        ctx, "BRAIN", "remember",
                        "saved | ${t.take(60)} | pending=${o?.optInt("pending", 0)}"
                    )
                } else {
                    val why = o?.optString("error").orEmpty().ifEmpty {
                        o?.optString("message").orEmpty().ifEmpty { raw }
                    }
                    TLog.line(ctx, "BRAIN", "remember", "failed | ${resp.code} | ${why.replace("\n", " ").take(120)}")
                }
                ok
            }
        } catch (e: Exception) {
            TLog.line(ctx, "BRAIN", "remember", "failed | ${(e.message ?: e.javaClass.simpleName).take(120)}")
            false
        }
    }

    private fun post(ctx: Context, path: String, body: JSONObject, field: String): Res {
        val k = key(ctx)
        if (k.isEmpty()) return Res(null, "مفيش مفتاح ريلاي")
        return try {
            val req = Request.Builder()
                .url(BASE + path)
                .header("X-Toma-Key", k)
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            NetworkClient.http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val o = runCatching { JSONObject(text) }.getOrNull()
                // السيرفر بيرجع أشكال مختلفة: task_id، call_id، أو id بس.
                // النجاح = 2xx + ok:true، مش شرط يكون فيه حقل id بالاسم اللي نتوقعه.
                val id = o?.optString(field).orEmpty()
                    .ifEmpty { o?.optString("id").orEmpty() }
                val warn = o?.optString("warning").orEmpty()
                val iso = o?.optString("iso").orEmpty()
                if (resp.isSuccessful && o?.optBoolean("ok", false) == true) {
                    Res(id.ifEmpty { "ok" }, "ok", warn, iso)
                } else {
                    val why = o?.optString("error").orEmpty().ifEmpty {
                        o?.optString("message").orEmpty().ifEmpty { text }
                    }
                    Res(null, "${resp.code} | ${why.replace("\n", " ").take(120)}")
                }
            }
        } catch (e: Exception) {
            Res(null, (e.message ?: e.javaClass.simpleName).take(120))
        }
    }

    /** أرقام عربي/فارسي → إنجليزي. */
    private fun digits(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            val v = when (ch) {
                in '\u0660'..'\u0669' -> '0' + (ch - '\u0660')
                in '\u06F0'..'\u06F9' -> '0' + (ch - '\u06F0')
                else -> ch
            }
            sb.append(v)
        }
        return sb.toString()
    }

    /**
     * بيحوّل الوقت اللي الموديل بيقوله لـISO 8601 بتوقيت القاهرة.
     * بيرجع null لو مش فاهمه — وساعتها الحقل مايتبعتش خالص.
     */
    fun isoCairo(raw: String): String? {
        val s = digits(raw.trim())
        if (s.isEmpty()) return null
        val now = ZonedDateTime.now(CAIRO)
        // أصلاً ISO؟ سيبه زي ما هو لو بيتقرأ
        runCatching { ZonedDateTime.parse(s) }.getOrNull()?.let {
            return it.withZoneSameInstant(CAIRO).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        }
        runCatching { Instant.parse(s) }.getOrNull()?.let {
            return it.atZone(CAIRO).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        }
        runCatching { LocalDateTime.parse(s) }.getOrNull()?.let {
            return it.atZone(CAIRO).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        }

        val tomorrow = s.contains("بكرة") || s.contains("بكره") || s.contains("غد") ||
            s.lowercase().contains("tomorrow")
        val hour = Regex("(\\d{1,2})\\s*[:.]\\s*(\\d{2})").find(s)
        if (hour != null) {
            val h = hour.groupValues[1].toIntOrNull() ?: return null
            val m = hour.groupValues[2].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            val pm = s.contains("مساء") || s.contains("بالليل") || s.contains("بعد الضهر") ||
                s.lowercase().contains("pm")
            val am = s.contains("صبح") || s.contains("صباح") || s.contains("الفجر") ||
                s.lowercase().contains("am")
            var hh = h
            if (pm && hh in 1..11) hh += 12
            if (am && hh == 12) hh = 0
            var date: LocalDate = now.toLocalDate()
            if (tomorrow) date = date.plusDays(1)
            var dt = ZonedDateTime.of(date, LocalTime.of(hh, m), CAIRO)
            if (!tomorrow && dt.isBefore(now)) dt = dt.plusDays(1)
            return dt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        }

        // «بعد ساعة»، «بعد نص ساعة»، «بعد ٢٠ دقيقة»
        val after = Regex("بعد\\s*(\\d{1,3})\\s*(دقيق|ساع)").find(s)
        if (after != null) {
            val n = after.groupValues[1].toIntOrNull() ?: return null
            val minutes = if (after.groupValues[2].startsWith("ساع")) n * 60 else n
            return now.plusMinutes(minutes.toLong()).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        }
        if (s.contains("بعد نص ساعة")) {
            return now.plusMinutes(30).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        }
        if (tomorrow) {
            return now.plusDays(1).withHour(12).withMinute(0).withSecond(0)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        }
        return null
    }
}
