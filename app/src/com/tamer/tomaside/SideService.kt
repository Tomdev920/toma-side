package com.tamer.tomaside

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * السامع: خدمة في المقدمة بتسأل الريلاي كل شوية. لو في مكالمة جديدة بترن
 * وتفتح شاشة الرد، ولما يرد بيتم التحويل لشاشة المكالمة اللي بتنزّل الصوت
 * كامل وتشغّله.
 *
 * مفيش سوكيت بيفضل مفتوح: كل لفة طلب HTTPS لوحده، فلو الشبكة قطعت أو الموبايل
 * دخل نوم، اللفة اللي بعدها بترجع الشغل عادي من غير أي إعادة توصيل.
 */
private fun versionOf(ctx: android.content.Context): String = try {
    val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    "v" + pi.versionName + " (" +
        (if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()) + ")"
} catch (e: Exception) {
    "v?"
}

class SideService : Service() {

    companion object {
        const val CH_ONGOING = "toma_side_ongoing"
        const val CH_CALL = "toma_side_call"
        const val NOTIF_ONGOING = 4101
        const val NOTIF_CALL = 4102

        const val EXTRA_ID = "call_id"
        const val EXTRA_TEXT = "call_text"
        const val EXTRA_VOICE = "call_voice"
        const val EXTRA_DUR = "call_dur"
        const val EXTRA_SIZE = "call_size"
        const val EXTRA_SHA = "call_sha"
        const val EXTRA_CALLER = "call_caller"
        const val EXTRA_MODE = "call_mode"
        const val EXTRA_BRIEF = "call_brief"
        const val EXTRA_BRIEF_OPENING = "call_brief_opening"
        const val EXTRA_BRIEF_CONTEXT = "call_brief_context"
        const val EXTRA_BRIEF_CALLER = "call_brief_caller"

        @Volatile var running = false
        @Volatile var lastPollAt = 0L
        @Volatile var lastError = ""
        @Volatile var lastInfo = ""
        @Volatile var lastCallText = ""
        @Volatile var lastCallAt = 0L
        @Volatile var lastOkAt = 0L
        @Volatile var pollCount = 0
        @Volatile var rewindTo = 0L

        /** رجّع آخر وقت لورا — عشان مكالمة التجربة تلتقطها اللفة الجاية. */
        fun rewindLastSeen(ms: Long) {
            rewindTo = ms
        }

        fun start(ctx: Context) {
            val i = Intent(ctx, SideService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, SideService::class.java))
        }
    }

    @Volatile private var alive = false
    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastSeen = 0L
    @Volatile private var wakeNow = false
    private val rung = LinkedHashSet<String>()
    @Volatile private var okLogged = false
    @Volatile private var lastBeat = 0L
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        Crash.install(this)
        // إعادة استخدام الاتصال: HttpURLConnection بيرجع السوكيت للمخزن لما
        // الرد يتقري كامل (وده اللي بيحصل عندنا)، فمفيش مصافحة TLS كل فحص.
        System.setProperty("http.keepAlive", "true")
        System.setProperty("http.maxConnections", "8")
        TLog.line(this, "SIDE", "service-create", versionOf(this))
        makeChannels()
        startForeground(NOTIF_ONGOING, ongoingNotification(getString(R.string.status_armed)))
        acquireWakeLock()
        // من أول تشغيل بنتجاهل كل اللي قبل كده — مفيش مكالمات قديمة بترن.
        lastSeen = System.currentTimeMillis()
        Settings.set(this, "last_seen", lastSeen.toString())
        lastSeen = Settings.get(this, "last_seen", lastSeen.toString()).toLongOrNull() ?: lastSeen
        scheduleWatchdog()
        registerNetCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!alive) {
            alive = true
            running = true
            worker = Thread({ loop() }, "toma-side-poll").also { it.isDaemon = true; it.start() }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        alive = false
        running = false
        Ring.stop()
        worker?.interrupt()
        worker = null
        releaseWakeLock()
        try {
            netCallback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        } catch (e: Exception) {
            // الخدمة بتقفل — مفيش داعي نعمل حاجة
        }
        netCallback = null
        TLog.line(this, "SIDE", "service-stop", "")
        super.onDestroy()
    }

    // ------------------------------------------------------------- اللوب
    // 1s, 2s, 4s, 8s, 16s وبعدها 30s كحد أقصى — مش إعادة فورية أبدًا
    private fun restartBackoff(streak: Int): Long =
        (1L shl (streak - 1).coerceIn(0, 4)).coerceAtMost(30_000L)

    // أول تلات مرات سطر لكل واحدة، وبعدها سطر ملخّص كل 10 مرات
    private fun logRestart(streak: Int, delayMs: Long) {
        val secs = delayMs / 1000
        if (streak <= 3) {
            TLog.line(this, "SIDE", "poll-restart", "الفحص اتقطع — إعادة بعد $secs ث (مرة $streak)")
        } else if (streak % 10 == 0) {
            TLog.line(this, "SIDE", "poll-restart-summary", "$streak مرة قطع على التوالي — آخر إعادة بعد $secs ث")
        }
    }

    private fun loop() {
        var backoff = 0
        var restartStreak = 0
        while (alive) {
            val started = System.currentTimeMillis()
            var restartWait = 0L
            try {
                pollOnce()
                backoff = 0
                if (restartStreak > 0) {
                    TLog.line(this, "SIDE", "poll-recovered", "رجع يفحص بعد $restartStreak مرة قطع")
                    restartStreak = 0
                }
            } catch (e: InterruptedException) {
                if (!alive) {
                    TLog.line(this, "SIDE", "poll-cancelled", "الخدمة بتقفل")
                    return
                }
                // الثريد اتقطع والخدمة لسه شغالة: مش معقول نعيد فورًا ولا نرجع
                // ونستنى النظام يعيد تشغيل الخدمة — كده اللوب يلف من غير ما يفحص.
                Thread.interrupted()
                restartStreak += 1
                restartWait = restartBackoff(restartStreak)
                logRestart(restartStreak, restartWait)
            } catch (e: java.io.InterruptedIOException) {
                if (!alive) {
                    TLog.line(this, "SIDE", "poll-cancelled", "الخدمة بتقفل")
                    return
                }
                // علم المقاطعة القديم بيفضل مرفوع على الثريد، فأي فحص بعده
                // بيرمي على طول. بنشيله عشان المحاولة الجاية تبقى حقيقية.
                Thread.interrupted()
                restartStreak += 1
                restartWait = restartBackoff(restartStreak)
                logRestart(restartStreak, restartWait)
            } catch (e: Exception) {
                if (!alive) {
                    TLog.line(this, "SIDE", "poll-cancelled", "الخدمة بتقفل")
                    return
                }
                lastError = e.message ?: e.javaClass.simpleName
                TLog.line(this, "SIDE", "poll-failed", lastError.take(160))
                restartStreak = 0
                backoff = (backoff + 1).coerceAtMost(4)
            }
            val base = Settings.pollSeconds(this) * 1000L
            val wait = when {
                restartWait > 0L -> restartWait
                backoff == 0 -> base
                else -> (base * (1 + backoff)).coerceAtMost(15000L)
            }
            val spent = System.currentTimeMillis() - started
            val sleep = (wait - spent).coerceAtLeast(300L)
            // نوم على دفعات: تغيّر الشبكة بيصحّي اللفة على طول بدل ما نستنى الدورة.
            var left = sleep
            while (left > 0 && alive) {
                if (wakeNow) {
                    wakeNow = false
                    break
                }
                val slice = if (left > 250L) 250L else left
                try {
                    Thread.sleep(slice)
                } catch (e: InterruptedException) {
                    return
                }
                left -= slice
            }
        }
    }

    private fun pollOnce() {
        if (rewindTo > 0L) {
            if (rewindTo < lastSeen) lastSeen = rewindTo
            rewindTo = 0L
            TLog.line(this, "SIDE", "last-seen-rewind", lastSeen.toString())
        }
        val relay = Relay(Settings.relayUrl(this), Settings.relayKey(this))
        if (Settings.relayKey(this).isEmpty()) {
            lastError = "مفيش مفتاح للريلاي"
            return
        }
        val calls = relay.list(lastSeen, Settings.get(this, "target", "tamermohamed"))
        val now = System.currentTimeMillis()
        lastPollAt = now
        lastOkAt = now
        lastError = ""
        pollCount += 1
        // أول سؤال ناجح، وبعدها نبضة كل ٣٠ ثانية — عشان نفرّق «شغال» من «قايم وميّت».
        if (!okLogged) {
            okLogged = true
            lastBeat = now
            TLog.line(this, "SIDE", "poll-ok", "HTTP 200 | ${calls.size} مكالمة جديدة")
        } else if (now - lastBeat >= 30000L) {
            lastBeat = now
            // pollCount عدد الفحوص مش عدد أسئلة: بنقول الحقيقة بالنص
            TLog.line(this, "SIDE", "poll-ok",
                "HTTP 200 | نبضة | ${pollCount} فحص · كل ${Settings.pollSeconds(this)} ث")
        }
        lastInfo = "آخر سؤال ${stampNow()} — ${calls.size} مكالمة جديدة"
        for (call in calls) {
            if (call.ts > lastSeen) {
                lastSeen = call.ts
                Settings.set(this, "last_seen", lastSeen.toString())
            }
        }
        // مكالمة واحدة بترن مرة واحدة، ولو وصلت دفعة مرة واحدة بترن أحدثهم بس.
        val fresh = calls.filter { it.id.isNotEmpty() && !isRung(it.id) }
        if (fresh.isEmpty()) return
        val newest = fresh.last()
        for (old in fresh.dropLast(1)) {
            markRung(old.id)
            TLog.line(this, "SIDE", "call-skip", "${old.id} | burst | ring=${newest.id}")
            try {
                relay.state(old.id, "declined", "burst-skip")
            } catch (e: Exception) {
                TLog.line(this, "SIDE", "ack-burst-failed", (e.message ?: e.javaClass.simpleName).take(120))
            }
        }
        ringFor(relay, newest)
    }

    private fun isRung(id: String): Boolean = synchronized(rung) { rung.contains(id) }

    private fun markRung(id: String) = synchronized(rung) {
        rung.add(id)
        if (rung.size > 64) {
            val it = rung.iterator()
            if (it.hasNext()) { it.next(); it.remove() }
        }
    }

    private fun ringFor(relay: Relay, call: Relay.Call) {
        if (isRung(call.id)) {
            TLog.line(this, "SIDE", "call-duplicate", call.id)
            return
        }
        markRung(call.id)
        lastCallText = call.text
        lastCallAt = call.ts
        TLog.line(this, "SIDE", "call-in", "${call.id} | ${call.size} بايت | ${call.text.take(60)}")
        try {
            relay.state(call.id, "ringing", Settings.get(this, "device", ""))
        } catch (e: Exception) {
            TLog.line(this, "SIDE", "ack-ringing-failed", (e.message ?: "").take(120))
        }
        Ring.start(this)
        showCallNotification(call)
        try {
            val i = Intent(this, IncomingCallActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            i.putExtra(EXTRA_ID, call.id)
            i.putExtra(EXTRA_TEXT, call.text)
            i.putExtra(EXTRA_VOICE, call.voice)
            i.putExtra(EXTRA_DUR, call.dur)
            i.putExtra(EXTRA_SIZE, call.size)
            i.putExtra(EXTRA_SHA, call.sha)
            i.putExtra(EXTRA_CALLER, call.caller)
            i.putExtra(EXTRA_MODE, call.mode)
            i.putExtra(EXTRA_BRIEF, call.briefReason)
            i.putExtra(EXTRA_BRIEF_OPENING, call.briefOpening)
            i.putExtra(EXTRA_BRIEF_CONTEXT, call.briefContext)
            i.putExtra(EXTRA_BRIEF_CALLER, call.briefCaller)
            startActivity(i)
        } catch (e: Exception) {
            TLog.line(this, "SIDE", "call-screen-blocked", (e.message ?: "").take(120))
        }
    }

    // ------------------------------------------------------------- إشعارات
    private fun makeChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_ONGOING, "استقبال مكالمات تومة", NotificationManager.IMPORTANCE_LOW)
        )
        val call = NotificationChannel(CH_CALL, "مكالمة تومة", NotificationManager.IMPORTANCE_HIGH)
        call.description = "بيرن ويظهر على الشاشة لما تومة يتصل"
        call.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        call.setSound(null, null)
        call.enableVibration(false)
        nm.createNotificationChannel(call)
    }

    private fun builder(channel: String): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
        else Notification.Builder(this)

    private fun ongoingNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return builder(CH_ONGOING)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun showCallNotification(call: Relay.Call) {
        Perm.logNotifications(this)
        val i = Intent(this, IncomingCallActivity::class.java)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        i.putExtra(EXTRA_ID, call.id)
        i.putExtra(EXTRA_TEXT, call.text)
        i.putExtra(EXTRA_VOICE, call.voice)
        i.putExtra(EXTRA_DUR, call.dur)
        i.putExtra(EXTRA_SIZE, call.size)
        i.putExtra(EXTRA_SHA, call.sha)
        i.putExtra(EXTRA_CALLER, call.caller)
        i.putExtra(EXTRA_MODE, call.mode)
        i.putExtra(EXTRA_BRIEF, call.briefReason)
        i.putExtra(EXTRA_BRIEF_OPENING, call.briefOpening)
        i.putExtra(EXTRA_BRIEF_CONTEXT, call.briefContext)
        i.putExtra(EXTRA_BRIEF_CALLER, call.briefCaller)
        val full = PendingIntent.getActivity(
            this, 1, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = builder(CH_CALL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("${call.caller} بيتصل")
            .setContentText(call.text.take(80))
            .setCategory(Notification.CATEGORY_CALL)
            .setPriority(Notification.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_CALL, n)
    }

    fun clearCallNotification() {
        getSystemService(NotificationManager::class.java).cancel(NOTIF_CALL)
    }

    // ------------------------------------------------------------- حاجات النظام
    /**
     * بيغيّر الراوتر أو يفتح الهوت سبوت؟ بنصحي اللفة على طول، عشان الرنة
     * ماتتأخرش لدورة كاملة والشبكة القديمة ميتة.
     */
    private fun registerNetCallback() {
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    wakeNow = true
                    TLog.line(this@SideService, "SIDE", "net-available", network.toString().take(60))
                }

                override fun onLost(network: android.net.Network) {
                    wakeNow = true
                    TLog.line(this@SideService, "SIDE", "net-lost", network.toString().take(60))
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            netCallback = cb
        } catch (e: Exception) {
            TLog.line(this, "SIDE", "net-callback-failed", (e.message ?: "").take(100))
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "toma-side:poll")
        wakeLock?.setReferenceCounted(false)
        runCatching { wakeLock?.acquire(12 * 60 * 60 * 1000L) }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    /** كل ربع ساعة منبه بيصحّي الخدمة لو النظام قتلها. */
    private fun scheduleWatchdog() {
        try {
            val am = getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(
                this, 7, Intent(this, WatchdogReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 15 * 60 * 1000L,
                15 * 60 * 1000L, pi
            )
        } catch (e: Exception) {
            TLog.line(this, "SIDE", "watchdog-failed", (e.message ?: "").take(120))
        }
    }

    private fun stampNow(): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
}

/** الرنة والاهتزاز — نغمة النظام بتتكرر لحد ما يرد أو يرفض. */
object Ring {
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null

    fun start(ctx: Context) {
        stop()
        try {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val p = MediaPlayer()
            p.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            p.setDataSource(ctx, uri)
            p.isLooping = true
            p.prepare()
            p.start()
            player = p
        } catch (e: Exception) {
            TLog.line(ctx, "SIDE", "ring-sound-failed", (e.message ?: "").take(120))
        }
        try {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            val pattern = longArrayOf(0, 700, 600)
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, 0)
            }
            vibrator = v
        } catch (e: Exception) {
            TLog.line(ctx, "SIDE", "ring-vibrate-failed", (e.message ?: "").take(120))
        }
    }

    fun stop() {
        runCatching { player?.stop(); player?.release() }
        player = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

}
