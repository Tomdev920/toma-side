package com.example.data

import android.content.Context
import android.os.Build
import java.io.File

object SettingsStore {
    const val DEFAULT_RELAY = "https://toma-side.tom-salawat.workers.dev"
    const val DEFAULT_VOICE = "Leda"
    const val DEFAULT_TARGET = "tamermohamed"
    private const val PREFS = "toma_side"

    // Note: relay_key is encrypted via Keystore and NEVER written to plain toma_side.txt
    val PLAIN_FILE_KEYS = listOf(
        "relay_url", "poll_seconds", "device",
        "user", "domain", "target", "transport", "armed",
        "auto_answer", "vibrate", "volume", "voice_name"
    )

    private val SECRET_KEYS = setOf("relay_key", "gemini_keys_json")
    private val RUNTIME_ONLY_KEYS = setOf("last_seen", "gemini_active")

    // كل أصوات Gemini Live المتاحة (30 صوت)
    val AVAILABLE_VOICES = listOf(
        "Zephyr", "Puck", "Charon", "Kore", "Fenrir", "Leda", "Orus", "Aoede",
        "Callirrhoe", "Autonoe", "Enceladus", "Iapetus", "Umbriel", "Algieba",
        "Despina", "Erinome", "Algenib", "Rasalgethi", "Laomedeia", "Achernar",
        "Alnilam", "Schedar", "Gacrux", "Pulcherrima", "Achird", "Zubenelgenubi",
        "Vindemiatrix", "Sadachbia", "Sadaltager", "Sulafat"
    )

    fun file(ctx: Context): File = File(ctx.filesDir, "toma_side.txt")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val f = file(ctx)
        if (!f.exists()) {
            ensureDefaults(ctx)
            return
        }
        val map = parse(runCatching { f.readText() }.getOrDefault(""))
        val e = prefs(ctx).edit()
        for ((k, v) in map) {
            when {
                SECRET_KEYS.contains(k) -> if (v.isNotEmpty()) e.putString(k, SecretCipher.encrypt(v))
                PLAIN_FILE_KEYS.contains(k) -> e.putString(k, v)
            }
        }
        e.apply()
        ensureDefaults(ctx)
        // Migrate away from any legacy plain-text relay_key on disk
        if (map.containsKey("relay_key")) saveFile(ctx)
    }

    fun saveFile(ctx: Context) {
        val p = prefs(ctx)
        val sb = StringBuilder()
        sb.append("# تومة جانبي — ملف الإعدادات غير الحساسة فقط\n")
        for (k in PLAIN_FILE_KEYS) {
            val v = p.getString(k, null) ?: continue
            sb.append(k).append('=').append(v).append('\n')
        }
        runCatching { file(ctx).writeText(sb.toString()) }
    }

    fun get(ctx: Context, key: String, def: String = ""): String {
        val raw = prefs(ctx).getString(key, null) ?: return def
        return if (SECRET_KEYS.contains(key)) SecretCipher.decrypt(raw).ifEmpty { def } else raw
    }

    fun set(ctx: Context, key: String, value: String) {
        val stored = if (SECRET_KEYS.contains(key)) SecretCipher.encrypt(value) else value
        prefs(ctx).edit().putString(key, stored).apply()
        // Avoid unnecessary flash writes on runtime counters (last_seen, active index) or secrets
        if (!SECRET_KEYS.contains(key) && !RUNTIME_ONLY_KEYS.contains(key)) {
            saveFile(ctx)
        }
    }

    fun relayUrl(ctx: Context): String {
        val v = get(ctx, "relay_url", DEFAULT_RELAY).trim().trimEnd('/')
        return if (v.isEmpty()) DEFAULT_RELAY else v
    }

    fun relayKey(ctx: Context): String = get(ctx, "relay_key", "").trim()

    fun pollSeconds(ctx: Context): Int =
        (get(ctx, "poll_seconds", "3").toIntOrNull() ?: 3).coerceIn(2, 30)

    fun target(ctx: Context): String = get(ctx, "target", DEFAULT_TARGET).ifBlank { DEFAULT_TARGET }

    fun device(ctx: Context): String = get(ctx, "device", Build.MODEL ?: "android")

    /** اسم الخط المختار (مفتاح من TomaFontFamilies). */
    fun fontName(ctx: Context): String = get(ctx, "font_name", "Cairo").ifBlank { "Cairo" }

    fun voiceName(ctx: Context): String = get(ctx, "voice_name", DEFAULT_VOICE).ifBlank { DEFAULT_VOICE }

    fun volume(ctx: Context): Int = (get(ctx, "volume", "80").toIntOrNull() ?: 80).coerceIn(0, 100)

    fun armed(ctx: Context): Boolean = get(ctx, "armed", "0") == "1"

    fun autoAnswer(ctx: Context): Boolean = get(ctx, "auto_answer", "0") == "1"

    fun vibrate(ctx: Context): Boolean = get(ctx, "vibrate", "1") == "1"

    private fun ensureDefaults(ctx: Context) {
        val p = prefs(ctx)
        val e = p.edit()
        if (p.getString("relay_url", null).isNullOrBlank()) e.putString("relay_url", DEFAULT_RELAY)
        if (p.getString("poll_seconds", null).isNullOrBlank()) e.putString("poll_seconds", "3")
        if (p.getString("device", null).isNullOrBlank()) e.putString("device", Build.MODEL ?: "android")
        if (p.getString("user", null).isNullOrBlank()) e.putString("user", "toma-tom")
        if (p.getString("domain", null).isNullOrBlank()) e.putString("domain", "sip.linphone.org")
        if (p.getString("target", null).isNullOrBlank()) e.putString("target", DEFAULT_TARGET)
        if (p.getString("transport", null).isNullOrBlank()) e.putString("transport", "tls")
        if (p.getString("volume", null).isNullOrBlank()) e.putString("volume", "80")
        if (p.getString("vibrate", null).isNullOrBlank()) e.putString("vibrate", "1")
        if (p.getString("auto_answer", null).isNullOrBlank()) e.putString("auto_answer", "0")
        if (p.getString("voice_name", null).isNullOrBlank()) e.putString("voice_name", DEFAULT_VOICE)
        e.apply()
        if (!file(ctx).exists()) saveFile(ctx)
    }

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
