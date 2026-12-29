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
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.tamer.tomaside.transport.JitterBuffer
import com.tamer.tomaside.transport.WsClient
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * المكالمة المباشرة: الموبايل بيكلم Gemini Live من غير كمبيوتر في النص.
 *
 * - التوكن قصير العمر بيتولد على الريلاي (المفتاح مابينزلش التطبيق أبدًا).
 * - داخل: 16kHz PCM، خارج: 24kHz PCM — كل واحد بمعدله، مفيش تحويل.
 * - الجلسة بتنتهي بعد ١٥ دقيقة: بنحذّر على ١٣ وبنفتح جلسة جديدة على ١٤.
 * - الخدمة فورجراوند + wake lock، فالمكالمة بتكمل والشاشة مقفولة.
 */
class DirectCallService : Service() {

    companion object {
        const val CH_DIRECT = "toma_side_direct"
        const val NOTIF_DIRECT = 4202
        const val IN_RATE = 16000
        const val OUT_RATE = 24000
        const val IN_CHUNK = 3200          // ١٠٠ مللي @16k
        const val OUT_FRAME = 960          // ٢٠ مللي @24k

        @Volatile var active = false
        @Volatile var micOpen = false
        @Volatile var talking = false
        @Volatile var level = 0
        @Volatile var lastError = ""
        @Volatile var warning = ""
        @Volatile var ready = false
        @Volatile var framesUp = 0
        @Volatile var framesDown = 0
        @Volatile var bytesDown = 0
        @Volatile var sessions = 1
        @Volatile var speakerOn = false
        /** سياق المكالمة اللي الكمبيوتر بعته — بيدخل في جلسة جيميني. */
        @Volatile var briefReason = ""
        @Volatile var briefOpening = ""
        @Volatile var briefContext = ""
        @Volatile var briefCaller = ""
        /** رقم المكالمة عند الريلاي — عشان النص يرجع له بعد القفل. */
        @Volatile var callId = ""
        /** كتم المايك: بنبعت سكوت بدل الصوت، والاتصال بيفضل شغال. */
        @Volatile var muted = false
        /** الصوت: اسم بريفست من جيميني. الافتراضي Aoede، ويتغيّر من الإعدادات. */
        @Volatile var voice = Gemini.VOICE
        @Volatile private var amRef: AudioManager? = null

        /**
         * تبديل حقيقي بين السماعة الخارجية وسماعة الأذن: في وضع
         * MODE_IN_COMMUNICATION الخاصية دي هي اللي بتوجّه الصوت، وبتفضل
         * ماسكة طول المكالمة لحد ما نتغيّرها أو نقفل.
         */
        fun toggleSpeaker(): Boolean = setSpeaker(!speakerOn)

        fun setSpeaker(on: Boolean): Boolean {
            speakerOn = on
            try {
                amRef?.isSpeakerphoneOn = on
                // في أندرويد ١٢+ الطريق الرسمي للاختيار، وبنستخدمه لو موجود
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    val am = amRef
                    if (am != null) {
                        val want = if (on)
                            android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                        else android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                        for (d in am.availableCommunicationDevices) {
                            if (d.type == want) { am.setCommunicationDevice(d); break }
                        }
                    }
                }
            } catch (e: Exception) {
                // مشكلة في التوجيه مايوقفش المكالمة
            }
            return on
        }

        fun start(ctx: Context) {
            val i = Intent(ctx, DirectCallService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, DirectCallService::class.java))
        }
    }

    private val running = AtomicBoolean(true)
    private val rotating = AtomicBoolean(false)
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    @Volatile private var lastDownAt = 0L
    @Volatile private var skippedForToma = 0
    @Volatile private var aecOn = false
    /** مكالمة تانية خدت التركيز: بنوقف التشغيل والمايك مؤقتًا. */
    @Volatile private var paused = false
    /** بوابة المايك: مفتوحة = بنبعت، مقفولة = تومة بيتكلم. */
    @Volatile private var gateOpen = true
    private var focusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var ws: WsClient? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var am: AudioManager? = null
    private var wake: PowerManager.WakeLock? = null
    private val jitter = JitterBuffer(frameMs = 20, targetMs = 200, maxMs = 1200)
    private val turns = java.util.Collections.synchronizedList(ArrayList<org.json.JSONObject>())
    private val tomaBuf = StringBuilder()
    @Volatile private var sessionStart = 0L
    @Volatile private var warned = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        makeChannel()
        if (!Perm.hasMic(this)) {
            startForeground(NOTIF_DIRECT, notification("مفيش صلاحية مايك"))
            TLog.line(this, "DIRECT", "no-mic", "الخدمة اتقفلت — مفيش صلاحية مايك")
            stopSelf()
            return
        }
        startForeground(NOTIF_DIRECT, notification("بيتصل بتومة…"))
        framesUp = 0; framesDown = 0; bytesDown = 0; sessions = 1
        lastError = ""; warning = ""; ready = false; micOpen = false
        jitter.reset()
        active = true
        try {
            wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "toma:direct").also { it.acquire() }
        } catch (e: Exception) {
            TLog.line(this, "DIRECT", "wake-failed", errText(e))
        }
        voice = Settings.get(this, "voice", Gemini.VOICE).ifBlank { Gemini.VOICE }
        TLog.line(this, "DIRECT", "start", "voice=$voice")
        Thread({
            try {
                openAudio()
                openWithRotation()
                startThreads()
                watchClock()
            } catch (t: Throwable) {
                fail("فتح المكالمة: ${t.javaClass.simpleName}: ${t.message ?: ""}")
            }
        }, "toma-direct-open").also { it.isDaemon = true; it.start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        running.set(false)
        active = false
        ready = false
        micOpen = false
        try { ws?.close() } catch (e: Exception) {}
        ws = null
        try { aec?.enabled = false; aec?.release() } catch (e: Exception) {}
        try { ns?.enabled = false; ns?.release() } catch (e: Exception) {}
        aec = null; ns = null
        try { record?.stop(); record?.release() } catch (e: Exception) {}
        record = null
        try { track?.stop(); track?.release() } catch (e: Exception) {}
        track = null
        try {
            am?.mode = AudioManager.MODE_NORMAL
            am?.isSpeakerphoneOn = false
            speakerOn = false
            focusListener?.let { runCatching { am?.abandonAudioFocus(it) } }
            focusListener = null
        } catch (e: Exception) {}
        try { if (wake?.isHeld == true) wake?.release() } catch (e: Exception) {}
        // onDestroy بيشتغل على المين ثريد: أي شبكة هنا بترمي
        // NetworkOnMainThreadException، فالنص بيروح على ثريد لوحده.
        try {
            val ctx = applicationContext
            val cid = callId
            val turnsCopy = ArrayList<org.json.JSONObject>()
            synchronized(turns) { for (t in turns) turnsCopy.add(t) }
            if (cid.isNotEmpty() && turnsCopy.isNotEmpty()) {
                Thread({ postTranscriptNow(ctx, cid, turnsCopy) }, "toma-transcript").start()
            }
        } catch (e: Exception) {}
        try {
            val secs = if (sessionStart > 0) ((System.currentTimeMillis() - sessionStart) / 1000).toInt() else 0
            val first = turns.firstOrNull { it.optString("who") == "user" }?.optString("text").orEmpty()
            CallLog.add(this, if (lastError.isEmpty()) "direct" else "missed", secs,
                first.ifEmpty { if (lastError.isEmpty()) "مكالمة مباشرة" else lastError.take(60) })
        } catch (e: Exception) {}
        TLog.line(this, "DIRECT", "metrics",
            "sessions=$sessions frames_up=$framesUp frames_down=$framesDown bytes_down=$bytesDown " +
                "dropped=${jitter.dropped} underruns=${jitter.underruns} err=$lastError")
        super.onDestroy()
    }

    // ---------------------------------------------------------------- الصوت
    private fun openAudio() {
        val mgr = getSystemService(AudioManager::class.java)
        am = mgr
        amRef = mgr
        try {
            mgr.mode = AudioManager.MODE_IN_COMMUNICATION
            mgr.isSpeakerphoneOn = speakerOn
            mgr.isMicrophoneMute = false
            mgr.isSpeakerphoneOn = speakerOn
            // تركيز الصوت: مكالمة تانية بتيجي لازم توقفنا، ولما ترجع نكمل
            val l = object : AudioManager.OnAudioFocusChangeListener {
                override fun onAudioFocusChange(change: Int) {
                    when (change) {
                        AudioManager.AUDIOFOCUS_LOSS -> {
                            paused = true
                            TLog.line(this@DirectCallService, "DIRECT", "focus", "loss — وقفت")
                        }
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                            paused = true
                            TLog.line(this@DirectCallService, "DIRECT", "focus", "loss-transient — وقفت")
                        }
                        AudioManager.AUDIOFOCUS_GAIN -> {
                            paused = false
                            TLog.line(this@DirectCallService, "DIRECT", "focus", "gain — كملت")
                        }
                    }
                }
            }
            focusListener = l
            val got = mgr.requestAudioFocus(
                l, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN
            )
            TLog.line(this, "DIRECT", "focus", "request=$got")
            if (got != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                // ماقدرناش ناخد التركيز: المكالمة تكمل عادي
                paused = false
            }
            TLog.line(this, "DIRECT", "audio-mode",
                "mode=${mgr.mode} speaker=${mgr.isSpeakerphoneOn} (route=${if (speakerOn) "speaker" else "earpiece"})")
        } catch (e: Exception) {
            TLog.line(this, "DIRECT", "audio-mode-failed", errText(e))
        }
        val minBuf = AudioRecord.getMinBufferSize(
            IN_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(IN_CHUNK * 4)
        try {
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, IN_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf
            )
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                rec.startRecording()
                record = rec
                micOpen = true
                // إلغاء الصدى: من غير كده الموبايل بيسمع تومة من السماعة
                // ويفتكر إنه المستخدم، فتومة بيقاطع نفسه.
                try {
                    val aecOk = AcousticEchoCanceler.isAvailable()
                    if (aecOk) {
                        aec = AcousticEchoCanceler.create(rec.audioSessionId)
                        aec?.enabled = true
                    }
                    val nsOk = NoiseSuppressor.isAvailable()
                    if (nsOk) {
                        ns = NoiseSuppressor.create(rec.audioSessionId)
                        ns?.enabled = true
                    }
                    aecOn = aec?.enabled == true
                    TLog.line(this, "DIRECT", "aec",
                        "available=$aecOk enabled=${aec?.enabled} | ns=$nsOk/${ns?.enabled}")
                } catch (e: Exception) {
                    TLog.line(this, "DIRECT", "aec-failed", errText(e))
                }
                TLog.line(this, "DIRECT", "mic-open", "VOICE_COMMUNICATION | ${IN_RATE}Hz")
            } else {
                rec.release()
                TLog.line(this, "DIRECT", "mic-failed", "AudioRecord مش جاهز")
            }
        } catch (e: Exception) {
            TLog.line(this, "DIRECT", "mic-failed", errText(e))
        }
        val outBuf = AudioTrack.getMinBufferSize(
            OUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(OUT_FRAME * 8)
        TLog.line(this, "DIRECT", "speaker-open", "buf=$outBuf bytes rate=$OUT_RATE")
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
                        .setSampleRate(OUT_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(outBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            tr.play()
            track = tr
            TLog.line(this, "DIRECT", "speaker-ready",
                "state=${tr.state} playState=${tr.playState} rate=${tr.sampleRate} buf=$outBuf")
        } catch (e: Exception) {
            TLog.line(this, "DIRECT", "speaker-failed", errText(e))
        }
    }

    // -------------------------------------------------------------- الشبكة
    private fun tokenUrl(): String =
        Settings.get(this, "token_url", "https://toma-live.tom-salawat.workers.dev/token")
            .ifBlank { "https://toma-live.tom-salawat.workers.dev/token" }

    /**
     * المفاتيح محلية في التطبيق (زي الديسكتوب)، والدوران لزق: بنفضل آخر
     * مفتاح نجح، وبننقل لغيره بس لما جوجل ترفضه.
     */
    private fun openWithRotation() {
        val list = KeyPool.load(this)
        if (list.isEmpty()) {
            fail("مفيش مفاتيح جيميني — افتح الإعدادات وحط المفاتيح (سطر لكل مفتاح)")
            return
        }
        var idx = KeyPool.firstUsable(list, KeyPool.activeIndex(this))
        if (idx < 0) {
            fail("كل مفاتيح جيميني اتشالت (غلط) — حط مفتاح جديد من الإعدادات")
            return
        }
        var tries = 0
        while (running.get() && tries < list.size) {
            tries += 1
            val entry = list[idx]
            try {
                TLog.line(this, "DIRECT", "key-info",
                    "#${idx + 1}/${list.size} len=${entry.key.length} fp=${KeyPool.fingerprint(entry.key)}")
                openSession(entry.key)
                KeyPool.markGood(this, idx)
                TLog.line(this, "DIRECT", "key-ok", "المفتاح رقم ${idx + 1} من ${list.size}")
                return
            } catch (t: Throwable) {
                val kind = KeyPool.classify(t.message ?: t.javaClass.simpleName)
                // اللوج بيقول رقم المفتاح بس — المفتاح نفسه مايتكتبش أبدًا
                TLog.line(this, "DIRECT", "key-fail",
                    "المفتاح رقم ${idx + 1}: $kind | ${(t.message ?: "").take(90)}")
                if (kind == "invalid" || kind == "refused") {
                    entry.dropped = true
                    KeyPool.save(this, list)
                }
                if (kind == "other" && tries >= 2) {
                    fail("فتح المكالمة فشل: ${(t.message ?: t.javaClass.simpleName).take(120)}")
                    return
                }
                idx = KeyPool.nextIndex(list, idx)
                if (idx < 0) break
            }
        }
        fail("كل مفاتيح جيميني خلصت أو مش شغالة — جرّب مفتاح جديد من الإعدادات")
    }

    private fun openSession(gkey: String) {
        val url = "${Gemini.URL}?key=" + java.net.URLEncoder.encode(gkey, "UTF-8")
        val client = WsClient(
            url,
            { data ->
                // جوجل بتبعت رسايل الـJSON أحيانًا في فريم باينري. قبل كده
                // كنا بنكتب الطول وبس، فـsetupComplete كان بيضيع والجلسة
                // تقعد من غير ما تبدأ. بنفكّه ونمرّره زي النص بالظبط.
                val asText = try { String(data, Charsets.UTF_8) } catch (e: Exception) { "" }
                val looksJson = asText.trimStart().startsWith("{")
                if (looksJson) {
                    onServerText(asText)
                } else {
                    TLog.line(this, "DIRECT", "binary", "بيانات خام ${data.size} بايت")
                }
            },
            { text -> onServerText(text) },
            { reason ->
                lastError = reason
                TLog.line(this, "DIRECT", "closed", reason.take(140))
                // ١٠٠٨ «Permission denied on the service» = المفتاح ده مش مسموح
                // له بالخدمة: يتشال ونجرّب اللي بعده بدل ما نقعد نستنى.
                val kind = KeyPool.classify(reason)
                if ((kind == "refused" || kind == "invalid") && active) {
                    if (!rotating.getAndSet(true)) {
                        Thread({
                            try {
                                Thread.sleep(300)
                                try { ws?.close() } catch (e: Exception) {}
                                ws = null
                                ready = false
                                sessions += 1
                                TLog.line(this, "DIRECT", "rotate", "المفتاح اترفض ($kind) — بجرّب اللي بعده")
                                openWithRotation()
                            } finally {
                                rotating.set(false)
                            }
                        }, "toma-direct-rotate").start()
                    }
                }
            }
        )
        client.onLog = { line -> TLog.line(this, "WS", "headers", line) }
        client.connect()
        ws = client
        val setupFrame = Gemini.setup(voice = voice, system = Gemini.systemFor(briefReason, briefOpening, briefContext, briefCaller))
        client.sendText(setupFrame)
        TLog.line(this, "DIRECT", "setup-sent", "طول ${setupFrame.length} حرف | model=${Gemini.MODEL}")
        sessionStart = System.currentTimeMillis()
        warned = false
        TLog.line(this, "DIRECT", "session-open",
            "جلسة $sessions بدأت | reason=${briefReason.take(60).ifEmpty { "مفيش" }}")
    }

    private fun onServerText(text: String) {
        // كل فريم خام بيتكتب — لو السيرفر رفض حاجة، السبب بيبان هنا
        TLog.line(this, "DIRECT", "server-raw", text.take(300))
        val events = Gemini.parse(text)
        if (events.isEmpty()) {
            TLog.line(this, "DIRECT", "server-other", text.take(160))
            return
        }
        for (e in events) {
            when (e) {
                is Gemini.Event.SetupComplete -> {
                    ready = true
                    TLog.line(this, "DIRECT", "ready", "setupComplete — الموديل جاهز")
                }
                is Gemini.Event.Audio -> {
                    lastDownAt = System.currentTimeMillis()
                    bytesDown += e.pcm.size
                    framesDown += 1
                    // فريمات ٢٠ مللي عشان البافر يعد صح
                    var off = 0
                    while (off + OUT_FRAME <= e.pcm.size) {
                        jitter.push(e.pcm.copyOfRange(off, off + OUT_FRAME))
                        off += OUT_FRAME
                    }
                    if (off < e.pcm.size) jitter.push(e.pcm.copyOfRange(off, e.pcm.size))
                }
                is Gemini.Event.Interrupted -> {
                    // اتكلمت وهو بيتكلم: بنرمي اللي متبفر ونسكت على طول
                    jitter.clear()
                    TLog.line(this, "DIRECT", "interrupted", "قطعت الكلام — البافر اتنضف")
                }
                is Gemini.Event.UserText -> {
                    flushToma()
                    turns.add(org.json.JSONObject().put("who", "user").put("text", e.text).put("at", nowIso()))
                    TLog.line(this, "DIRECT", "heard", e.text.take(100))
                }
                is Gemini.Event.TomaText -> {
                    tomaBuf.append(e.text)
                }
                is Gemini.Event.TurnComplete -> {
                    flushToma()
                    TLog.line(this, "DIRECT", "turn-complete", "")
                }
                is Gemini.Event.Err -> {
                    val kind = KeyPool.classify(e.message)
                    TLog.line(this, "DIRECT", "server-error", "$kind | ${e.message.take(140)}")
                    if (kind == "spent" || kind == "invalid") {
                        // المفتاح ده خلص: ننقل لغيره ونفتح جلسة تانية
                        warning = "المفتاح ده خلص — بجرّب مفتاح تاني"
                        Thread({
                            try {
                                try { ws?.close() } catch (x: Exception) {}
                                ws = null
                                sessions += 1
                                openWithRotation()
                                warning = ""
                            } catch (t: Throwable) {
                                fail("تبديل المفتاح فشل: ${t.javaClass.simpleName}")
                            }
                        }, "toma-direct-rotate").start()
                    } else {
                        fail("جيميني رفض: ${e.message.take(140)}")
                    }
                }
            }
        }
    }

    private fun startThreads() {
        Thread({
            val buf = ByteArray(IN_CHUNK)
            var ok = 0
            var zero = 0
            val started = System.currentTimeMillis()
            var first = false
            var silentFor = 0
            while (running.get()) {
                val rec = record
                if (rec == null) { Thread.sleep(200); continue }
                val n = try { rec.read(buf, 0, buf.size) } catch (e: Exception) {
                    TLog.line(this, "DIRECT", "read-failed", errText(e)); -1
                }
                if (n <= 0) {
                    zero += 1
                    if (zero == 25) TLog.line(this, "DIRECT", "read-empty", "zero=$zero ok=$ok")
                    Thread.sleep(20); continue
                }
                ok += 1
                if (!first) {
                    first = true
                    TLog.line(this, "DIRECT", "first-frame",
                        "n=$n بعد ${System.currentTimeMillis() - started} مللي")
                }
                var sum = 0L
                var i = 0
                while (i + 1 < n) {
                    val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
                    sum += abs(s); i += 2
                }
                level = (sum / (n / 2).coerceAtLeast(1) / 100).toInt().coerceIn(0, 100)
                talking = level > 6
                val c = ws
                // نصف مزدوج: وتومة بيطلّع صوت، المايك بيقف (إلا لو المستخدم
                // بيتكلم بصوت عالي — عشان يقدر يقطعه). الأذن بتسمعه من
                // السماعة، فالمايك بيلقطه، ولولا ده تومة بيقاطع نفسه.
                val tomaSpeaking = (System.currentTimeMillis() - lastDownAt) < 400
                val loudUser = level >= 25
                // لو إلغاء الصدى شغال، المايك يفضل مفتوح دايمًا: ده اللي
                // بيخلي المستخدم يقدر يقطع تومة وهو بيتكلم.
                // البوابة بتفشل مفتوحة: لو في شك، ابعت. المايك المقفول
                // بالغلط أسوأ من شوية صدى.
                // نصف مزدوج بقرار من تامر: وتومة بيطلّع صوت، المايك مقفول
                // خالص (مفيش barge-in)، وبيتفتح بعد ما الصوت يخلص بـ٤٠٠ مللي
                // عشان آخر مقطع مايشغّلش كشف الكلام عند جوجل ويقاطع نفسه.
                val allowMic = !paused && !tomaSpeaking
                if (allowMic != gateOpen) {
                    gateOpen = allowMic
                    TLog.line(this, "DIRECT", "gate", if (allowMic) "open — بسمعك" else "closed — تومة بيتكلم")
                }
                if (!allowMic) {
                    skippedForToma += 1
                    if (skippedForToma % 100 == 0) {
                        TLog.line(this, "DIRECT", "half-duplex", "skipped=$skippedForToma")
                    }
                }
                // مبنبعتش صوت قبل setupComplete: جوجل بتقفل السوكيت لو
                // اتكلمت قبل ما الـsetup يتم.
                if (allowMic && c != null && c.isOpen && ready) {
                    try {
                        // رجعنا لنص JSON: الباينري كان بيقفل الجلسة عند جوجل،
                        // والاتصال أهم من توفير الباندويث.
                        val out = if (muted) ByteArray(n) else buf.copyOf(n)
                        c.sendText(Gemini.audioMessage(out, IN_RATE))
                        framesUp += 1
                    } catch (e: Exception) {
                        lastError = "send: ${errText(e)}"
                        TLog.line(this, "DIRECT", "send-failed", lastError.take(120))
                    }
                }
                if (ok % 50 == 0) {
                    TLog.line(this, "DIRECT", "uplink",
                        "chunks=$ok frames_up=$framesUp down=$framesDown bytes_down=$bytesDown")
                }
            }
        }, "toma-direct-mic").also { it.isDaemon = true; it.start() }

        Thread({
            // البافر بيتفرّغ بالسرعة اللي الـAudioTrack بيقبلها، ومفيش سكوت
            // بنكتبه بإيدينا. قبل كده كنا بنكتب سكوت ونحسبه underrun، والعدّاد
            // بقى بيعدّ السكوت الطبيعي بين الجُمل بدل ما يعدّ القطع الحقيقي.
            val deadline = System.currentTimeMillis() + 1500
            while (jitter.depth() < jitter.targetFrames && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            var lastWrite = System.currentTimeMillis()
            var silentSince = 0L
            while (running.get()) {
                if (paused) { Thread.sleep(50); continue }
                val f = jitter.pop()
                if (f != null) {
                    try { track?.write(f, 0, f.size) } catch (e: Exception) {
                        lastError = "write: ${errText(e)}"
                        Thread.sleep(20)
                    }
                    lastWrite = System.currentTimeMillis()
                    silentSince = 0L
                    continue
                }
                val now = System.currentTimeMillis()
                // الفجوة بتتحسب بس لو تومة كان لسه بيطلّع صوت: سكوته الطبيعي
                // بين الجُمل مش عيب.
                val tomaActive = (now - lastDownAt) < 400
                if (silentSince == 0L) silentSince = now
                if (tomaActive && now - silentSince > 120 && now - lastWrite > 120) {
                    jitter.noteUnderrun()
                    silentSince = now
                }
                Thread.sleep(10)
            }
        }, "toma-direct-speaker").also { it.isDaemon = true; it.start() }
    }

    /** حد الجلسة: تحذير على ١٣ دقيقة، وجلسة جديدة على ١٤. */
    private fun watchClock() {
        while (running.get()) {
            Thread.sleep(5000)
            if (!running.get()) return
            val mins = (System.currentTimeMillis() - sessionStart) / 60000.0
            if (mins >= 13.0 && !warned) {
                warned = true
                warning = "المكالمة قربت تخلص (١٥ دقيقة) — هنجدد تلقائي"
                TLog.line(this, "DIRECT", "session-warning", "%.1f دقيقة".format(mins))
            }
            if (mins >= 14.0) {
                TLog.line(this, "DIRECT", "session-renew", "جلسة جديدة عند %.1f دقيقة".format(mins))
                sessions += 1
                try {
                    try { ws?.close() } catch (e: Exception) {}
                    ws = null
                    openWithRotation()
                    warning = ""
                } catch (t: Throwable) {
                    fail("تجديد الجلسة فشل: ${t.javaClass.simpleName}: ${t.message ?: ""}")
                    return
                }
            }
        }
    }

    private fun nowIso(): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
        return fmt.format(java.util.Date())
    }

    private fun flushToma() {
        val t = tomaBuf.toString().trim()
        tomaBuf.setLength(0)
        if (t.isEmpty()) return
        turns.add(org.json.JSONObject().put("who", "toma").put("text", t).put("at", nowIso()))
    }

    /** بعد القفل: النص بيرجع للريلاي عشان الكمبيوتر يعرف اتقال إيه. */
    private fun postTranscriptNow(ctx: android.content.Context, cid: String, list: List<org.json.JSONObject>) {
        val arr = org.json.JSONArray()
        for (t in list) arr.put(t)
        val body = org.json.JSONObject()
            .put("turns", arr)
            .put("ended", nowIso())
            .toString()
        val url = Settings.relayUrl(ctx).trimEnd('/') + "/api/v1/calls/" + cid + "/transcript"
        try {
            val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.setRequestProperty("X-Toma-Key", Settings.relayKey(ctx))
            c.setRequestProperty("Content-Type", "application/json")
            val os = c.outputStream
            os.write(body.toByteArray(Charsets.UTF_8))
            os.flush(); os.close()
            val code = c.responseCode
            TLog.line(ctx, "DIRECT", "transcript-sent", "$code | ${arr.length()} دور")
        } catch (e: Exception) {
            TLog.line(ctx, "DIRECT", "transcript-failed", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun fail(reason: String) {
        lastError = reason
        warning = reason
        TLog.line(this, "DIRECT", "call-failed", reason.take(200))
    }

    private fun errText(e: Exception): String =
        (e.message ?: "").ifEmpty { e.javaClass.simpleName }

    // --------------------------------------------------------------- إشعار
    private fun makeChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_DIRECT, "مكالمة تومة المباشرة", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_DIRECT)
        else Notification.Builder(this)
        return b.setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("مكالمة تومة مباشرة")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }
}
