package com.example.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TLog {
    private const val MAX_LINES = 600
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val lock = Any()

    fun file(ctx: Context): File {
        val dir = File(ctx.filesDir, "logs")
        runCatching { dir.mkdirs() }
        return File(dir, "toma_side.log")
    }

    fun line(ctx: Context, tag: String, detail: String = "", extra: String = "") {
        val row = String.format(
            Locale.US,
            "%s | %s | %s | %s\n",
            stamp.format(Date()),
            tag.uppercase(Locale.US),
            clean(detail),
            clean(extra)
        )
        synchronized(lock) {
            runCatching {
                val f = file(ctx)
                f.appendText(row)
                val lines = f.readLines()
                if (lines.size > MAX_LINES) {
                    f.writeText(lines.takeLast(MAX_LINES).joinToString("\n") + "\n")
                }
            }
        }
    }

    fun tail(ctx: Context, n: Int = 120): String = synchronized(lock) {
        runCatching {
            val f = file(ctx)
            if (!f.exists()) return@synchronized ""
            f.readLines().takeLast(n).joinToString("\n")
        }.getOrDefault("")
    }

    fun clear(ctx: Context) {
        synchronized(lock) {
            runCatching {
                val f = file(ctx)
                if (f.exists()) f.writeText("")
            }
        }
    }

    private fun clean(t: String): String =
        t.replace("\r", " ").replace("\n", " ").take(400)
}
