package com.example.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest

class RelayClient(private val base: String, private val key: String) {
    data class Call(
        val id: String,
        val ts: Long,
        val text: String,
        val voice: String,
        val dur: Double,
        val size: Long,
        val sha: String,
        val caller: String,
        val target: String,
        val mode: String,
        val briefReason: String,
        val briefOpening: String,
        val briefContext: String,
        val briefCaller: String,
        /** الـcall_id بتاع السيرفر (`call_...`) لو الريلاي عدّاه — غير كده فاضي. */
        val serverCallId: String = ""
    )

    class RelayError(message: String) : Exception(message)

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun requestBuilder(path: String): Request.Builder {
        val cleanBase = base.trimEnd('/')
        return Request.Builder()
            .url(cleanBase + path)
            .header("User-Agent", NetworkClient.userAgent)
            .apply {
                if (key.isNotEmpty()) header("X-Toma-Key", key)
            }
    }

    private fun executeText(request: Request): String {
        NetworkClient.http.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw RelayError("HTTP ${resp.code}: ${body.take(160)}")
            return body
        }
    }

    fun health(): JSONObject {
        val req = requestBuilder("/api/v1/health").get().build()
        return JSONObject(executeText(req))
    }

    fun list(since: Long, target: String = ""): List<Call> {
        val q = if (target.isEmpty()) "/api/v1/calls?since=$since"
        else "/api/v1/calls?since=$since&target=" + URLEncoder.encode(target, "UTF-8")
        val req = requestBuilder(q).get().build()
        val body = JSONObject(executeText(req))
        val arr = body.optJSONArray("calls") ?: return emptyList()
        val out = ArrayList<Call>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                Call(
                    id = o.optString("id"),
                    ts = o.optLong("ts"),
                    text = o.optString("text"),
                    voice = o.optString("voice"),
                    dur = o.optDouble("dur", 0.0),
                    size = o.optLong("size"),
                    sha = o.optString("sha256"),
                    caller = o.optString("caller").ifEmpty { "تومة" },
                    target = o.optString("target"),
                    mode = o.optString("mode").ifEmpty { "file" },
                    briefReason = briefField(o, "reason"),
                    briefOpening = briefField(o, "opening"),
                    briefContext = briefField(o, "context"),
                    briefCaller = briefField(o, "caller"),
                    serverCallId = o.optString("call_id").trim()
                        .ifEmpty { briefField(o, "call_id") }
                )
            )
        }
        return out
    }

    fun download(id: String, out: File): Long {
        val req = requestBuilder("/api/v1/calls/$id/audio").get().build()
        NetworkClient.http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val err = resp.body?.string().orEmpty()
                throw RelayError("تحميل الصوت فشل (HTTP ${resp.code}): ${err.take(160)}")
            }
            val stream = resp.body?.byteStream() ?: throw RelayError("الرد فاضي")
            var total = 0L
            stream.use { input ->
                FileOutputStream(out).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        total += n
                    }
                    output.flush()
                }
            }
            return total
        }
    }

    fun state(id: String, state: String, note: String = "") {
        val payload = JSONObject()
            .put("state", state)
            .put("note", note.take(300))
            .toString()
        val req = requestBuilder("/api/v1/calls/$id/state")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeText(req)
    }

    data class StateResult(val ok: Boolean, val value: String, val detail: String)

    /**
     * بلاغ نهاية المكالمة للريلاي.
     * الريلاي بيرفض "ended" بـ400 (code=state)، فبنجرّب القيم اللي ممكن يقبلها
     * بالترتيب ونوقف عند أول واحدة تنجح. الفشل مش بيكسر حاجة — بيتسجل وخلاص.
     */
    fun endState(id: String, note: String): StateResult {
        var last = StateResult(false, "", "not-tried")
        for (v in listOf("ended", "completed", "finished", "done", "closed")) {
            val payload = JSONObject().put("state", v).put("note", note.take(300)).toString()
            val req = requestBuilder("/api/v1/calls/$id/state")
                .post(payload.toRequestBody(jsonMedia))
                .build()
            try {
                NetworkClient.http.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) return StateResult(true, v, "ok")
                    last = StateResult(false, v, "HTTP ${resp.code}: ${body.replace("\n", " ").take(120)}")
                    // 401/404 مش هتتحل بإعادة المحاولة بقيمة تانية
                    if (resp.code != 400) return last
                }
            } catch (e: Exception) {
                last = StateResult(false, v, (e.message ?: e.javaClass.simpleName).take(120))
            }
        }
        return last
    }

    fun postTranscript(callId: String, turns: List<JSONObject>, endedIso: String) {
        val arr = JSONArray()
        turns.forEach { arr.put(it) }
        val payload = JSONObject()
            .put("turns", arr)
            .put("ended", endedIso)
            .toString()
        val req = requestBuilder("/api/v1/calls/$callId/transcript")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeText(req)
    }

    private fun briefField(o: JSONObject, name: String): String {
        val raw = o.opt("brief")
        if (raw == null || raw == JSONObject.NULL) return ""
        if (raw is JSONObject) return raw.optString(name).trim()
        val text = raw.toString().trim()
        if (text.startsWith("{")) {
            return runCatching { JSONObject(text).optString(name).trim() }.getOrDefault("")
        }
        return if (name == "reason") text else ""
    }

    companion object {
        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return buildString {
                for (b in md.digest()) append(String.format("%02x", b))
            }
        }
    }
}
