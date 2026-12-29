package com.tamer.tomaside.transport

/**
 * فريم الصوت على السلك — نفس العقد اللي في relay/live_worker.js وفي live/server.py:
 *   1 بايت نوع + 4 بايت رقم متسلسل (little endian) + الصوت
 *     1 = موبايل → كمبيوتر
 *     2 = كمبيوتر → موبايل
 *     3 = تحكم (JSON)
 * الملف ده Kotlin عادي من غير أي حاجة من أندرويد، عشان يختبر على الكمبيوتر
 * بنفس الكود اللي بيروح في الـAPK.
 */
object Frame {
    const val UP = 1        // من الموبايل
    const val DOWN = 2      // للموبايل
    const val CTRL = 3

    fun encode(kind: Int, seq: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArray(5 + payload.size)
        out[0] = kind.toByte()
        out[1] = (seq and 0xFF).toByte()
        out[2] = ((seq ushr 8) and 0xFF).toByte()
        out[3] = ((seq ushr 16) and 0xFF).toByte()
        out[4] = ((seq ushr 24) and 0xFF).toByte()
        System.arraycopy(payload, 0, out, 5, payload.size)
        return out
    }

    fun kind(data: ByteArray): Int = if (data.isEmpty()) -1 else data[0].toInt() and 0xFF

    fun seq(data: ByteArray): Int {
        if (data.size < 5) return 0
        return (data[1].toInt() and 0xFF) or
            ((data[2].toInt() and 0xFF) shl 8) or
            ((data[3].toInt() and 0xFF) shl 16) or
            ((data[4].toInt() and 0xFF) shl 24)
    }

    fun payload(data: ByteArray): ByteArray =
        if (data.size <= 5) ByteArray(0) else data.copyOfRange(5, data.size)
}
