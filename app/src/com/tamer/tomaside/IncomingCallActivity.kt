package com.tamer.tomaside

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import java.io.File

/**
 * شاشة المكالمة: بترن، وبيظهر نص الجملة، وفيه زرار رد وزرار رفض.
 * الرد بينزّل الصوت كامل ويتأكد من الحجم والبصمة وبعدين يشغّله.
 * مفيش تشغيل وأنا لسه بنزّل — الصوت بيبدأ بس لما الملف يبقى كامل وصح.
 */
class IncomingCallActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var answered = false
    private var pendingAnswer = false
    private var finished = false
    private var callId = ""
    private var callText = ""
    private var callSize = 0L
    private var callSha = ""

    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var textView: TextView
    private lateinit var progress: TextView
    private lateinit var answerButton: android.widget.ImageButton
    private lateinit var incomingGroup: android.view.View
    private lateinit var incallGroup: android.view.View
    private lateinit var callTimer: android.widget.TextView
    private lateinit var liveState: android.widget.TextView
    private var startedAt = 0L
    private lateinit var declineButton: android.widget.ImageButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Crash.install(this)
        setContentView(R.layout.activity_call)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        title = findViewById(R.id.callTitle)
        sub = findViewById(R.id.callSub)
        textView = findViewById(R.id.callText)
        progress = findViewById(R.id.callProgress)
        answerButton = findViewById(R.id.answerButton)
        incomingGroup = findViewById(R.id.incomingGroup)
        incallGroup = findViewById(R.id.incallGroup)
        callTimer = findViewById(R.id.callTimer)
        liveState = findViewById(R.id.liveState)
        findViewById<android.widget.ImageButton>(R.id.endButton).setOnClickListener { endCall() }
        findViewById<android.widget.ImageButton>(R.id.muteButton).setOnClickListener { toggleMute() }
        findViewById<android.widget.ImageButton>(R.id.speakerButton).setOnClickListener { toggleSpeakerBtn() }
        setupCharacter(findViewById(R.id.charIdle), findViewById(R.id.charTalk))
        setupCharacter(findViewById(R.id.charIdleCall), findViewById(R.id.charTalkCall))
        declineButton = findViewById(R.id.declineButton)

        callId = intent.getStringExtra(SideService.EXTRA_ID) ?: ""
        callText = intent.getStringExtra(SideService.EXTRA_TEXT) ?: ""
        callSize = intent.getLongExtra(SideService.EXTRA_SIZE, 0L)
        callSha = intent.getStringExtra(SideService.EXTRA_SHA) ?: ""
        val caller = intent.getStringExtra(SideService.EXTRA_CALLER)?.ifEmpty { "تومة" } ?: "تومة"
        title.text = "$caller بيتصل"
        val voice = intent.getStringExtra(SideService.EXTRA_VOICE) ?: ""
        val dur = intent.getDoubleExtra(SideService.EXTRA_DUR, 0.0)

        TLog.line(this, "SIDE", "call-screen", "$callId | $callText")
        if (callId.isEmpty()) {
            TLog.line(this, "SIDE", "call-screen-empty", "مفيش معرف مكالمة")
            finish()
            return
        }

        if (callText.isNotEmpty()) {
            textView.text = callText
            textView.visibility = View.VISIBLE
        }
        sub.text = if (voice.isNotEmpty()) "صوت $voice${if (dur > 0) " · %.1f ثانية".format(dur) else ""}" else ""

        // المايك بيتطلب هنا بالظبط: هو لسه بيدوس «رد» وعارف إنه داخل مكالمة.
        // لو رفض، المكالمة مش بتفشل — بنكمّل استقبال بس، والشرح على الشاشة.
        if (!Perm.hasMic(this)) {
            progress.text = "عشان تومة يسمعك في المكالمة، التطبيق محتاج المايك"
        }
        // مكالمة مباشرة بدأها هو من الزرار: مفيش داعي يدوس «رد» تاني
        val m = intent.getStringExtra(SideService.EXTRA_MODE)
        val autoDirect = m == "direct"
        if (autoDirect) {
            ui.post { answer() }
            return
        }
        answerButton.setOnClickListener { onAnswerTapped() }
        declineButton.setOnClickListener { decline("declined") }

        // لو مردش في ٤٥ ثانية: مكالمة فايتة، والقفل بيتقفل لوحده
        ui.postDelayed({
            if (!answered && !finished) decline("missed")
        }, 45_000L)
    }

    private fun onAnswerTapped() {
        if (Perm.hasMic(this)) {
            Perm.logMic(this)
            answer()
            return
        }
        // رفضها أول ما فتح التطبيق؟ بنسأل مرة واحدة بس وقت أول رد — وقتها
        // السبب واضح — وبعد كده مابنزنش تاني.
        if (Settings.get(this, "asked_mic_on_call", "0") != "1") {
            Settings.set(this, "asked_mic_on_call", "1")
            Perm.log(this, "record_audio", false)
            pendingAnswer = true
            Perm.requestMic(this)
            return
        }
        receiveOnly("الميكروفون مرفوض من أول مرة")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != Perm.REQ_MIC) return
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        Perm.log(this, "record_audio", granted)
        if (granted) {
            if (pendingAnswer) answer()
            return
        }
        receiveOnly("مرفوض")
    }

    /**
     * رفض المايك: المكالمة تكمّل — يسمع بس. مفيش فشل، ومفيش زن تاني،
     * وفيه زرار يفتح إعدادات التطبيق لو حب يسمح بعدين.
     */
    private fun receiveOnly(why: String) {
        pendingAnswer = false
        TLog.line(this, "SIDE", "mic-denied", "receive-only | $why")
        title.setText(R.string.playing)
        progress.text = "المكالمة هتشتغل استقبال بس — تومة مش هيسمعك. " +
            "تقدر تسمح بالمايك من إعدادات التطبيق."
        declineButton.setOnClickListener {
            val i = android.content.Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:$packageName")
            )
            startActivity(i)
        }
        answer()
    }

    private fun answer() {
        if (answered || finished) return
        // المكالمة الحية: الموبايل بيبقى ميكروفون تومة وسماعته، والصوت بيمشي
        // سوكيت في الاتجاهين — مش ملف بينزل.
        val mode = intent.getStringExtra(SideService.EXTRA_MODE) ?: "file"
        if (mode == "direct" || mode == "sim") {
            startDirect()
            return
        }
        if (mode == "live") {
            // مكالمة حية مالهاش ملف خالص: اللي على السيرفر ٣٢٠ بايت فاضي،
            // فمهما كان سويتش التشغيل الحي مقفول، مفيش حاجة ننزّلها.
            if (Settings.get(this, "live", "0") != "1") {
                TLog.line(this, "SIDE", "live-mode-off", "$callId | التشغيل الحي مقفول في الإعدادات — المكالمة دي حية فمفيش ملف")
            }
            startLive()
            return
        }
        answerFile()
    }

    /** المسار القديم اللي شغال: نزّل الملف كامل، اتأكد من البصمة، شغّله. */
    private fun answerFile() {
        if (answered || finished) return
        answered = true
        Ring.stop()
        title.setText(R.string.preparing)
        answerButton.isEnabled = false
        declineButton.isEnabled = false
        showInCall()
        TLog.line(this, "SIDE", "answered", callId)

        val relay = Relay(Settings.relayUrl(this), Settings.relayKey(this))
        Thread({
            try {
                relay.state(callId, "answered", Settings.get(this, "device", ""))
            } catch (e: Exception) {
                TLog.line(this, "SIDE", "ack-answered-failed", errText(e))
            }
            val out = File(cacheDir, "call-$callId.wav")
            val started = System.currentTimeMillis()
            try {
                val got = relay.download(callId, out)
                val ms = System.currentTimeMillis() - started
                TLog.line(this, "SIDE", "audio-downloaded",
                    "$got بايت في $ms مللي | ${(got / 1024.0 / (ms / 1000.0 + 0.001)).toInt()} ك.ب/ث")
                if (callSize > 0 && got != callSize) {
                    mismatch("الحجم مش مطابق: نزّلنا $got بايت والسيرفر قال $callSize")
                    return@Thread
                }
                if (callSha.isNotEmpty()) {
                    val sha = Relay.sha256(out)
                    if (!sha.equals(callSha, ignoreCase = true)) {
                        mismatch("البصمة مش مطابقة — الملف اللي وصل مش هو اللي اتبعت")
                        return@Thread
                    }
                    TLog.line(this, "SIDE", "sha-ok", "sha256 مطابق | $got بايت")
                }
                ui.post { play(out) }
            } catch (e: Exception) {
                fail("التحميل فشل: ${errText(e)}")
            }
        }, "toma-side-download").start()
    }

    private fun startLive() {
        answered = true
        Ring.stop()
        try {
            LiveCallService.start(this)
        } catch (t: Throwable) {
            // لو الخدمة نفسها رمت (صلاحية/نوع خدمة/إشعار) بنقولها بالعربي
            // بدل ما التطبيق يقع من غير سطر في اللوج.
            TLog.line(this, "SIDE", "live-start-failed", "${t.javaClass.simpleName}: ${t.message ?: ""}")
            title.setText(R.string.status_error)
            progress.text = "المكالمة الحية مافتحتش: ${t.javaClass.simpleName}"
            answerButton.isEnabled = false
            
            declineButton.setOnClickListener { endLiveFailed() }
            return
        }
        title.setText(R.string.live)
        textView.visibility = View.GONE
        answerButton.isEnabled = true
        
        answerButton.setOnClickListener {
            val on = LiveCallService.toggleSpeaker()
            progress.text = if (on) "الصوت على السماعة الخارجية" else "الصوت على سماعة الأذن"
        }
        
        declineButton.setOnClickListener { endLive() }
        // لازم نقول للسيرفر إنه اترد: الكمبيوتر مستني الكلمة دي عشان يفتح
        // القناة الحية. من غيرها الموبايل بيرن ويرد والكمبيوتر مابيدخلش.
        ack("answered", "live")
        showInCall()
        TLog.line(this, "SIDE", "live-start", callId)
        // لو المكالمة الحية مافتحتش (مايك/سوكيت/سماعة)، بنقول السبب بالعربي
        // وبنرجع للملف على طول — مفيش مكالمة ميتة في إيده.
        ui.postDelayed({
            if (!finished && LiveCallService.framesDown == 0 && LiveCallService.lastError.isNotEmpty()) {
                liveFallback(LiveCallService.lastError)
            }
        }, 6000L)
        ui.postDelayed({ liveTick() }, 400L)
    }

    /**
     * المكالمة الحية مافتحتش. مفيش ملف أسمّعه (المكالمة الحية مالهاش ملف)،
     * فبنقول السبب بالعربي وبنقفل — مفيش محاولة تشغيل ملف فاضي.
     */
    private fun liveFallback(reason: String) {
        if (finished) return
        TLog.line(this, "SIDE", "live-failed", "$callId | $reason")
        LiveCallService.stop(this)
        title.setText(R.string.status_error)
        progress.text = "المكالمة الحية مافتحتش: $reason\nمفيش ملف أسمّعه — ابعت اللوج من التطبيق."
        answerButton.isEnabled = false
        
        declineButton.setOnClickListener { endLiveFailed() }
        ack("failed", "live: $reason")
    }

    private fun endLiveFailed() {
        if (finished) return
        finished = true
        LiveCallService.stop(this)
        TLog.line(this, "SIDE", "live-end", "$callId | failed")
        finishCall()
    }

    private fun liveTick() {
        if (finished) return
        val mic = if (LiveCallService.micOpen) "المايك شغال" else "المايك مقفول"
        val peer = if (LiveCallService.peerSeen) "متوصل بالكمبيوتر" else "مستني الكمبيوتر"
        val talk = if (LiveCallService.talking) " · بيتكلم" else ""
        val err = LiveCallService.lastError
        progress.text = "$mic · $peer$talk · نازل ${LiveCallService.framesDown} · طالع ${LiveCallService.framesUp}" +
            (if (err.isNotEmpty()) "\n$err" else "")
        ui.postDelayed({ liveTick() }, 500L)
    }

    private fun endLive() {
        finished = true
        LiveCallService.stop(this)
        TLog.line(this, "SIDE", "live-end", callId)
        ack("played", "live")
        finishCall()
    }

    /** المكالمة المباشرة: الموبايل بيكلم جيميني من غير كمبيوتر. */
    private fun startDirect() {
        if (answered) return
        answered = true
        Ring.stop()
        DirectCallService.callId = callId
        DirectCallService.briefReason = intent.getStringExtra(SideService.EXTRA_BRIEF) ?: ""
        DirectCallService.briefOpening = intent.getStringExtra(SideService.EXTRA_BRIEF_OPENING) ?: ""
        DirectCallService.briefContext = intent.getStringExtra(SideService.EXTRA_BRIEF_CONTEXT) ?: ""
        DirectCallService.briefCaller = intent.getStringExtra(SideService.EXTRA_BRIEF_CALLER) ?: ""
        try {
            DirectCallService.start(this)
        } catch (t: Throwable) {
            TLog.line(this, "SIDE", "direct-start-failed", "${t.javaClass.simpleName}: ${t.message ?: ""}")
            title.setText(R.string.status_error)
            progress.text = "المكالمة المباشرة مافتحتش: ${t.javaClass.simpleName}"
            answerButton.isEnabled = false
            
            declineButton.setOnClickListener { endDirect() }
            return
        }
        title.setText(R.string.direct)
        textView.visibility = View.GONE
        answerButton.isEnabled = true
        
        answerButton.setOnClickListener {
            val on = DirectCallService.toggleSpeaker()
            progress.text = if (on) "الصوت على السماعة الخارجية" else "الصوت على سماعة الأذن"
        }
        
        declineButton.setOnClickListener { endDirect() }
        showInCall()
        findViewById<android.widget.ImageButton>(R.id.speakerButton).alpha =
            if (DirectCallService.speakerOn) 1f else 0.45f
        TLog.line(this, "SIDE", "direct-start", callId)
        ui.postDelayed({ directTick() }, 400L)
    }

    /** بنقل من شاشة «مكالمة واردة» لشاشة «أثناء المكالمة» + عدّاد. */
    private fun showInCall() {
        incomingGroup.visibility = android.view.View.GONE
        incallGroup.visibility = android.view.View.VISIBLE
        if (startedAt == 0L) {
            startedAt = System.currentTimeMillis()
            ui.postDelayed(object : Runnable {
                override fun run() {
                    if (finished) return
                    val secs = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
                    callTimer.text = String.format("%02d:%02d", secs / 60, secs % 60)
                    ui.postDelayed(this, 500)
                }
            }, 300)
        }
    }

    private fun toggleMute() {
        val m = !DirectCallService.muted
        DirectCallService.muted = m
        liveState.text = if (m) "المايك مقفول" else "بيتكلم..."
        TLog.line(this, "SIDE", "mute", if (m) "on" else "off")
    }

    private fun toggleSpeakerBtn() {
        val on = DirectCallService.setSpeaker(!DirectCallService.speakerOn)
        // الأيقونة بتعكس الوضع الحقيقي، والأثر بيتشال لما يكون على سماعة الأذن
        findViewById<android.widget.ImageButton>(R.id.speakerButton).alpha = if (on) 1f else 0.45f
        liveState.text = if (on) "الصوت على السماعة الخارجية" else "الصوت على سماعة الأذن"
        TLog.line(this, "SIDE", "route", if (on) "speaker" else "earpiece")
    }

    private fun endCall() {
        when {
            DirectCallService.active -> endDirect()
            LiveCallService.active -> endLive()
            else -> {
                finished = true
                finishCall()
            }
        }
    }

    private fun setupCharacter(idle: android.view.TextureView, talk: android.view.TextureView) {
        val idleV = CharacterVideo(this, idle, R.raw.char_idle)
        val talkV = CharacterVideo(this, talk, R.raw.char_talk)
        idleV.start()
        talk.visibility = android.view.View.INVISIBLE
        var talkOn = false
        ui.postDelayed(object : Runnable {
            override fun run() {
                if (finished) return
                val talking = (DirectCallService.active && DirectCallService.talking) ||
                    (LiveCallService.active && LiveCallService.talking)
                if (talking && !talkOn) {
                    talkOn = true
                    talk.visibility = android.view.View.VISIBLE
                    talkV.start()
                    idle.visibility = android.view.View.INVISIBLE
                    idleV.stop()
                } else if (!talking && talkOn) {
                    talkOn = false
                    idle.visibility = android.view.View.VISIBLE
                    idleV.start()
                    talk.visibility = android.view.View.INVISIBLE
                    talkV.stop()
                }
                ui.postDelayed(this, 400)
            }
        }, 400)
    }

    private fun directTick() {
        if (finished) return
        val mic = if (DirectCallService.micOpen) "المايك شغال" else "المايك مقفول"
        val st = when {
            DirectCallService.lastError.isNotEmpty() -> "مشكلة"
            DirectCallService.ready -> "متوصل بتومة"
            else -> "بيتصل…"
        }
        val talk = if (DirectCallService.talking) " · بيتكلم" else ""
        liveState.text = when {
            DirectCallService.lastError.isNotEmpty() -> DirectCallService.lastError.take(60)
            DirectCallService.muted -> "المايك مقفول"
            DirectCallService.talking -> "بيسمعك..."
            DirectCallService.ready -> "بيتكلم..."
            else -> "بيتصل…"
        }
        progress.text = "$mic · $st$talk · نازل ${DirectCallService.framesDown} · طالع ${DirectCallService.framesUp}" +
            (if (DirectCallService.warning.isNotEmpty()) "\n${DirectCallService.warning}" else "")
        ui.postDelayed({ directTick() }, 500L)
    }

    private fun endDirect() {
        if (finished) return
        finished = true
        DirectCallService.stop(this)
        TLog.line(this, "SIDE", "direct-end", callId)
        finishCall()
    }

    private fun play(file: File) {
        title.setText(R.string.playing)
        progress.text = "جاهز · ${file.length() / 1024} ك.ب"
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val now = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (now < max) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0)
                TLog.line(this, "SIDE", "volume-raised", "من $now لـ$max (أعلى صوت)")
            }
        } catch (e: Exception) {
            TLog.line(this, "SIDE", "volume-failed", errText(e))
        }
        try {
            val p = MediaPlayer()
            p.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener {
                TLog.line(this, "SIDE", "played", callId)
                ack("played")
                finishCall()
            }
            p.setOnErrorListener { _, what, extra ->
                fail("التشغيل فشل ($what/$extra)")
                true
            }
            p.prepare()
            p.start()
            player = p
            TLog.line(this, "SIDE", "playing", "${file.length()} بايت | ${p.duration} مللي")
            tick()
        } catch (e: Exception) {
            fail("التشغيل فشل: ${errText(e)}")
        }
    }

    private fun tick() {
        val p = player ?: return
        val pos = runCatching { p.currentPosition }.getOrDefault(0)
        val dur = runCatching { p.duration }.getOrDefault(0)
        if (dur > 0) {
            val pct = (pos * 100 / dur).coerceIn(0, 100)
            progress.text = "بيتكلم · $pct٪ · ${pos / 1000} من ${dur / 1000} ثانية"
        }
        ui.postDelayed({ if (player != null) tick() }, 300L)
    }

    /**
     * الحالة بتروح للريلاي في خيط لوحده — أي طلب شبكة على خيط الواجهة
     * بيرمي NetworkOnMainThreadException ويقفل التطبيق.
     */
    /** رسالة الغلط: لو فاضية (زي NetworkOnMainThreadException) بنكتب نوعه. */
    private fun errText(e: Exception): String {
        val m = e.message
        return if (m.isNullOrBlank()) e.javaClass.simpleName else m.take(160)
    }

    private fun ack(state: String, note: String = "") {
        val url = Settings.relayUrl(this)
        val key = Settings.relayKey(this)
        val id = callId
        val dev = Settings.get(this, "device", "")
        Thread({
            // محاولتين: الحالة مهمة — الكمبيوتر بيستنى يعرف إنه اترد قبل ما يبعت.
            var last: Exception? = null
            for (attempt in 1..2) {
                try {
                    Relay(url, key).state(id, state, note.ifEmpty { dev })
                    return@Thread
                } catch (e: Exception) {
                    last = e
                    if (attempt == 1) Thread.sleep(400)
                }
            }
            TLog.line(this, "SIDE", "ack-$state-failed", errText(last ?: Exception()))
        }, "toma-side-ack").start()
    }

    private fun fail(reason: String) {
        TLog.line(this, "SIDE", "call-failed", "$callId | $reason")
        ui.post {
            title.setText(R.string.status_error)
            progress.text = reason
            answerButton.isEnabled = false
            declineButton.isEnabled = true
            
        }
        ack("failed", reason)
    }

    /**
     * الملف مش مطابق: مفيش تشغيل خالص. ده وعد التصميم كله — لو الملف مش
     * هو اللي اتبعت، مانسمعش حاجة غلط.
     */
    private fun mismatch(reason: String) {
        TLog.line(this, "SIDE", "audio-mismatch", "$callId | $reason")
        ui.post {
            title.setText("الصوت مش مطابق")
            progress.text = reason + "\nمش هيشتغل — ابعت اللوج من التطبيق."
            answerButton.isEnabled = false
            declineButton.isEnabled = true
        }
        ack("failed", reason)
    }

    private fun decline(state: String) {
        if (finished) return
        finished = true
        Ring.stop()
        TLog.line(this, "SIDE", "declined", "$callId | $state")
        ack(state, if (state == "missed") "محدش رد في ٤٥ ثانية" else "")
        finishCall()
    }

    private fun finishCall() {
        finished = true
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.cancel(SideService.NOTIF_CALL)
        ui.postDelayed({ finish() }, 400L)
    }

    override fun onBackPressed() {
        if (!answered) decline("declined") else finishCall()
    }

    override fun onDestroy() {
        if (LiveCallService.active) LiveCallService.stop(this)
        if (DirectCallService.active) DirectCallService.stop(this)
        Ring.stop()
        runCatching { player?.stop(); player?.release() }
        player = null
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.cancel(SideService.NOTIF_CALL)
        super.onDestroy()
    }
}
