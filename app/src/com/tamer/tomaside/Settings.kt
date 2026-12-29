package com.tamer.tomaside

import android.content.Context
import java.io.File

/**
 * إعدادات تومة جانبي — نفس شكل ملف sip.txt في المشروع: سطر key=value،
 * تعليقات بـ#، وعلامات تنصيص بتتشال. الملف هو الأصل، والـSharedPreferences
 * نسخة سريعة للقراءة.
 *
 * الملف: <files>/toma_side.txt
 */
object Settings {

    const val DEFAULT_RELAY = "https://toma-side.tom-salawat.workers.dev"
    private const val PREFS = "toma_side"

    /** نفس أسماء مفاتيح sip.txt للمشروع + مفاتيح الريلاي. */
    val KEYS = listOf(
        "relay_url", "relay_key", "poll_seconds", "device",
        "user", "domain", "target", "transport", "armed"
    )

    fun file(ctx: Context): File = File(ctx.filesDir, "toma_side.txt")
    fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** الملف → الذاكرة. بيتنادى أول ما البرنامج يفتح. */
    fun load(ctx: Context) {
        val f = file(ctx)
        if (!f.exists()) {
            defaults(ctx)
            return
        }
        val map = parse(runCatching { f.readText() }.getOrDefault(""))
        val e = prefs(ctx).edit()
        for ((k, v) in map) if (KEYS.contains(k)) e.putString(k, v)
        e.apply()
        defaults(ctx)
    }

    /** الذاكرة → الملف، بنفس الشكل. */
    fun save(ctx: Context) {
        val p = prefs(ctx)
        val sb = StringBuilder()
        sb.append("# تومة جانبي — نفس شكل sip.txt: سطر key=value\n")
        for (k in KEYS) {
            val v = p.getString(k, null) ?: continue
            sb.append(k).append('=').append(v).append('\n')
        }
        runCatching { file(ctx).writeText(sb.toString()) }
    }

    fun get(ctx: Context, key: String, def: String = ""): String =
        prefs(ctx).getString(key, def) ?: def

    fun set(ctx: Context, key: String, value: String) {
        prefs(ctx).edit().putString(key, value).apply()
        save(ctx)
    }

    fun relayUrl(ctx: Context): String {
        val v = get(ctx, "relay_url", DEFAULT_RELAY).trim().trimEnd('/')
        return if (v.isEmpty()) DEFAULT_RELAY else v
    }

    fun relayKey(ctx: Context): String = get(ctx, "relay_key", "").trim()

    fun pollSeconds(ctx: Context): Int {
        val v = get(ctx, "poll_seconds", "2").toIntOrNull() ?: 2
        return v.coerceIn(1, 30)
    }

    fun armed(ctx: Context): Boolean = get(ctx, "armed", "0") == "1"

    private fun defaults(ctx: Context) {
        val p = prefs(ctx)
        val e = p.edit()
        if (p.getString("relay_url", null).isNullOrBlank()) e.putString("relay_url", DEFAULT_RELAY)
        if (p.getString("poll_seconds", null).isNullOrBlank()) e.putString("poll_seconds", "2")
        if (p.getString("device", null).isNullOrBlank()) e.putString("device", android.os.Build.MODEL ?: "android")
        if (p.getString("user", null).isNullOrBlank()) e.putString("user", "toma-tom")
        if (p.getString("domain", null).isNullOrBlank()) e.putString("domain", "sip.linphone.org")
        if (p.getString("target", null).isNullOrBlank()) e.putString("target", "tamermohamed")
        if (p.getString("transport", null).isNullOrBlank()) e.putString("transport", "tls")
        e.apply()
        if (!file(ctx).exists()) save(ctx)
    }

    /** نفس قراءة sip.txt: BOM، \r، تعليقات، تنصيص، ومسافات حوالين = */
    fun parse(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val body = text.replace("\uFEFF", "")
        for (raw in body.split("\n")) {
            val line = raw.replace("\r", "").trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            val i = line.indexOf('=')
            if (i <= 0) continue
            val k = line.substring(0, i).trim().lowercase()
            var v = line.substring(i + 1).trim()
            v = v.trim('"', '\'', '\u201c', '\u201d', '\u2018', '\u2019', '`').trim()
            if (k.isNotEmpty()) out[k] = v
        }
        return out
    }
}
