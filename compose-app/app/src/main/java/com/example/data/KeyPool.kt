package com.example.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

object KeyPool {
    data class Entry(
        val label: String,
        val key: String,
        val dropped: Boolean = false
    ) {
        val masked: String
            get() = if (key.length > 10) "${key.take(6)}••••${key.takeLast(4)}" else "••••••••"
    }

    // A Gemini key is a run of 20+ characters from the key alphabet. Everything else
    // (spaces, newlines, commas, quotes, "key:" prefixes, bullets) is a separator, so a
    // whole block of keys pasted at once still becomes one entry per key.
    private val KEY_TOKEN = Regex("[A-Za-z0-9_\\-]{20,}")

    fun parse(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        for (raw in text.split('\n', '\r')) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val tokens = KEY_TOKEN.findAll(line).map { it.value }.toList()
            if (tokens.isEmpty()) continue
            var label = ""
            if (tokens.size == 1) {
                val eq = line.indexOf('=')
                if (eq in 1 until line.length) {
                    val before = line.substring(0, eq).trim()
                    if (before.isNotEmpty() && before.length <= 24 && !KEY_TOKEN.containsMatchIn(before)) {
                        label = before
                    }
                }
            }
            for (t in tokens) out.add(Entry(label.ifEmpty { "key-${out.size + 1}" }, t))
        }
        return out
    }

    fun classify(message: String): String {
        val t = message.lowercase()
        if (t.contains("429") || t.contains("resource_exhausted") || t.contains("quota") ||
            t.contains("rate limit") || t.contains("too many requests")
        ) return "spent"
        if (t.contains("1008") || t.contains("permission denied on the service") ||
            t.contains("permission_denied") || t.contains("service_disabled")
        ) return "refused"
        if (t.contains("401") || t.contains("403") || t.contains("400") ||
            t.contains("api_key_invalid") || t.contains("api key not valid") ||
            t.contains("invalid api key")
        ) return "invalid"
        return "other"
    }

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

    fun load(ctx: Context): List<Entry> {
        val raw = SettingsStore.get(ctx, "gemini_keys_json", "")
        val out = ArrayList<Entry>()
        if (raw.isEmpty()) return out
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Entry(o.optString("label"), o.optString("key"), o.optBoolean("dropped", false)))
            }
        }
        return out
    }

    fun save(ctx: Context, list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(JSONObject().put("label", e.label).put("key", e.key).put("dropped", e.dropped))
        }
        SettingsStore.set(ctx, "gemini_keys_json", arr.toString())
    }

    fun fingerprint(key: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return buildString {
            for (i in 0 until 4) append(String.format("%02x", d[i]))
        }
    }

    fun activeIndex(ctx: Context): Int = SettingsStore.get(ctx, "gemini_active", "0").toIntOrNull() ?: 0

    fun markGood(ctx: Context, index: Int) = SettingsStore.set(ctx, "gemini_active", index.toString())

    fun usableCount(ctx: Context): Int = load(ctx).count { !it.dropped }
}
