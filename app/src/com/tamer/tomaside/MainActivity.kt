package com.tamer.tomaside

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** الشاشة الرئيسية: الحالة، التشغيل، الإعدادات، واللوج. */
class MainActivity : android.app.Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var statusText: TextView
    private lateinit var statusDetail: TextView
    private lateinit var armButton: Button
    private lateinit var relayUrl: EditText
    private lateinit var relayKey: EditText
    private lateinit var geminiKey: EditText
    private lateinit var navHome: android.view.View
    private lateinit var navLog: android.view.View
    private lateinit var navSettings: android.view.View
    private lateinit var screenHome: android.view.View
    private lateinit var screenLog: android.view.View
    private lateinit var screenSettings: android.view.View
    private lateinit var pollSeconds: EditText
    private lateinit var deviceName: EditText
    private lateinit var accountLine: TextView
    private lateinit var logText: TextView
    private var testPlayer: MediaPlayer? = null
    private val LIVE_BUILD = true
    private var selfTestRunning = false
    private lateinit var selfTestButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Crash.install(this)
        Settings.load(this)
        setContentView(R.layout.activity_main)
        TLog.line(this, "SIDE", "app-open", "${appVersion()} | ${Build.MANUFACTURER} ${Build.MODEL} | API ${Build.VERSION.SDK_INT}")

        statusText = findViewById(R.id.statusPill)
        statusDetail = findViewById(R.id.statusDetail)
        armButton = findViewById(R.id.armButton)
        relayUrl = findViewById(R.id.relayUrl)
        relayKey = findViewById(R.id.relayKey)
        pollSeconds = findViewById(R.id.pollSeconds)
        deviceName = findViewById(R.id.deviceName)
        accountLine = findViewById(R.id.accountLine)
        logText = findViewById(R.id.logText)

        relayUrl.setText(Settings.relayUrl(this))
        relayKey.setText(Settings.relayKey(this))
        geminiKey = findViewById(R.id.geminiKey)
        geminiKey.setHint("المفاتيح المحفوظة: ${KeyPool.usableCount(this)}")
        val voiceField = findViewById<EditText>(R.id.voiceName)
        voiceField.setText(Settings.get(this, "voice", Gemini.VOICE))
        findViewById<Button>(R.id.saveVoice).setOnClickListener {
            val v = voiceField.text.toString().trim()
            Settings.set(this, "voice", v.ifEmpty { Gemini.VOICE })
            TLog.line(this, "SIDE", "voice-set", Settings.get(this, "voice", Gemini.VOICE))
            android.widget.Toast.makeText(this, "الصوت: ${Settings.get(this, "voice", Gemini.VOICE)}",
                android.widget.Toast.LENGTH_SHORT).show()
        }
        pollSeconds.setText(Settings.pollSeconds(this).toString())
        deviceName.setText(Settings.get(this, "device", ""))
        accountLine.text = String.format(
            Locale.US, "%s@%s → %s",
            Settings.get(this, "user", ""), Settings.get(this, "domain", ""),
            Settings.get(this, "target", "")
        )

        armButton.setOnClickListener { toggleArm() }
        findViewById<Button>(R.id.testSound).setOnClickListener { testSound() }
        findViewById<Button>(R.id.checkRelay).setOnClickListener { checkRelay() }
        val liveToggle = findViewById<Button>(R.id.liveToggle)
        liveToggle.text = getString(
            if (Settings.get(this, "live", "0") == "1") R.string.live_toggle_on else R.string.live_toggle_off
        )
        liveToggle.setOnClickListener {
            val on = Settings.get(this, "live", "0") != "1"
            Settings.set(this, "live", if (on) "1" else "0")
            liveToggle.text = getString(if (on) R.string.live_toggle_on else R.string.live_toggle_off)
            TLog.line(this, "SIDE", "live-mode", if (on) "on" else "off")
        }
        findViewById<Button>(R.id.directCall).setOnClickListener { startDirectCall() }
        findViewById<Button>(R.id.simulateCall).setOnClickListener { simulateIncoming() }
        navHome = findViewById(R.id.navHome)
        navLog = findViewById(R.id.navLog)
        navSettings = findViewById(R.id.navSettings)
        val kp = KeyPool.load(this)
        findViewById<EditText>(R.id.keyPrimary).setText(kp.getOrNull(0)?.key ?: "")
        findViewById<EditText>(R.id.keyBackup).setText(kp.getOrNull(1)?.key ?: "")
        screenHome = findViewById(R.id.screenHome)
        screenLog = findViewById(R.id.screenLog)
        screenSettings = findViewById(R.id.screenSettings)
        navHome.setOnClickListener { showScreen(0) }
        navLog.setOnClickListener { showScreen(1) }
        navSettings.setOnClickListener { showScreen(2) }
        setupCharacter(findViewById(R.id.charIdle), findViewById(R.id.charTalk))
        setupVolume()
        selfTestButton = findViewById(R.id.selfTest)
        selfTestButton.setOnClickListener { selfTest() }
        findViewById<Button>(R.id.batteryButton).setOnClickListener { battery() }
        findViewById<Button>(R.id.saveGeminiKey).setOnClickListener { saveGeminiKey() }
        findViewById<Button>(R.id.testKeys).setOnClickListener { testKeys() }
        findViewById<Button>(R.id.saveButton).setOnClickListener { saveSettings() }
        findViewById<Button>(R.id.shareLog).setOnClickListener { shareLog() }

        // المايك بيتطلب في بناء المكالمة الحية. البناء ده لسه بيستقبل ملفات،
        // فمش معقول نطلب مايك من غير ما نستخدمه.
        if (LIVE_BUILD) askPermissionsOnLaunch() else askNotifications()
        if (Settings.get(this, "first_run", "1") == "1") {
            Settings.set(this, "first_run", "0")
            showFirstRunDialog()
        }
        if (Settings.armed(this) && !SideService.running) SideService.start(this)
        refresh()
    }

    /**
     * بولّ المفاتيح بيتحفظ في التطبيق نفسه (زي ملف المفاتيح على الديسكتوب):
     * سطر لكل مفتاح، و«label=key» لو حابب يسمّيه. الشاشة بتعرض العدد بس،
     * والمفاتيح نفسها بتفضل مقنّعة.
     */
    private fun saveGeminiKey() {
        val text = geminiKey.text.toString()
        if (text.trim().isEmpty()) {
            KeyPool.save(this, emptyList())
            geminiKey.setText("")
            TLog.line(this, "SIDE", "keys-saved", "0 مفتاح — البولّ اتفضّى")
            android.widget.Toast.makeText(this, "البولّ اتفضّى", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val list = KeyPool.parse(text)
        if (list.isEmpty()) {
            android.widget.Toast.makeText(this, "مفيش مفتاح صالح في السطور دي",
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        KeyPool.save(this, list)
        KeyPool.markGood(this, 0)
        geminiKey.setText("")
        TLog.line(this, "SIDE", "keys-saved", "${list.size} مفتاح | ${list.joinToString(",") { it.label }}")
        android.widget.Toast.makeText(this, "اتحفظ ${list.size} مفتاح",
            android.widget.Toast.LENGTH_SHORT).show()
    }

    /**
     * كل مفتاح بيتجرّب بنداء رخيص مش سوكيت: generateContent على الموديل
     * نفسه وعلى موديل رخيص معروف. الفرق بينهم بيقول السبب: المفتاح مش
     * مسموح له بالخدمة، ولا مقفول خالص، ولا شغال والرفض في الـLive بس.
     */
    private fun testKeys() {
        val list = KeyPool.load(this)
        if (list.isEmpty()) {
            android.widget.Toast.makeText(this, "مفيش مفاتيح محفوظة", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        android.widget.Toast.makeText(this, "بجرّب ${list.size} مفتاح…", android.widget.Toast.LENGTH_SHORT).show()
        Thread({
            val sb = StringBuilder()
            for (i in list.indices) {
                val k = list[i].key
                val live = probe(k, "gemini-4-live")
                val flash = probe(k, "gemini-3.5-flash-lite")
                TLog.line(this, "KEYTEST", "المفتاح ${i + 1}", "live=$live | flash=$flash")
                sb.append("مفتاح ").append(i + 1).append(": live=").append(live)
                    .append(" · flash=").append(flash).append("\n")
            }
            val text = sb.toString()
            ui.post {
                try {
                    android.app.AlertDialog.Builder(this)
                        .setTitle("نتيجة اختبار المفاتيح")
                        .setMessage(text)
                        .setPositiveButton("تمام", null)
                        .show()
                } catch (e: Exception) {
                }
            }
        }, "toma-keytest").start()
    }

    private fun probe(key: String, model: String): String {
        try {
            val u = java.net.URL(
                "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=" +
                    java.net.URLEncoder.encode(key, "UTF-8")
            )
            val c = u.openConnection() as java.net.HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 10000
            c.readTimeout = 20000
            c.setRequestProperty("Content-Type", "application/json")
            val os = c.outputStream
            os.write("{\"contents\":[{\"parts\":[{\"text\":\"مرحبا\"}]}]}".toByteArray(Charsets.UTF_8))
            os.flush(); os.close()
            val code = c.responseCode
            val st = if (code in 200..299) c.inputStream else c.errorStream
            val body = if (st != null) { val r = st.bufferedReader(); val t = r.readText(); r.close(); t } else ""
            return if (code in 200..299) "OK" else "$code " + body.replace("\n", " ").take(70)
        } catch (e: Exception) {
            return "ERR " + e.javaClass.simpleName
        }
    }

    /** الإصدار الحقيقي من الحزمة — قبل كده كان مكتوب v1.0.0 بالأيد. */
    private fun appVersion(): String = try {
        val pi = packageManager.getPackageInfo(packageName, 0)
        "v" + pi.versionName + " (" + (if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()) + ")"
    } catch (e: Exception) {
        "v?"
    }

    // ------------------------------------------------------ الواجهة الجديدة

    private fun showScreen(which: Int) {
        screenHome.visibility = if (which == 0) android.view.View.VISIBLE else android.view.View.GONE
        screenLog.visibility = if (which == 1) android.view.View.VISIBLE else android.view.View.GONE
        screenSettings.visibility = if (which == 2) android.view.View.VISIBLE else android.view.View.GONE
        val on = getColor(R.color.primary)
        val off = getColor(R.color.text_soft)
        findViewById<android.widget.TextView>(R.id.navHomeText).setTextColor(if (which == 0) on else off)
        findViewById<android.widget.TextView>(R.id.navLogText).setTextColor(if (which == 1) on else off)
        findViewById<android.widget.TextView>(R.id.navSettingsText).setTextColor(if (which == 2) on else off)
        if (which == 1) renderLog()
        if (which == 2) findViewById<TextView>(R.id.keysHint).text =
            "المفاتيح المحفوظة: ${KeyPool.usableCount(this)}"
    }

    /** الشخصية: فيديو idle، ولما تومة يتكلم بنقل على talk. */
    private fun setupCharacter(idle: android.view.TextureView, talk: android.view.TextureView) {
        val idleV = CharacterVideo(this, idle, R.raw.char_idle)
        val talkV = CharacterVideo(this, talk, R.raw.char_talk)
        idleV.start()
        talk.visibility = android.view.View.INVISIBLE
        var talkOn = false
        ui.postDelayed(object : Runnable {
            override fun run() {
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
        }, 500)
    }

    private fun setupVolume() {
        val bar = findViewById<android.widget.SeekBar>(R.id.volumeBar)
        bar.progress = Settings.get(this, "volume", "80").toIntOrNull() ?: 80
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                Settings.set(this@MainActivity, "volume", p.toString())
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
    }

    private fun renderLog() {
        val box = findViewById<android.widget.LinearLayout>(R.id.logList)
        box.removeAllViews()
        val list = CallLog.load(this)
        if (list.isEmpty()) {
            val t = android.widget.TextView(this)
            t.text = "لسه مفيش مكالمات"
            t.setTextColor(getColor(R.color.text_soft))
            t.setPadding(16, 24, 16, 24)
            box.addView(t)
            return
        }
        val fmt = java.text.SimpleDateFormat("d MMM · HH:mm", java.util.Locale("ar", "EG"))
        for (e in list) {
            val row = android.widget.LinearLayout(this)
            row.orientation = android.widget.LinearLayout.VERTICAL
            row.setPadding(16, 12, 16, 12)
            val head = android.widget.TextView(this)
            val mins = e.seconds / 60
            val secs = e.seconds % 60
            val dur = if (e.seconds > 0) String.format("%d:%02d", mins, secs) else "—"
            head.text = "${fmt.format(java.util.Date(e.ts))} · $dur · ${if (e.kind == "missed") "فايتة" else "صادرة"}"
            head.setTextColor(getColor(R.color.text))
            head.textSize = 15f
            val sub = android.widget.TextView(this)
            sub.text = e.summary
            sub.setTextColor(getColor(R.color.text_soft))
            sub.textSize = 13f
            row.addView(head)
            row.addView(sub)
            box.addView(row)
        }
    }

    /** محاكاة مكالمة واردة: نفس شاشة المكالمة، من غير ما نقول إن تومة اتصل. */
    private fun simulateIncoming() {
        val i = android.content.Intent(this, IncomingCallActivity::class.java)
        i.putExtra(SideService.EXTRA_ID, "sim-" + System.currentTimeMillis())
        i.putExtra(SideService.EXTRA_TEXT, "«خلصت المهمة، تعالى شوف»")
        i.putExtra(SideService.EXTRA_CALLER, "تومة")
        i.putExtra(SideService.EXTRA_MODE, "sim")
        startActivity(i)
    }

    /** مكالمة مباشرة: نفس شاشة المكالمة، بس من غير كمبيوتر في النص. */
    private fun startDirectCall() {
        if (!Perm.hasMic(this)) {
            Perm.requestMic(this)
            return
        }
        if (KeyPool.usableCount(this) == 0) {
            android.widget.Toast.makeText(this, "محتاج مفتاح جيميني الأول — الإعدادات", android.widget.Toast.LENGTH_LONG).show()
            showScreen(2)
            return
        }
        val i = android.content.Intent(this, IncomingCallActivity::class.java)
        i.putExtra(SideService.EXTRA_ID, "direct-" + System.currentTimeMillis())
        i.putExtra(SideService.EXTRA_TEXT, "مكالمة مباشرة مع تومة")
        i.putExtra(SideService.EXTRA_CALLER, "تومة")
        i.putExtra(SideService.EXTRA_MODE, "direct")
        startActivity(i)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        runCatching { testPlayer?.release() }
        testPlayer = null
        super.onDestroy()
    }

    // ------------------------------------------------------------- الحالة
    private fun refresh() {
        val armed = Settings.armed(this)
        val ringing = false
        val status = when {
            SideService.running && SideService.lastError.isNotEmpty() -> getString(R.string.status_error)
            SideService.running -> getString(R.string.status_armed)
            else -> getString(R.string.status_idle)
        }
        statusText.text = status
        val parts = ArrayList<String>()
        if (SideService.lastPollAt > 0) {
            parts.add("آخر سؤال: " + SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(SideService.lastPollAt)))
        }
        if (SideService.lastError.isNotEmpty()) parts.add("خطأ: " + SideService.lastError)
        if (SideService.lastCallAt > 0) {
            parts.add("آخر مكالمة: " + SimpleDateFormat("HH:mm", Locale.US).format(Date(SideService.lastCallAt)) +
                " — " + SideService.lastCallText.take(50))
        }
        if (Settings.relayKey(this).isEmpty()) {
            parts.add("مفيش مفتاح للريلاي — الصقه في الإعدادات تحت واحفظ، من غيره مفيش مكالمة هتوصل")
        } else if (parts.isEmpty()) {
            parts.add(if (armed) "بيبدأ…" else "دوس «شغّل الاستقبال» عشان يبقى جاهز للمكالمات")
        }
        statusDetail.text = parts.joinToString("\n")
        armButton.text = getString(if (SideService.running) R.string.arm_off else R.string.arm_on)
        logText.text = TLog.tail(this, 40)
        ui.postDelayed({ refresh() }, 1500L)
    }

    /**
     * أول تشغيل: اللي لازم يتعمل عشان الاستقبال يعيش على شاومي/أوبو/فيفو/سامسونج.
     * الشرح بالعربي وبزرار واحد للإعفاء من تحسين البطارية.
     */
    private fun showFirstRunDialog() {
        val hasKey = Settings.relayKey(this).isNotEmpty()
        val sb = StringBuilder()
        sb.append("عشان مكالمة تومة توصلك والموبايل في جيبك:\n\n")
        sb.append("١) اسمح بالإشعارات.\n")
        sb.append("٢) دوس الزرار اللي تحت واختار «بدون قيود» — شاومي وأوبو وفيفو وسامسونج بيقتلوا الاستقبال في الخلفية لو سبوه على «محسّن».\n")
        sb.append("٣) الصق مفتاح الريلاي في الإعدادات واحفظ.\n\n")
        sb.append(if (hasKey) "المفتاح موجود بالفعل." else "مفيش مفتاح لسه — من غيره مفيش أي مكالمة هتوصل.")
        android.app.AlertDialog.Builder(this)
            .setTitle("قبل ما تبدأ")
            .setMessage(sb.toString())
            .setPositiveButton("إعدادات البطارية") { _, _ -> battery() }
            .setNegativeButton("تمام") { _, _ -> }
            .show()
        TLog.line(this, "SIDE", "first-run", if (hasKey) "key=yes" else "key=no")
    }

    private fun toggleArm() {
        // بنسجّل الضغطة نفسها عشان نعرف مين اللي غيّر الحالة — التطبيق ولا إيده.
        TLog.line(this, "SIDE", "arm-tap", if (SideService.running) "tap=disarm" else "tap=arm")
        if (SideService.running) {
            Settings.set(this, "armed", "0")
            SideService.stop(this)
            TLog.line(this, "SIDE", "disarmed", "")
        } else {
            Settings.set(this, "armed", "1")
            SideService.start(this)
            TLog.line(this, "SIDE", "armed", Settings.relayUrl(this))
        }
        ui.postDelayed({ refresh() }, 600L)
    }

    /**
     * «جرّب مكالمة» — التطبيق بيبعت مكالمة لنفسه عن طريق الريلاي بنفس الطريقة
     * اللي الكمبيوتر بيعملها بالظبط، وبعدها المسار العادي هو اللي بيكمّل:
     * اللفة تلاقيها، ترن، ترد، تنزّل، تتأكد من البصمة، تشغّل.
     * يعني اختبار كامل من غير كمبيوتر ومن غير أي خطوة تانية.
     */
    private fun selfTest() {
        // دوسة واحدة = مكالمة واحدة. الزرار بيتقفل لحد ما المكالمة تخلص،
        // وإلا كل دوسة بتزوّد رنة (حصل فعلًا: ٣ رنات من دوسة).
        if (selfTestRunning) return
        val key = Settings.relayKey(this)
        if (key.isEmpty()) {
            statusDetail.text = "لازم مفتاح الريلاي الأول — الصقه في الإعدادات واحفظ"
            return
        }
        selfTestRunning = true
        selfTestButton.isEnabled = false
        selfTestButton.text = "بيبعت…"
        statusDetail.text = "بيبعت مكالمة تجريبية…"
        val url = Settings.relayUrl(this)
        Thread({
            try {
                val bytes = resources.openRawResource(R.raw.tone).use { it.readBytes() }
                val sha = sha256(bytes)
                val dur = bytes.size / 16000.0
                val relay = Relay(url, key)
                val id = relay.create(
                    "دي مكالمة تجريبية من تومة — اختبار من غير كمبيوتر", "test",
                    dur, bytes.size.toLong(), sha
                )
                TLog.line(this, "SIDE", "self-test", "posted $id")
                val stored = relay.upload(id, bytes)
                TLog.line(this, "SIDE", "self-test", "audio ${bytes.size} بايت | خزن $stored")
                SideService.rewindLastSeen(System.currentTimeMillis() - 5000L)
                if (!SideService.running) {
                    Settings.set(this, "armed", "1")
                    SideService.start(this)
                }
                ui.post { statusDetail.text = "اتبعتت مكالمة تجريبية ($id) — المفروض يرن دلوقتي" }
            } catch (e: Exception) {
                val why = e.message
                val text = if (why.isNullOrBlank()) e.javaClass.simpleName else why.take(140)
                TLog.line(this, "SIDE", "self-test-failed", text)
                ui.post { statusDetail.text = "التجربة فشلت: $text" }
            } finally {
                ui.post {
                    selfTestRunning = false
                    selfTestButton.isEnabled = true
                    selfTestButton.text = getString(R.string.self_test)
                }
            }
        }, "toma-side-selftest").start()
    }

    private fun sha256(data: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val d = md.digest(data)
        val sb = StringBuilder()
        for (b in d) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    private fun saveSettings() {
        val p1 = findViewById<EditText>(R.id.keyPrimary).text.toString().trim()
        val p2 = findViewById<EditText>(R.id.keyBackup).text.toString().trim()
        if (p1.isNotEmpty() || p2.isNotEmpty()) {
            val list = ArrayList<KeyPool.Entry>()
            if (p1.isNotEmpty()) list.add(KeyPool.Entry("key-1", p1.filter { it.code in 33..126 }))
            if (p2.isNotEmpty()) list.add(KeyPool.Entry("key-2", p2.filter { it.code in 33..126 }))
            KeyPool.save(this, list)
            KeyPool.markGood(this, 0)
            TLog.line(this, "SIDE", "keys-saved", "${list.size} مفتاح من الإعدادات")
        }
        val url = relayUrl.text.toString().trim().trimEnd('/')
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            statusDetail.text = "العنوان لازم يبدأ بـ https://"
            return
        }
        Settings.set(this, "relay_url", url)
        Settings.set(this, "relay_key", relayKey.text.toString().trim())
        Settings.set(this, "poll_seconds", (pollSeconds.text.toString().toIntOrNull() ?: 2).coerceIn(1, 30).toString())
        Settings.set(this, "device", deviceName.text.toString().trim())
        TLog.line(this, "SIDE", "settings-saved", "$url | كل ${Settings.pollSeconds(this)} ثانية")
        statusDetail.text = "اتحفظ في ${Settings.file(this).absolutePath}"
        if (SideService.running) {
            SideService.stop(this)
            SideService.start(this)
        }
    }

    // ------------------------------------------------------------- أدوات
    private fun testSound() {
        runCatching { testPlayer?.release() }
        try {
            val afd = resources.openRawResourceFd(R.raw.tone)
            val p = MediaPlayer()
            p.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            p.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            p.setOnCompletionListener { statusDetail.text = "الصوت خلص — لو سمعته واضح يبقى التشغيل تمام" }
            p.prepare()
            p.start()
            testPlayer = p
            statusDetail.text = "بيشغّل نغمة الاختبار…"
            TLog.line(this, "SIDE", "test-sound", "tone")
        } catch (e: Exception) {
            statusDetail.text = "الصوت فشل: ${(e.message ?: "").take(100)}"
            TLog.line(this, "SIDE", "test-sound-failed", (e.message ?: "").take(140))
        }
    }

    private fun checkRelay() {
        statusDetail.text = "بيفحص الريلاي…"
        val url = Settings.relayUrl(this)
        val key = Settings.relayKey(this)
        Thread({
            val relay = Relay(url, key)
            val sb = StringBuilder()
            try {
                val h = relay.health()
                sb.append("الريلاي شغال: ${h.optString("name")} ${h.optString("version")}\n")
                TLog.line(this, "SIDE", "relay-health", h.toString().take(160))
                if (key.isEmpty()) {
                    sb.append("بس مفيش مفتاح — لزقه في الإعدادات")
                } else {
                    val calls = relay.list(0)
                    sb.append("المفتاح مقبول — ${calls.size} مكالمة على السيرفر")
                    TLog.line(this, "SIDE", "relay-auth-ok", "${calls.size} calls")
                }
            } catch (e: Exception) {
                sb.append("الفحص فشل: ${(e.message ?: "").take(160)}")
                TLog.line(this, "SIDE", "relay-check-failed", (e.message ?: "").take(160))
            }
            ui.post { statusDetail.text = sb.toString() }
        }, "toma-side-check").start()
    }

    private fun battery() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                statusDetail.text = "النظام أصلاً مش بيقفل التطبيق"
                return
            }
            val i = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            i.data = Uri.parse("package:$packageName")
            startActivity(i)
            TLog.line(this, "SIDE", "battery-ask", "")
        } catch (e: Exception) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e2: Exception) {
                statusDetail.text = "افتح إعدادات البطارية واختار «بدون قيود» للتطبيق"
            }
        }
    }

    /**
     * أول ما التطبيق يفتح: المايك الأول (هو اللي بيهم)، وبعده الإشعارات.
     * دي نوافذ أندرويد نفسها، مش شيت من عندنا، والسطر اللي تحتها بيقول ليه.
     */
    private fun askPermissionsOnLaunch() {
        if (!Perm.hasMic(this)) {
            statusDetail.text = "عشان تومة يسمعك في المكالمة، التطبيق محتاج المايك"
            Perm.requestMic(this)
            return
        }
        Perm.logMic(this)
        askNotifications()
    }

    private fun askNotifications() {
        Perm.logNotifications(this)
        if (Build.VERSION.SDK_INT >= 33 && !Perm.hasNotifications(this)) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), Perm.REQ_NOTIF)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            Perm.REQ_NOTIF -> Perm.log(this, "notifications", granted)
            Perm.REQ_MIC -> {
                Perm.log(this, "record_audio", granted)
                askNotifications()
            }
        }
    }

    private fun shareLog() {
        val body = StringBuilder()
        body.append("تومة جانبي — لوج\n")
        body.append("الجهاز: ${Build.MANUFACTURER} ${Build.MODEL} | API ${Build.VERSION.SDK_INT}\n")
        body.append("الريلاي: ${Settings.relayUrl(this)}\n\n")
        body.append(TLog.tail(this, 200))
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_SUBJECT, "تومة جانبي — لوج")
        i.putExtra(Intent.EXTRA_TEXT, body.toString())
        startActivity(Intent.createChooser(i, "ابعت اللوج"))
    }
}
