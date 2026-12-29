package com.tamer.tomaside

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import com.tamer.tomaside.transport.Frame
import com.tamer.tomaside.transport.JitterBuffer
import com.tamer.tomaside.transport.WsClient
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * المكالمة الحية: الموبايل ميكروفون تومة وسماعته.
 *
 * - المايك بيتسجّل بـVOICE_COMMUNICATION عشان أندرويد يشغّل إلغاء الصدى
 *   وتقليل الضوضاء بنفسه — أحسن بكتير من إننا نحاول نلغيه بإيدينا.
 * - النظام بيروح لوضع المكالمة (MODE_IN_COMMUNICATION)، والسماعة الداخلية
 *   هي الافتراضي، وفيه تبديل للسماعة الخارجية.
 * - البافر بيمتص الشبكة (JitterBuffer)، والكلام بيتقاس بمستوى الصوت عشان
 *   نعرف نعرض إن المايك شغال وإنه بيتكلم.
 */
class LiveCallService : Service() {

    companion object {
        const val CH_LIVE = "toma_side_live"
        const val NOTIF_LIVE = 4201
        const val RATE = 8000
        const val FRAME_BYTES = 320          // ٢٠ مللي

        @Volatile var active = false
        @Volatile var micOpen = false
        @Volatile var talking = false
        @Volatile var level = 0
        @Volatile var peerSeen = false
        @Volatile var speakerOn = false
        @Volatile var lastError = ""
        @Volatile var framesUp = 0
        @Volatile var framesDown = 0
        @Volatile private var amRef: AudioManager? = null

        /** تبديل السماعة من شاشة المكالمة (الخدمة هي اللي ماسكة الصوت). */
        fun toggleSpeaker(): Boolean {
            speakerOn = !speakerOn
            try { amRef?.isSpeakerphoneOn = speakerOn } catch (e: Exception) {}
            return speakerOn
        }

        fun start(ctx: Context) {
            val i = Intent(ctx, LiveCallService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, LiveCallService::class.java))
        }

        fun liveUrl(ctx: Context): String {
            val base = Settings.get(ctx, "live_url", "wss://toma-live.tom-salawat.workers.dev/ws")
            return base.ifBlank { "wss://toma-live.tom-salawat.workers.dev/ws" }
        }
    }

    private val running = AtomicBoolean(true)
    private val seq = AtomicInteger(0)
    private var ws: WsClient? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var audioManager: AudioManager? = null
    private val jitter = JitterBuffer(frameMs = 20, targetMs = 150, maxMs = 240)
    private var captureThread: Thread? = null
    private var playThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        makeChannel()
        if (!Perm.hasMic(this)) {
            // startForeground لازم يتنفّذ حتى لو مفيش مايك: الخدمة اتفتحت بـ
            // startForegroundService، والنظام بيقتل التطبيق لو ماحلّش الإشعار.
            startForeground(NOTIF_LIVE, notification("مفيش صلاحية مايك"))
            TLog.line(this, "LIVE", "no-mic", "الخدمة اتقفلت — مفيش صلاحية مايك")
            stopSelf()
            return
        }
        startForeground(NOTIF_LIVE, notification("بيفتح المكالمة…"))
        // كل مكالمة بأرقامها: العدادات التراكمية بتخلي اتجاه ميت يبان سليم
        // (أرقام المكالمة اللي فاتت). التصفير هنا قبل أي ثريد.
        framesUp = 0
        framesDown = 0
        lastError = ""
        peerSeen = false
        talking = false
        level = 0
        micOpen = false
        jitter.reset()
        TLog.line(this, "LIVE", "counters-reset", "frames_up=0 frames_down=0 dropped=0 underruns=0")
        active = true
        TLog.line(this, "LIVE", "start", "${LiveCallService.liveUrl(this)} | speaker=$speakerOn")
        // الصوت والسوكيت على ثريد لوحدهم: الاتصال بيعمل I/O وبيلوك، وعلى
        // المين ثريد أندرويد بيرمي NetworkOnMainThreadException — وده كان
        // سبب الكراش أول ما المكالمة الحية تتفتح.
        Thread({
            try {
                setupAudio()
                connect()
            } catch (t: Throwable) {
                lastError = "فتح المكالمة: ${t.javaClass.simpleName}: ${t.message ?: ""}".take(160)
                TLog.line(this, "LIVE", "open-failed", lastError)
            }
        }, "toma-live-open").also { it.isDaemon = true; it.start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        running.set(false)
        active = false
        micOpen = false
        try { ws?.close() } catch (e: Exception) {}
        ws = null
        try { record?.stop(); record?.release() } catch (e: Exception) {}
        record = null
        try { track?.stop(); track?.release() } catch (e: Exception) {}
        track = null
        try {
            audioManager?.mode = AudioManager.MODE_NORMAL
            audioManager?.isSpeakerphoneOn = false
        } catch (e: Exception) {}
        TLog.line(this, "LIVE", "metrics",
            "frames_up=$framesUp frames_down=$framesDown dropped=${jitter.dropped} " +
                "underruns=${jitter.underruns} buffer_max_ms=${jitter.maxDepth * 20} target_ms=${jitter.targetNowMs} err=$lastError")
        super.onDestroy()
    }

    // ------------------------------------------------------------ الصوت
    private fun setupAudio() {
        val am = getSystemService(AudioManager::class.java)
        audioManager = am
        amRef = am
        try {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isSpeakerphoneOn = speakerOn
            am.isMicrophoneMute = false
            TLog.line(this, "LIVE", "audio-mode", "mode=${am.mode} speaker=${am.isSpeakerphoneOn}")
        } catch (e: Exception) {
            lastError = "audio-mode: ${e.message ?: e.javaClass.simpleName}"
            TLog.line(this, "LIVE", "audio-mode-failed", lastError)
        }

        val minBuf = AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 8)
        try {
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf
            )
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                rec.startRecording()
                record = rec
                micOpen = true
                TLog.line(this, "LIVE", "record-state",
                    "initialized | recordingState=${rec.recordingState} | source=VOICE_COMMUNICATION")
                TLog.line(this, "LIVE", "mic-open", "VOICE_COMMUNICATION | ${RATE}Hz")
            } else {
                rec.release()
                lastError = "AudioRecord مش جاهز"
                TLog.line(this, "LIVE", "mic-failed", lastError)
            }
        } catch (e: Exception) {
            lastError = "mic: ${e.message ?: e.javaClass.simpleName}"
            TLog.line(this, "LIVE", "mic-failed", lastError)
        }

        val outBuf = AudioTrack.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 8)
        TLog.line(this, "LIVE", "speaker-open", "buf=$outBuf bytes")
        try {
            val tr = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(outBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            tr.play()
            track = tr
            TLog.line(this, "LIVE", "speaker-ready",
                "state=${tr.state} playState=${tr.playState} rate=${tr.sampleRate} buf=$outBuf")
        } catch (e: Exception) {
            lastError = "speaker: ${e.message ?: e.javaClass.simpleName}"
            TLog.line(this, "LIVE", "speaker-failed", lastError)
        }
    }

    /** مسجّل احتياطي: بعض أجهزة سامسونج بتعمل VOICE_COMMUNICATION من غير داتا. */
    private fun retryMic(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 8)
        return try {
            val rec = AudioRecord(
                MediaRecorder.AudioSource.MIC, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf
            )
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                rec.startRecording()
                TLog.line(this, "LIVE", "mic-retry", "source=MIC | recordingState=${rec.recordingState}")
                rec
            } else {
                rec.release()
                TLog.line(this, "LIVE", "mic-retry-failed", "state=${rec.state}")
                null
            }
        } catch (e: Exception) {
            TLog.line(this, "LIVE", "mic-retry-failed", (e.message ?: e.javaClass.simpleName).take(120))
            null
        }
    }

    // ------------------------------------------------------------ الشبكة
    private fun connect() {
        val client = WsClient(
            liveUrl(this),
            { data ->
                if (Frame.kind(data) == Frame.DOWN) {
                    framesDown += 1
                    jitter.push(Frame.payload(data))
                }
            },
            { text ->
                try {
                    val o = JSONObject(text)
                    if (o.optString("t") == "hello") {
                        val was = peerSeen
                        val now = o.optBoolean("peer", false)
                        peerSeen = now
                        if (now && !was) TLog.line(this, "LIVE", "peer-joined", "الكمبيوتر دخل المكالمة")
                        TLog.line(this, "LIVE", "hello", "peer=$now replayed=${o.optInt("replayed")}")
                    }
                } catch (e: Exception) {
                }
            },
            { reason ->
                lastError = reason
                TLog.line(this, "LIVE", "closed", reason.take(120))
            }
        )
        client.connect()
        client.sendText("{\"role\":\"phone\",\"room\":\"default\",\"resume_from\":0}")
        ws = client
        startThreads()
    }

    private fun startThreads() {
        captureThread = Thread({
            val buf = ByteArray(FRAME_BYTES)
            var nextAt = System.currentTimeMillis()
            var quiet = 0
            var ok = 0
            var zero = 0
            var neg = 0
            var firstFrameLogged = false
            val startedAt = System.currentTimeMillis()
            var retried = false
            TLog.line(this, "LIVE", "capture-start", "record=${record != null}")
            while (running.get()) {
                val rec = record ?: break
                val n = try {
                    rec.read(buf, 0, FRAME_BYTES)
                } catch (e: Exception) {
                    TLog.line(this, "LIVE", "read-failed", (e.message ?: e.javaClass.simpleName).take(120))
                    -1
                }
                if (n <= 0) {
                    if (n == 0) zero++ else neg++
                    // مسجّل بيفتح وبيقول مسجّل ومابيديش ولا بايت؟ بنجرّب المصدر العادي.
                    if (!retried && ok == 0 && System.currentTimeMillis() - startedAt > 1500) {
                        retried = true
                        TLog.line(this, "LIVE", "mic-silent", "zero=$zero neg=$neg — هجرّب MIC")
                        try { rec.stop(); rec.release() } catch (e: Exception) {}
                        val alt = retryMic()
                        if (alt != null) record = alt else micOpen = false
                    }
                    if ((zero + neg) % 50 == 0) {
                        TLog.line(this, "LIVE", "read-empty", "zero=$zero neg=$neg ok=$ok")
                    }
                    Thread.sleep(5)
                    continue
                }
                ok++
                if (!firstFrameLogged) {
                    firstFrameLogged = true
                    TLog.line(this, "LIVE", "first-frame", "n=$n بعد ${System.currentTimeMillis() - startedAt} مللي")
                }
                if (ok % 100 == 0) {
                    TLog.line(this, "LIVE", "uplink", "frames=$ok zero=$zero neg=$neg sent=$framesUp")
                }
                // مستوى الصوت: بسيط وصادق — متوسط القيمة المطلقة
                var sum = 0L
                var i = 0
                while (i + 1 < n) {
                    val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
                    sum += abs(s)
                    i += 2
                }
                level = (sum / (n / 2).coerceAtLeast(1) / 100).toInt().coerceIn(0, 100)
                talking = level > 6
                if (talking) quiet = 0 else quiet += 1
                val c = ws
                if (c == null || !c.isOpen) {
                    if (ok % 100 == 0) TLog.line(this, "LIVE", "ws-not-open", "frames=$ok")
                }
                if (c != null && c.isOpen) {
                    try {
                        c.send(Frame.encode(Frame.UP, seq.getAndIncrement(), buf.copyOf(n)))
                        framesUp += 1
                    } catch (e: Exception) {
                        val why = e.message
                        lastError = if (why.isNullOrBlank()) e.javaClass.simpleName else why
                        TLog.line(this, "LIVE", "send-failed", lastError.take(120))
                    }
                }
                nextAt += 20
                val delay = nextAt - System.currentTimeMillis()
                if (delay > 0) Thread.sleep(delay)
            }
        }, "toma-live-mic").also { it.isDaemon = true; it.start() }

        playThread = Thread({
            // بريفيل صغير قبل ما نسمّع، وإلا أول ثانية بتتقطع
            val deadline = System.currentTimeMillis() + 1000
            while (jitter.depth() < jitter.targetFrames && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            var nextAt = System.currentTimeMillis()
            val silence = ByteArray(FRAME_BYTES)
            while (running.get()) {
                // البافر فاضي؟ بنستنى لغاية ٣٠ مللي قبل ما نكتب سكوت:
                // الفريم غالبًا على السكة، والسكوت الفوري هو اللي بيتحسب underrun.
                var frame = jitter.pop()
                if (frame == null) {
                    val until = System.currentTimeMillis() + 30
                    while (frame == null && System.currentTimeMillis() < until) {
                        Thread.sleep(5)
                        frame = jitter.pop()
                    }
                    if (frame == null) jitter.noteUnderrun()
                }
                val outFrame = frame ?: silence
                try {
                    track?.write(outFrame, 0, outFrame.size)
                } catch (e: Exception) {
                    lastError = "write: ${e.message ?: e.javaClass.simpleName}"
                }
                nextAt += 20
                val delay = nextAt - System.currentTimeMillis()
                if (delay > 0) Thread.sleep(delay)
            }
        }, "toma-live-speaker").also { it.isDaemon = true; it.start() }
    }

    // ------------------------------------------------------------ إشعار
    private fun makeChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_LIVE, "مكالمة تومة الحية", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_LIVE)
        else Notification.Builder(this)
        return b.setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("مكالمة تومة")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }
}
