package com.tamer.tomaside

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * عميل ريلاي تومة — HTTPS عادي، مفيش سوكيت بيفضل مفتوح.
 *
 * نفس العقد اللي في relay/worker.py وفي pc/toma_side_send.py:
 *   GET  /api/v1/health
 *   GET  /api/v1/calls?since=<ms>
 *   GET  /api/v1/calls/<id>/audio
 *   POST /api/v1/calls/<id>/state
 */
class Relay(private val base: String, private val key: String) {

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
        val briefCaller: String
    )

    class RelayError(message: String) : Exception(message)

    private fun open(path: String, method: String): HttpURLConnection {
        val conn = URL(base + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15000
        conn.readTimeout = 60000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("X-Toma-Key", key)
        conn.setRequestProperty("User-Agent", "TomaSide/1.0 (Android)")
        return conn
    }

    private fun readAll(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) throw RelayError("HTTP $code: ${body.take(180)}")
        return body
    }

    fun health(): JSONObject {
        val conn = open("/api/v1/health", "GET")
        return JSONObject(readAll(conn))
    }

    /** المكالمات الجاهزة اللي بدأت بعد [since] (مللي ثانية). */
    fun list(since: Long, target: String = ""): List<Call> {
        val q = if (target.isEmpty()) "/api/v1/calls?since=$since"
                else "/api/v1/calls?since=$since&target=" + java.net.URLEncoder.encode(target, "UTF-8")
        val conn = open(q, "GET")
        val body = JSONObject(readAll(conn))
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
                    briefCaller = briefField(o, "caller")
                )
            )
        }
        return out
    }

    /** بينزّل الصوت كامل ويكتبه في [out]. بيرجع عدد البايتات. */
    fun download(id: String, out: File): Long {
        val conn = open("/api/v1/calls/$id/audio", "GET")
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()
            throw RelayError("تحميل الصوت فشل (HTTP $code): ${err.take(160)}")
        }
        var total = 0L
        conn.inputStream.use { input ->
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
        conn.disconnect()
        return total
    }

    /** مكالمة جديدة من الموبايل نفسه (زرار «جرّب مكالمة»). */
    fun create(text: String, voice: String, dur: Double, size: Long, sha: String): String {
        val conn = open("/api/v1/calls", "POST")
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        val payload = JSONObject()
            .put("text", text).put("voice", voice).put("dur", dur)
            .put("size", size).put("sha256", sha).toString()
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val body = JSONObject(readAll(conn))
        val id = body.optString("call_id")
        if (id.isEmpty()) throw RelayError("الرد مفيهوش معرف مكالمة")
        return id
    }

    /** رفع الصوت — نفس اللي الكمبيوتر بيعمله. */
    fun upload(id: String, data: ByteArray): Long {
        val conn = open("/api/v1/calls/$id/audio", "PUT")
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "audio/wav")
        conn.setFixedLengthStreamingMode(data.size)
        conn.outputStream.use { it.write(data) }
        val body = JSONObject(readAll(conn))
        return body.optLong("size", 0L)
    }

    fun state(id: String, state: String, note: String = "") {
        val conn = open("/api/v1/calls/$id/state", "POST")
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        val payload = JSONObject()
            .put("state", state)
            .put("note", note.take(300))
            .toString()
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        readAll(conn)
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
            val sb = StringBuilder()
            for (b in md.digest()) sb.append(String.format("%02x", b))
            return sb.toString()
        }
    }

    /**
     * الكمبيوتر بيبعت brief ككائن (reason/opening/context/caller)، والنسخ
     * القديمة بتبعت نص. بنقبل الاتنين، ولو مفيش حاجة بنرجع فاضي.
     */
    private fun briefField(o: org.json.JSONObject, name: String): String {
        val raw = o.opt("brief")
        if (raw == null || raw == org.json.JSONObject.NULL) return ""
        if (raw is org.json.JSONObject) return raw.optString(name).trim()
        val text = raw.toString().trim()
        if (text.startsWith("{")) {
            return try { org.json.JSONObject(text).optString(name).trim() } catch (e: Exception) { "" }
        }
        return if (name == "reason") text else ""
    }
}
