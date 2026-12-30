package com.example.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.example.MainActivity
import com.example.R
import com.example.data.BrainClient
import com.example.data.CrashHandler
import com.example.data.GeminiProtocol
import com.example.data.KeyPool
import com.example.data.NetworkClient
import com.example.data.RelayClient
import com.example.data.SettingsStore
import com.example.data.TLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.ByteString
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sqrt

data class DirectCallState(
    val active: Boolean = false,
    val statusText: String = "بيجهّز الاتصال...",
    val talking: Boolean = false,
    val muted: Boolean = false,
    val speakerOn: Boolean = true,
    val audioLevel: Float = 0f,
    val fileFinished: Boolean = false,
    val error: String = ""
)

class DirectCallService : Service() {
    companion object {
        const val CH_DIRECT = "toma_side_direct"
        const val NOTIF_ID = 4201
        const val EXTRA_REASON = "brief_reason"
        const val EXTRA_OPENING = "brief_opening"
        const val EXTRA_CONTEXT = "brief_context"
        const val EXTRA_CALLER = "brief_caller"
        const val EXTRA_RELAY_CALL_ID = "relay_call_id"
        const val EXTRA_SERVER_CALL_ID = "server_call_id"
        const val EXTRA_MODE = "call_mode"
        const val EXTRA_EXPECTED_SHA = "expected_sha"

        private const val PLAYBACK_QUEUE_CAP = 60 // drop-oldest cap to keep latency low
        private const val VAD_RMS_THRESHOLD = 320.0
        private const val VAD_KEEPALIVE_MS = 800L
        /** ذيل البوابة بعد آخر صوت من تومة. */
        private const val GATE_TAIL_MS = 400L
        // جلسة ميتة = مفيش بايت واحد راجع من الموديل (أو المايك واقف) للمدة دي
        private const val STALL_MS = 9_000L
        private const val STALL_COOLDOWN_MS = 20_000L

        private val _state = MutableStateFlow(DirectCallState())
        val state: StateFlow<DirectCallState> = _state.asStateFlow()

        fun start(
            ctx: Context,
            reason: String = "",
            opening: String = "",
            context: String = "",
            caller: String = "",
            relayCallId: String = "",
            serverCallId: String = "",
            mode: String = "direct",
            expectedSha: String = ""
        ) {
            val i = Intent(ctx, DirectCallService::class.java).apply {
                putExtra(EXTRA_REASON, reason)
                putExtra(EXTRA_OPENING, opening)
                putExtra(EXTRA_CONTEXT, context)
                putExtra(EXTRA_CALLER, caller)
                putExtra(EXTRA_RELAY_CALL_ID, relayCallId)
                putExtra(EXTRA_SERVER_CALL_ID, serverCallId)
                putExtra(EXTRA_MODE, mode)
                putExtra(EXTRA_EXPECTED_SHA, expectedSha)
            }
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, DirectCallService::class.java))
        }

        fun setMuted(muted: Boolean) {
            _state.value = _state.value.copy(
                muted = muted,
                statusText = if (muted) "إنت مكتوم — تومة مش سامعك"
                else if (_state.value.talking) "بيتكلم..." else "بيسمعك..."
            )
        }

        fun setSpeaker(ctx: Context, on: Boolean) {
            runCatching {
                val am = ctx.getSystemService(AudioManager::class.java) ?: return@runCatching
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                if (Build.VERSION.SDK_INT >= 31) {
                    if (on) {
                        val speaker = am.availableCommunicationDevices
                            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        if (speaker != null) am.setCommunicationDevice(speaker)
                    } else {
                        val earpiece = am.availableCommunicationDevices
                            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                        if (earpiece != null) am.setCommunicationDevice(earpiece)
                        else am.clearCommunicationDevice()
                    }
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = on
                }
            }
            _state.value = _state.value.copy(speakerOn = on)
        }
    }

    private var webSocket: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var mediaPlayer: MediaPlayer? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var focusRequest: AudioFocusRequest? = null
    private var micThread: Thread? = null
    private var playThread: Thread? = null
    private val playbackQueue = ArrayBlockingQueue<ByteArray>(PLAYBACK_QUEUE_CAP)
    @Volatile private var lastModelAudioAt = 0L
    // watchdog: آخر مرة وصل فيها صوت من الموديل / آخر مرة قريت بايتات من المايك
    @Volatile private var lastModelBytesAt = 0L
    @Volatile private var lastMicBytesAt = 0L
    @Volatile private var lastStallAt = 0L
    @Volatile private var stallRecoveries = 0
    @Volatile private var lastPlayedAt = 0L
    @Volatile private var lastMicReadAt = 0L
    @Volatile private var lastDiagAt = 0L
    @Volatile private var lastRmsIn = 0.0
    @Volatile private var lastRmsOut = 0.0
    @Volatile private var lastAudioMode = -1
    @Volatile private var lastGapLogAt = 0L
    @Volatile private var lastWsLogAt = 0L
    @Volatile private var focusTransient = false
    @Volatile private var wsOpen = false
    @Volatile private var gateOpen = true
    private var gatePending: Boolean? = null
    private var gatePendingAt = 0L
    private var wsReconnects = 0
    @Volatile private var lastServerEventAt = 0L
    @Volatile private var setupSentAt = 0L
    private var reconnectTried = false
    private val transcriptTurns = ArrayList<JSONObject>()
    private val transcriptLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var running = false
    @Volatile
    private var focusLost = false
    @Volatile
    private var keyIndex = -1
    @Volatile
    private var retryAttempts = 0

    private var briefReason = ""
    private var briefOpening = ""
    private var briefContext = ""
    private var briefCaller = ""
    private var relayCallId = ""
    private var serverCallId = ""
    private var callMode = "direct"
    private var expectedSha = ""

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                focusTransient = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                TLog.line(this, "AUDIO", "focus-change", "loss | transient=$focusTransient")
                focusLost = true
                runCatching { mediaPlayer?.pause() }
                _state.value = _state.value.copy(muted = true, statusText = "مكالمة تانية قطعت الصوت")
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                focusTransient = false
                TLog.line(this, "AUDIO", "focus-change", "gain")
                focusLost = false
                runCatching { mediaPlayer?.start() }
                _state.value = _state.value.copy(
                    statusText = if (_state.value.talking) "بيتكلم..." else "بيسمعك..."
                )
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        CrashHandler.install(this)
        SettingsStore.load(this)
        makeChannel()
        val notif = buildNotification("مكالمة مع تومة")
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        briefReason = intent?.getStringExtra(EXTRA_REASON).orEmpty()
        briefOpening = intent?.getStringExtra(EXTRA_OPENING).orEmpty()
        briefContext = intent?.getStringExtra(EXTRA_CONTEXT).orEmpty()
        briefCaller = intent?.getStringExtra(EXTRA_CALLER).orEmpty()
        relayCallId = intent?.getStringExtra(EXTRA_RELAY_CALL_ID).orEmpty()
        serverCallId = intent?.getStringExtra(EXTRA_SERVER_CALL_ID).orEmpty()
        callMode = intent?.getStringExtra(EXTRA_MODE).orEmpty().ifBlank { "direct" }
        expectedSha = intent?.getStringExtra(EXTRA_EXPECTED_SHA).orEmpty()

        if (!running) {
            running = true
            retryAttempts = 0
            playbackQueue.clear()
            synchronized(transcriptLock) { transcriptTurns.clear() }
            _state.value = DirectCallState(
                active = true,
                statusText = if (callMode == "file") "بينزّل الصوت..." else "بيجهّز الاتصال...",
                speakerOn = true
            )
            requestAudioFocus()
            Thread({
                if (callMode == "file" && relayCallId.isNotEmpty()) {
                    playRelayAudioFile()
                } else {
                    startLiveCall()
                }
            }, "toma-call-init").start()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        uploadTranscriptIfNeeded()
        runCatching { webSocket?.close(1000, "hangup") }
        webSocket = null
        micThread?.interrupt()
        micThread = null
        playThread?.interrupt()
        playThread = null
        playbackQueue.clear()
        releaseAudioEffects()
        runCatching { audioRecord?.stop(); audioRecord?.release() }
        audioRecord = null
        runCatching { audioTrack?.stop(); audioTrack?.release() }
        audioTrack = null
        runCatching { mediaPlayer?.stop(); mediaPlayer?.release() }
        mediaPlayer = null
        abandonAudioFocus()
        runCatching {
            val am = getSystemService(AudioManager::class.java)
            if (Build.VERSION.SDK_INT >= 31) am?.clearCommunicationDevice()
            am?.mode = AudioManager.MODE_NORMAL
        }
        _state.value = DirectCallState(active = false)
        TLog.line(this, "DIRECT", "call-ended", "mode=$callMode")
        // بلاغ النهاية للسيرفر — بيغطي: إنهاء يدوي، end_call من الموديل، وفشل الاتصال.
        reportCallEnd()
        super.onDestroy()
    }

    // ---- File mode (Relay WAV + SHA-256 verification) ----
    private fun playRelayAudioFile() {
        val outFile = File(cacheDir, "call_${relayCallId}.wav")
        try {
            val relay = RelayClient(SettingsStore.relayUrl(this), SettingsStore.relayKey(this))
            val bytes = relay.download(relayCallId, outFile)
            if (expectedSha.isNotEmpty()) {
                val actual = RelayClient.sha256(outFile)
                if (!actual.equals(expectedSha, ignoreCase = true)) {
                    throw IllegalStateException("بصمة الملف مش مطابقة")
                }
            }
            TLog.line(this, "FILE", "audio-ready", "$bytes bytes")
            if (!running) return
            setSpeaker(this, true)
            val vol = (SettingsStore.volume(this) / 100f).coerceIn(0.05f, 1f)
            mainHandler.post {
                if (!running) return@post
                runCatching {
                    mediaPlayer = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        setDataSource(outFile.absolutePath)
                        setVolume(vol, vol)
                        setOnCompletionListener {
                            _state.value = _state.value.copy(
                                talking = false,
                                audioLevel = 0.08f,
                                statusText = "خلصت الرسالة",
                                fileFinished = true
                            )
                            runCatching { outFile.delete() }
                        }
                        prepare()
                        start()
                    }
                    _state.value = _state.value.copy(
                        talking = true,
                        audioLevel = 0.72f,
                        statusText = "بيتكلم..."
                    )
                }.onFailure {
                    _state.value = _state.value.copy(
                        error = "تعذّر تشغيل ملف الصوت",
                        statusText = "مشكلة في الصوت"
                    )
                }
            }
        } catch (e: Exception) {
            TLog.line(this, "FILE", "audio-failed", e.message ?: e.javaClass.simpleName)
            _state.value = _state.value.copy(
                error = e.message ?: "فشل تحميل الصوت",
                statusText = "فشل تحميل الصوت"
            )
            runCatching { outFile.delete() }
        }
    }

    // ---- Live mode (Gemini Live WebSocket + full-duplex PCM) ----
    private fun startLiveCall() {
        val keys = KeyPool.load(this)
        val idx = KeyPool.firstUsable(keys, KeyPool.activeIndex(this))
        if (idx < 0) {
            _state.value = _state.value.copy(
                error = "مفيش مفتاح جيميني شغال — أضف مفتاح من الإعدادات",
                statusText = "وضع المعاينة الصوتية"
            )
            TLog.line(this, "DIRECT", "no-key", "no usable gemini keys")
            return
        }
        keyIndex = idx
        openAudio()
        startPlaybackThread()
        openSession(keys[idx].key)
    }

    @SuppressLint("MissingPermission")
    private fun openAudio() {
        setSpeaker(this, true)
        val vol = (SettingsStore.volume(this) / 100f).coerceIn(0.05f, 1f)
        runCatching {
            val outBuf = AudioTrack.getMinBufferSize(
                GeminiProtocol.OUT_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4800)
            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(GeminiProtocol.OUT_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(outBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
                .apply {
                    setVolume(vol)
                    play()
                }
        }
        runCatching {
            val inBuf = AudioRecord.getMinBufferSize(
                GeminiProtocol.IN_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                GeminiProtocol.IN_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                inBuf * 2
            )
            attachAudioEffects(rec.audioSessionId)
            rec.startRecording()
            audioRecord = rec
        }.onFailure {
            TLog.line(this, "DIRECT", "mic-open-failed", it.message ?: it.javaClass.simpleName)
        }
    }

    private fun attachAudioEffects(sessionId: Int) {
        if (sessionId <= 0) return
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                agc = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }
        }
        TLog.line(
            this,
            "DIRECT",
            "audio-fx",
            "aec=${aec?.enabled == true} ns=${ns?.enabled == true} agc=${agc?.enabled == true}"
        )
    }

    private fun releaseAudioEffects() {
        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
        runCatching { agc?.release() }; agc = null
    }

    private fun startPlaybackThread() {
        if (playThread != null) return
        playThread = Thread({
            while (running) {
                try {
                    val chunk = playbackQueue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    if (!focusLost) {
                        val track = audioTrack
                        if (track == null) {
                            TLog.line(this, "AUDIO", "stalled", "play | audioTrack=null")
                            continue
                        }
                        val written = track.write(chunk, 0, chunk.size)
                        if (written < 0) {
                            // قبل كده كنا بنبلع الخطأ في runCatching، والصوت كان بيسكت من غير أي سطر
                            TLog.line(this, "AUDIO", "write-fail", "code=$written")
                        } else {
                            lastPlayedAt = System.currentTimeMillis()
                            lastRmsOut = pcmRms(chunk, chunk.size)
                        }
                    }
                } catch (e: InterruptedException) {
                    break
                } catch (t: Throwable) {
                    TLog.line(this, "AUDIO", "play-error", (t.message ?: t.javaClass.simpleName).take(100))
                }
            }
        }, "toma-audio-play").apply { start() }
    }

    private fun enqueuePlayback(pcm: ByteArray) {
        // Drop oldest frame if queue is full to prevent growing voice latency
        while (!playbackQueue.offer(pcm)) {
            playbackQueue.poll()
        }
    }

    private fun openSession(apiKey: String) {
        val request = Request.Builder()
            .url("${GeminiProtocol.WS_URL}?key=$apiKey")
            .build()
        TLog.line(this, "DIRECT", "ws-open", "fp=${KeyPool.fingerprint(apiKey)}")
        // Reuses shared NetworkClient.ws connection pool & dispatcher (no client leak)
        webSocket = NetworkClient.ws.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                wsOpen = true
                retryAttempts = 0
                val voice = SettingsStore.voiceName(this@DirectCallService)
                // الشخصية بقت من السيرفر. بنجيبها قبل الـsetup بمهلة قصيرة، ولو
                // فشلت أو رجعت فاضية بنكمل بالشخصية المحلية زي الأول بالحرف.
                Thread({
                    val persona = runCatching { BrainClient.persona(this@DirectCallService) }
                        .getOrDefault("")
                    val context = GeminiProtocol.contextFor(briefReason, briefOpening, briefContext, briefCaller)
                    val base = if (persona.isNotEmpty()) persona else GeminiProtocol.SYSTEM
                    val system = GeminiProtocol.withTools(base) + context
                    if (!running) return@Thread
                    runCatching { ws.send(GeminiProtocol.setupJson(voice, system)) }
                    setupSentAt = System.currentTimeMillis()
                    lastServerEventAt = setupSentAt
                    TLog.line(this@DirectCallService, "DIRECT", "setup-sent", "voice=$voice")
                }, "toma-persona").start()
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleServerText(text)
            }

            // Google sometimes sends its JSON frames as BINARY frames (setupComplete is one
            // of them). Without this override those frames were dropped, so the session never
            // became ready and no audio ever played. Decode and treat exactly like text.
            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                val data = bytes.toByteArray()
                val asText = try { String(data, Charsets.UTF_8) } catch (e: Exception) { "" }
                if (asText.trimStart().startsWith("{")) {
                    handleServerText(asText)
                } else {
                    TLog.line(this@DirectCallService, "DIRECT", "binary", "raw ${data.size} bytes")
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                wsOpen = false
                TLog.line(this@DirectCallService, "AUDIO", "ws-state", "CLOSED ($code)")
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                wsOpen = false
                val msg = t.message ?: t.javaClass.simpleName
                TLog.line(this@DirectCallService, "DIRECT", "ws-fail", msg)
                if (running) {
                    wsReconnects += 1
                    TLog.line(this@DirectCallService, "AUDIO", "ws-reconnect", "attempt=$wsReconnects")
                }
                val kind = KeyPool.classify(msg)
                if (kind == "spent" || kind == "invalid" || kind == "refused") {
                    rotateAndRetry()
                } else {
                    _state.value = _state.value.copy(error = msg, statusText = "فشل الاتصال")
                }
            }
        })
    }

    private fun rotateAndRetry() {
        val keys = KeyPool.load(this).toMutableList()
        if (keyIndex in keys.indices) {
            keys[keyIndex] = keys[keyIndex].copy(dropped = true)
            KeyPool.save(this, keys)
        }
        val next = KeyPool.nextIndex(keys, keyIndex)
        if (next >= 0 && running && retryAttempts < keys.size) {
            retryAttempts += 1
            val delayMs = (retryAttempts * 1200L).coerceAtMost(5000L)
            keyIndex = next
            mainHandler.postDelayed({
                if (running) openSession(keys[next].key)
            }, delayMs)
        } else {
            _state.value = _state.value.copy(
                error = "كل المفاتيح اتجربت ومشتغلتش",
                statusText = "توقف الاتصال"
            )
        }
    }

    private fun handleServerText(text: String) {
        lastServerEventAt = System.currentTimeMillis()
        for (ev in GeminiProtocol.parse(text)) {
            when (ev) {
                is GeminiProtocol.Event.SetupComplete -> {
                    if (keyIndex >= 0) KeyPool.markGood(this, keyIndex)
                    _state.value = _state.value.copy(statusText = "بيسمعك...", error = "")
                    startMicLoop()
                }
                is GeminiProtocol.Event.Audio -> {
                    lastModelAudioAt = System.currentTimeMillis()
                    lastModelBytesAt = lastModelAudioAt
                    val level = pcmLevel(ev.pcm)
                    _state.value = _state.value.copy(
                        talking = true,
                        audioLevel = level,
                        statusText = if (_state.value.muted) "إنت مكتوم — تومة مش سامعك" else "بيتكلم..."
                    )
                    enqueuePlayback(ev.pcm)
                }
                is GeminiProtocol.Event.ToolCall -> {
                    // الرد للموديل فورًا عشان حلقة القراءة ما تتجمّدش، وبعدها
                    // التنفيذ الحقيقي في ثريد لوحده. الـack اتبعت خلاص، فأي فشل
                    // بعد كده بيتكتب في اللوج ومش بيرجّع حاجة للموديل.
                    // remember ليها رد خاص بعد ما نحفظ فعلًا، فمفيش ack فوري ليها.
                    val ack = when (ev.name) {
                        "schedule_call" -> "تمام، هحدد المكالمة."
                        "end_call" -> "تمام، سلام يا تامر."
                        "remember", "pc_task" -> ""
                        else -> "تمام، هشتغل عليها وأتصل بيك."
                    }
                    if (ack.isNotEmpty()) {
                        runCatching { webSocket?.send(GeminiProtocol.toolResponseJson(ev.id, ev.name, ack)) }
                        TLog.line(this, "BRAIN", "tool", "${ev.name} | ack")
                    }
                    Thread({
                        when (ev.name) {
                            "run_task" -> {
                                val what = ev.args.optString("what")
                                val whenRaw = ev.args.optString("call_back_at")
                                val iso = BrainClient.isoCairo(whenRaw)
                                TLog.line(
                                    this, "BRAIN", "tool",
                                    "run_task | time | raw=${whenRaw.take(30).ifEmpty { "-" }} | iso=${iso ?: "none"}"
                                )
                                val res = BrainClient.runTask(this, what, whenRaw)
                                if (res.ok) {
                                    TLog.line(this, "BRAIN", "tool", "run_task | sent | ${res.id}")
                                } else {
                                    TLog.line(this, "BRAIN", "tool", "run_task | failed | ${res.detail}")
                                }
                            }
                            "schedule_call" -> {
                                val at = ev.args.optString("at")
                                val reason = ev.args.optString("reason")
                                val repeat = ev.args.optString("repeat").ifEmpty { "once" }
                                TLog.line(this, "BRAIN", "tool", "schedule_call | at=${at.take(60)} | repeat=$repeat")
                                val res = BrainClient.scheduleCall(this, at, reason, repeat)
                                if (res.warning.isNotEmpty()) {
                                    TLog.line(this, "BRAIN", "tool", "schedule_call | warning | ${res.warning.take(120)}")
                                }
                                if (res.ok) {
                                    TLog.line(
                                        this, "BRAIN", "tool",
                                        "schedule_call | scheduled | id=${res.id} | repeat=$repeat | iso=${res.iso.ifEmpty { "-" }}"
                                    )
                                } else {
                                    TLog.line(this, "BRAIN", "tool", "schedule_call | failed | ${res.detail}")
                                }
                            }
                            "end_call" -> {
                                // القفل محلي في التطبيق: مفيش أي نداء للسيرفر.
                                val reason = ev.args.optString("reason")
                                TLog.line(this, "BRAIN", "tool", "end_call | reason=${reason.take(60).ifEmpty { "-" }}")
                                // نسيب فرصة لجملة الوداع تطلع، وبعدها نقفل من نفس مسار الإنهاء العادي
                                try {
                                    Thread.sleep(2500)
                                } catch (e: InterruptedException) {
                                    Thread.currentThread().interrupt()
                                }
                                if (running) {
                                    TLog.line(this, "BRAIN", "tool", "end_call | closing")
                                    stopSelf()
                                }
                            }
                            "remember" -> {
                                val text = ev.args.optString("text")
                                val ok = BrainClient.remember(this, text, relayCallId)
                                // بنرد على الموديل بعد ما نعرف النتيجة: «اتحفظت» بس لو نجحت فعلًا.
                                val reply = if (ok) {
                                    "اتحفظت في ذاكرة تومة."
                                } else {
                                    "مش عارف أحفظها دلوقتي — الشبكة أو السيرفر مش راضي."
                                }
                                runCatching {
                                    webSocket?.send(GeminiProtocol.toolResponseJson(ev.id, ev.name, reply))
                                }
                                TLog.line(
                                    this, "BRAIN", "tool",
                                    "remember | ${if (ok) "replied | saved" else "replied | failed"} | ${text.take(50)}"
                                )
                            }
                            "pc_task" -> {
                                val what = ev.args.optString("what")
                                val r = BrainClient.pcTask(this, what, relayCallId)
                                // الكمبيوتر مش شغال؟ لازم تتقال بصراحة — مش «عملتها».
                                val reply = when {
                                    r.ok -> "بعتّها للكمبيوتر، وهيرجعلك بالنتيجة لما تخلص."
                                    r.offline -> "الكمبيوتر مش متاح دلوقتي، فمش اتنفذت. قول لتامر إن الكمبيوتر مش شغال."
                                    else -> "مش قدرت أوصل للكمبيوتر، فمش اتنفذت."
                                }
                                runCatching {
                                    webSocket?.send(GeminiProtocol.toolResponseJson(ev.id, ev.name, reply))
                                }
                                TLog.line(
                                    this, "BRAIN", "tool",
                                    "pc_task | ${if (r.ok) "replied | sent" else if (r.offline) "replied | offline" else "replied | failed"} | ${what.take(50)}"
                                )
                            }
                            else -> TLog.line(this, "BRAIN", "tool", "${ev.name.take(40)} | failed | أداة مش معروفة")
                        }
                    }, "toma-tool").start()
                }
                is GeminiProtocol.Event.Interrupted -> {
                    playbackQueue.clear()
                    runCatching {
                        audioTrack?.pause()
                        audioTrack?.flush()
                        audioTrack?.play()
                    }
                    _state.value = _state.value.copy(talking = false, audioLevel = 0.08f)
                }
                is GeminiProtocol.Event.TurnComplete -> {
                    _state.value = _state.value.copy(
                        talking = false,
                        audioLevel = 0.08f,
                        statusText = if (_state.value.muted) "إنت مكتوم — تومة مش سامعك" else "بيسمعك..."
                    )
                }
                is GeminiProtocol.Event.Err -> {
                    TLog.line(this, "DIRECT", "server-err", ev.message)
                    _state.value = _state.value.copy(error = ev.message)
                }
                is GeminiProtocol.Event.UserText -> {
                    recordTurn("user", ev.text)
                    TLog.line(this, "DIRECT", "heard", ev.text.take(80))
                }
                is GeminiProtocol.Event.TomaText -> {
                    recordTurn("toma", ev.text)
                    TLog.line(this, "DIRECT", "said", ev.text.take(80))
                }
            }
        }
    }

    /**
     * قياس بس — مفيش أي تغيير في السلوك.
     * كل ٥ ثواني: داخل/خارج، البافر، وضع الصوت، حالة الـws والتراكات.
     * وسطر gap لو مفيش صوت في أي اتجاه أكتر من ثانيتين.
     */
    private fun diagnose(now: Long) {
        // تغيّر وضع الصوت: بنقارنه كل لفة ونسجّله لحظة ما يحصل
        val mode = runCatching { (getSystemService(AudioManager::class.java))?.mode }.getOrNull() ?: -1
        if (mode != lastAudioMode) {
            TLog.line(this, "AUDIO", "mode-change", "$lastAudioMode -> $mode")
            lastAudioMode = mode
        }
        // watchdog: السوكيت OPEN والجلسة ميتة (مفيش صوت رايح ولا جاي) → جلسة جديدة
        if (callMode != "file" && setupSentAt > 0 && wsOpen && running &&
            now - lastStallAt > STALL_COOLDOWN_MS
        ) {
            val outSilent = if (lastModelBytesAt > 0) now - lastModelBytesAt else now - setupSentAt
            val inSilent = if (lastMicBytesAt > 0) now - lastMicBytesAt else now - setupSentAt
            if (outSilent >= STALL_MS || inSilent >= STALL_MS) {
                lastStallAt = now
                stallRecoveries += 1
                TLog.line(
                    this, "AUDIO", "stall",
                    "out=${outSilent}ms | in=${inSilent}ms | tries=$stallRecoveries | ws=${if (wsOpen) "OPEN" else "CLOSED"}"
                )
                recoverStall(micDead = inSilent >= STALL_MS)
            }
        }
        val silentIn = now - lastMicReadAt
        val silentOut = if (lastPlayedAt == 0L) now - setupSentAt.coerceAtLeast(now) else now - lastPlayedAt
        if (silentIn > 2000L || silentOut > 2000L) {
            if (now - lastGapLogAt > 5000L) {
                lastGapLogAt = now
                TLog.line(this, "AUDIO", "gap", "in=${silentIn}ms | out=${silentOut}ms")
            }
        }
        if (now - lastDiagAt >= 5000L) {
            lastDiagAt = now
            TLog.line(
                this, "AUDIO",
                "in=${lastRmsIn.toInt()} | out=${lastRmsOut.toInt()} | " +
                    "buf_in=${playbackQueue.size} | buf_out=${if (lastPlayedAt > 0) (now - lastPlayedAt) / 1000 else -1}s | " +
                    "mode=$mode"
            )
            val wsState = if (webSocket == null) "NONE" else if (wsOpen) "OPEN" else "CLOSED"
            TLog.line(
                this, "AUDIO", "track",
                "play=${audioTrack != null} | rec=${audioRecord != null}"
            )
            if (now - lastWsLogAt >= 10_000L) {
                lastWsLogAt = now
                TLog.line(this, "AUDIO", "ws-state", wsState)
            }
            TLog.line(
                this, "AUDIO", "focus",
                "loss=$focusLost | transient=$focusTransient"
            )
        }
    }

    /**
     * استرجاع جلسة معلّقة: نقفل الـws، نعيد المايك لو واقف، ونفتح جلسة جديدة
     * بنفس الصوت ونفس الشخصية. الشاشة ما تتقفلش والمستخدم ما يتسابش في صمت.
     */
    private fun recoverStall(micDead: Boolean) {
        if (!running) return
        _state.value = _state.value.copy(statusText = "بيحاول يرجّع الصوت...")
        Thread({
            TLog.line(this, "AUDIO", "stall-recover", "start | mic=$micDead")
            runCatching { webSocket?.close(1000, "stall") }
            webSocket = null
            wsOpen = false
            retryAttempts = 0
            runCatching { playbackQueue.clear() }
            if (micDead) restartMic()
            val keys = KeyPool.load(this)
            val idx = KeyPool.firstUsable(keys, keyIndex)
            if (idx < 0) {
                TLog.line(this, "AUDIO", "stall-recover", "nokey")
                return@Thread
            }
            keyIndex = idx
            val now = System.currentTimeMillis()
            setupSentAt = now
            lastModelBytesAt = 0L
            lastMicBytesAt = if (micDead) 0L else now
            lastServerEventAt = now
            openSession(keys[idx].key)
            TLog.line(this, "AUDIO", "stall-recover", "reopened | key=${KeyPool.fingerprint(keys[idx].key)}")
        }, "toma-stall").start()
    }

    /** إعادة إنشاء المايك من الصفر — لما `in` يفضل صفر يعني الـAudioRecord نفسه مات. */
    private fun restartMic() {
        runCatching { micThread?.interrupt() }
        micThread = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { openAudio() }
        startMicLoop()
        TLog.line(this, "AUDIO", "stall-recover", "mic-restarted")
    }

    private fun startMicLoop() {
        if (micThread != null) return
        micThread = Thread({
            val buf = ByteArray(1280) // 40ms frames at 16kHz PCM16: half the JSON overhead
            var lastSentAt = 0L
            while (running) {
                val rec = audioRecord ?: break
                val n = rec.read(buf, 0, buf.size)
                val now = System.currentTimeMillis()
                if (n > 0) {
                    lastMicReadAt = now
                    lastMicBytesAt = now
                    lastRmsIn = pcmRms(buf, n)
                } else if (n < 0) {
                    TLog.line(this, "AUDIO", "read-fail", "code=$n")
                }
                if (n > 0 && !_state.value.muted && !focusLost) {
                    val rms = pcmRms(buf, n)
                    // نصف مزدوج: المايك مقفول طول ما في صوت لسه بيتشغل، مش بس
                    // لما الفريم يوصل. قبل كده كنا بنقيس وقت وصول الفريم، والبافر
                    // ١٢٠٠ مللي، فالمايك كان بيفتح وتومة لسه بيتكلم — فسمع نفسه.
                    val allowMic = (now - lastModelAudioAt) >= GATE_TAIL_MS
                    if (allowMic != gateOpen) {
                        gateOpen = allowMic
                        TLog.line(this, "DIRECT", "gate",
                            if (allowMic) "open — بسمعك" else "closed — تومة بيتكلم")
                    }
                    if (gateOpen) {
                        val chunk = if (n == buf.size) buf.copyOf() else buf.copyOf(n)
                        _state.value = _state.value.copy(
                            audioLevel = (rms / 6500.0).toFloat().coerceIn(0.08f, 1f)
                        )
                        webSocket?.send(GeminiProtocol.audioMessage(chunk))
                    }
                }
                diagnose(now)
            }
        }, "toma-mic-up").apply { start() }
    }

    private fun recordTurn(role: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        synchronized(transcriptLock) {
            transcriptTurns.add(
                JSONObject()
                    .put("role", role)
                    .put("text", clean)
                    .put("ts", nowIso())
            )
        }
    }

    /**
     * بلاغ إن المكالمة خلصت للسيرفر (brain). بيتنادى من onDestroy، يعني مرة واحدة
     * في كل حالات النهاية: المستخدم قفل، الموديل نادى end_call، الاتصال فشل، أو
     * الخدمة اتقتلت. من غيره السيرفر بيفضل فاكر المكالمة answered.
     */
    private fun reportCallEnd() {
        val cid = relayCallId
        if (cid.isEmpty()) return
        val elapsed = if (setupSentAt > 0) {
            ((System.currentTimeMillis() - setupSentAt) / 1000).coerceAtLeast(0)
        } else 0
        val note = "${callMode} | ${elapsed}s"
        val hint = briefReason.ifEmpty { briefContext }
        Thread({
            runCatching { BrainClient.endCall(applicationContext, hint, note, serverCallId) }
        }, "toma-call-end").start()
    }

    private fun uploadTranscriptIfNeeded() {
        val cid = relayCallId
        val key = SettingsStore.relayKey(this)
        if (cid.isEmpty() || key.isEmpty()) return
        val snapshot = synchronized(transcriptLock) { transcriptTurns.toList() }
        if (snapshot.isEmpty()) return
        val url = SettingsStore.relayUrl(this)
        Thread({
            runCatching {
                RelayClient(url, key).postTranscript(cid, snapshot, nowIso())
                TLog.line(applicationContext, "DIRECT", "transcript-sent", "turns=${snapshot.size}")
            }.onFailure {
                TLog.line(applicationContext, "DIRECT", "transcript-fail", it.message ?: "")
            }
        }, "toma-transcript").start()
    }

    private fun requestAudioFocus() {
        runCatching {
            val am = getSystemService(AudioManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
                focusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(focusListener, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
        }
    }

    private fun abandonAudioFocus() {
        runCatching {
            val am = getSystemService(AudioManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(focusListener)
            }
        }
        focusRequest = null
    }

    private fun pcmLevel(pcm: ByteArray): Float {
        if (pcm.size < 2) return 0f
        var peak = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            val a = abs(sample)
            if (a > peak) peak = a
            i += 2
        }
        return (peak / 18000f).coerceIn(0.08f, 1f)
    }

    private fun pcmRms(pcm: ByteArray, length: Int): Double {
        val samples = length / 2
        if (samples <= 0) return 0.0
        var sum = 0.0
        var i = 0
        while (i + 1 < length) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toDouble()
            sum += s * s
            i += 2
        }
        return sqrt(sum / samples)
    }

    private fun nowIso(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    private fun makeChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CH_DIRECT, "مكالمة تومة المباشرة", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_DIRECT)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return b
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("تومة")
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }
}
