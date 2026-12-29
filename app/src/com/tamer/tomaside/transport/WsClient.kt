package com.tamer.tomaside.transport

import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * عميل WebSocket بسيط — RFC 6455، بالحاجات اللي في جافا نفسها.
 *
 * ليه مكتوب بإيدنا: التطبيق من غير AndroidX (يعني مفيش OkHttp)، وأندرويد
 * مافيهوش java.net.http. اللي محتاجينه صغير: مصافحة، فريمات، ping/pong، وقفل.
 *
 * الملف ده من غير أي حاجة من أندرويد، فبيتختبر على الكمبيوتر بنفس الكود.
 */
class WsClient(
    private val url: String,
    private val onBinary: (ByteArray) -> Unit,
    private val onText: (String) -> Unit,
    private val onClosed: (String) -> Unit
) {
    @Volatile private var socket: Socket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null
    @Volatile var isOpen = false
        private set

    private val writeLock = Any()
    private var reader: Thread? = null
    private val random = SecureRandom()

    /** لوج اختياري للمستدعي (مش بنطبع أي مفتاح). */
    var onLog: ((String) -> Unit)? = null

    fun connect(timeoutMs: Int = 15000) {
        val uri = URI(url)
        val secure = uri.scheme.equals("wss", true)
        val host = uri.host
        val port = if (uri.port > 0) uri.port else if (secure) 443 else 80
        // الاستعلام جزء من الطلب: من غيره المفتاح بيضيع والسيرفر بيرد
        // ١٠٠٨ Permission denied على طول. rawPath لوحده بيرمي ?key=...
        val basePath = if (uri.rawPath.isNullOrEmpty()) "/" else uri.rawPath
        val path = basePath + (uri.rawQuery?.let { "?" + it } ?: "")

        val raw = Socket()
        raw.tcpNoDelay = true
        raw.connect(InetSocketAddress(host, port), timeoutMs)
        val sock: Socket = if (secure) {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = factory.createSocket(raw, host, port, true) as SSLSocket
            ssl.useClientMode = true
            val params = ssl.sslParameters
            params.serverNames = listOf(javax.net.ssl.SNIHostName(host))
            ssl.sslParameters = params
            ssl.startHandshake()
            ssl
        } else raw
        sock.soTimeout = 0

        val out = sock.getOutputStream()
        val inp = sock.getInputStream()

        val key = ByteArray(16)
        random.nextBytes(key)
        val keyB64 = Base64.getEncoder().encodeToString(key)
        val request = buildString {
            append("GET ").append(path).append(" HTTP/1.1\r\n")
            append("Host: ").append(host).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(keyB64).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("User-Agent: TomaSide/1.1\r\n")
            append("\r\n")
        }
        // الهيدرز بتتبعت للمستدعي عشان تتحط في اللوج ونقارنها بطلب شغال
        val shown = request.replace("\r\n", " · ")
            .replace("Sec-WebSocket-Key: " + keyB64, "Sec-WebSocket-Key: <16b>")
            .replace(Regex("(key=)[^& ]+"), "$1<redacted>")
        onLog?.invoke(shown.take(360))
        out.write(request.toByteArray(Charsets.US_ASCII))
        out.flush()

        val head = readHeaders(inp)
        val firstLine = head.lineSequence().firstOrNull() ?: ""
        if (!firstLine.contains("101")) {
            throw IllegalStateException("المصافحة فشلت: $firstLine")
        }

        socket = sock
        input = inp
        output = out
        isOpen = true

        reader = Thread({
            try {
                readLoop(inp)
            } catch (e: Exception) {
                if (isOpen) onClosed(e.message ?: e.javaClass.simpleName)
            } finally {
                isOpen = false
                try { sock.close() } catch (e: Exception) {}
            }
        }, "toma-ws-reader").also { it.isDaemon = true; it.start() }
    }

    fun send(bytes: ByteArray) {
        val out = output ?: throw IllegalStateException("مفيش اتصال")
        val frame = maskFrame(0x2, bytes)
        synchronized(writeLock) {
            out.write(frame)
            out.flush()
        }
    }

    fun sendText(text: String) {
        val out = output ?: throw IllegalStateException("مفيش اتصال")
        val frame = maskFrame(0x1, text.toByteArray(Charsets.UTF_8))
        synchronized(writeLock) {
            out.write(frame)
            out.flush()
        }
    }

    fun close() {
        isOpen = false
        try {
            val out = output
            if (out != null) synchronized(writeLock) { out.write(maskFrame(0x8, ByteArray(0))); out.flush() }
        } catch (e: Exception) {
        }
        try { socket?.close() } catch (e: Exception) {}
    }

    // ------------------------------------------------------------ داخلي
    private fun readHeaders(inp: InputStream): String {
        val sb = StringBuilder()
        var last4 = 0
        while (sb.length < 8192) {
            val b = inp.read()
            if (b < 0) break
            sb.append(b.toChar())
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) break
        }
        return sb.toString()
    }

    private fun readLoop(inp: InputStream) {
        while (isOpen) {
            val b0 = inp.read()
            if (b0 < 0) break
            val b1 = inp.read()
            if (b1 < 0) break
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                len = ((inp.read() shl 8) or inp.read()).toLong()
            } else if (len == 127L) {
                var v = 0L
                for (i in 0 until 8) v = (v shl 8) or inp.read().toLong()
                len = v
            }
            val mask = if (masked) ByteArray(4).also { inp.readFully(it) } else null
            val payload = ByteArray(len.toInt())
            inp.readFully(payload)
            if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()

            when (opcode) {
                0x1 -> onText(String(payload, Charsets.UTF_8))
                0x2 -> onBinary(payload)
                0x8 -> {
                    // القفل بيحمل كود وسبب — من غيرهم إحنا بنخمّن
                    var code = 0
                    if (payload.size >= 2) {
                        code = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                    }
                    val why = if (payload.size > 2)
                        String(payload, 2, payload.size - 2, Charsets.UTF_8) else ""
                    onClosed("close code=$code reason=${why.ifEmpty { "مفيش" }}")
                    return
                }
                0x9 -> synchronized(writeLock) {
                    output?.write(maskFrame(0xA, payload)); output?.flush()
                }
                else -> { /* pong أو حاجة تانية: مش مهمة */ }
            }
        }
        onClosed("الاتصال اتقفل")
    }

    private fun InputStream.readFully(buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = read(buf, off, buf.size - off)
            if (n < 0) throw IllegalStateException("اتقطع في نص الفريم")
            off += n
        }
    }

    private fun maskFrame(opcode: Int, payload: ByteArray): ByteArray {
        val header = ArrayList<Byte>(payload.size + 14)
        header.add((0x80 or opcode).toByte())
        val maskBit = 0x80
        when {
            payload.size < 126 -> header.add((maskBit or payload.size).toByte())
            payload.size < 65536 -> {
                header.add((maskBit or 126).toByte())
                header.add(((payload.size shr 8) and 0xFF).toByte())
                header.add((payload.size and 0xFF).toByte())
            }
            else -> {
                header.add((maskBit or 127).toByte())
                for (i in 7 downTo 0) header.add(((payload.size.toLong() ushr (8 * i)) and 0xFF).toByte())
            }
        }
        val mask = ByteArray(4)
        random.nextBytes(mask)
        header.addAll(mask.toList())
        val out = ByteArray(header.size + payload.size)
        for (i in header.indices) out[i] = header[i]
        for (i in payload.indices) out[header.size + i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        return out
    }
}
