package com.example.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.example.MainActivity
import com.example.R
import com.example.data.CrashHandler
import com.example.data.RelayClient
import com.example.data.SettingsStore
import com.example.data.TLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SideServiceState(
    val running: Boolean = false,
    val lastPollAt: Long = 0L,
    val lastOkAt: Long = 0L,
    val pollCount: Int = 0,
    val lastError: String = "",
    val lastInfo: String = "",
    val pendingCall: RelayClient.Call? = null
)

class SideService : Service() {
    companion object {
        const val CH_ONGOING = "toma_side_ongoing"
        const val CH_CALL = "toma_side_call"
        const val NOTIF_ONGOING = 4101
        const val NOTIF_CALL = 4102
        const val ACTION_ACCEPT_CALL = "com.example.tomaside.ACCEPT_CALL"
        const val ACTION_DECLINE_CALL = "com.example.tomaside.DECLINE_CALL"

        private val _state = MutableStateFlow(SideServiceState())
        val state: StateFlow<SideServiceState> = _state.asStateFlow()

        fun start(ctx: Context) {
            val i = Intent(ctx, SideService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, SideService::class.java))
        }

        fun clearPendingCall() {
            _state.value = _state.value.copy(pendingCall = null)
        }

        /** نسخة ثابتة من إشعار المكالمة عشان RingController يستخدمها. */
        fun showCallNotificationFor(ctx: Context, call: RelayClient.Call) {
            val openIntent = Intent(ctx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("incoming_call_id", call.id)
            }
            val acceptIntent = Intent(ctx, MainActivity::class.java).apply {
                action = ACTION_ACCEPT_CALL
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("incoming_call_id", call.id)
            }
            val declineIntent = Intent(ctx, MainActivity::class.java).apply {
                action = ACTION_DECLINE_CALL
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("incoming_call_id", call.id)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val openPi = PendingIntent.getActivity(ctx, 10, openIntent, flags)
            val acceptPi = PendingIntent.getActivity(ctx, 11, acceptIntent, flags)
            val declinePi = PendingIntent.getActivity(ctx, 12, declineIntent, flags)
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH_CALL)
            else @Suppress("DEPRECATION") Notification.Builder(ctx)
            val notif = b
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("تومة بيتصل بيك")
                .setContentText(call.briefReason.ifBlank { call.text.ifBlank { "خلصت المهمة، تعالى شوف" } })
                .setContentIntent(openPi)
                .setFullScreenIntent(openPi, true)
                .setCategory(Notification.CATEGORY_CALL)
                .setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, ctx.getString(R.string.call_accept), acceptPi).build())
                .addAction(Notification.Action.Builder(null, ctx.getString(R.string.call_decline), declinePi).build())
                .build()
            runCatching {
                ctx.getSystemService(NotificationManager::class.java)?.notify(NOTIF_CALL, notif)
            }
        }

        fun clearCallNotification(ctx: Context) {
            runCatching {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm?.cancel(NOTIF_CALL)
            }
        }
    }

    @Volatile
    private var alive = false
    @Volatile
    private var networkOnline = true
    private var worker: Thread? = null
    private var lastSeen = 0L
    private val rung = LinkedHashSet<String>()
    private var okLogged = false
    private var lastBeat = 0L
    private var consecutiveErrors = 0
    private var restartStreak = 0
    private var lastHeartbeat = 0L
    private var heartbeatPolls = 0
    private var pausedLogged = false
    private var offlineLogged = false
    private var noKeyLogged = false
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        CrashHandler.install(this)
        SettingsStore.load(this)
        TLog.line(this, "SIDE", "service-create", appVersion())
        makeChannels()
        val notif = ongoingNotification(getString(R.string.status_armed))
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ONGOING, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ONGOING, notif)
        }
        lastSeen = System.currentTimeMillis()
        SettingsStore.set(this, "last_seen", lastSeen.toString())
        scheduleWatchdog()
        registerNetCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val thread = worker
        val dead = thread == null || !thread.isAlive
        if (!alive || dead) {
            // لو الثريد مات لأي سبب، بنقوم واحد جديد — الفحص مايقفش
            if (alive && dead) TLog.line(this, "SIDE", "poll-restart", "الثريد مات — بعمل واحد جديد")
            alive = true
            _state.value = _state.value.copy(running = true, lastError = "")
            worker = Thread({ loop() }, "toma-side-poll").apply { start() }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        alive = false
        worker?.interrupt()
        worker = null
        unregisterNetCallback()
        _state.value = _state.value.copy(running = false)
        TLog.line(this, "SIDE", "service-destroy", "")
        super.onDestroy()
    }

    // 1s, 2s, 4s, 8s, 16s ثم 30s كحد أقصى
    private fun restartBackoff(streak: Int): Long =
        (1L shl (streak - 1).coerceIn(0, 4)).coerceAtMost(30_000L)

    // أول تلات مرات سطر لكل واحدة، وبعدها سطر ملخّص كل 10 مرات — اللوج يفضل مقروء
    private fun logRestart(streak: Int, delayMs: Long) {
        val secs = delayMs / 1000
        if (streak <= 3) {
            TLog.line(this, "SIDE", "poll-restart", "الفحص اتقطع — إعادة بعد $secs ث (مرة $streak)")
        } else if (streak % 10 == 0) {
            TLog.line(this, "SIDE", "poll-restart-summary", "$streak مرة قطع على التوالي — آخر إعادة بعد $secs ث")
        }
    }

    private fun loop() {
        TLog.line(this, "SIDE", "poll-loop-start", "alive=$alive")
        while (alive) {
            var sleepMs = 30_000L
            try {
                sleepMs = onePass()
            } catch (t: Throwable) {
                // أي حاجة تحصل — حتى خطأ مش متوقع — اللوب مايقفش أبدًا
                val msg = (t.message ?: t.javaClass.simpleName).take(140)
                TLog.line(this, "SIDE", "poll-error", "fatal | $msg")
                sleepMs = 30_000L
            }
            if (!alive) break
            try {
                Thread.sleep(sleepMs.coerceAtLeast(300L))
            } catch (e: InterruptedException) {
                if (!alive) break
                Thread.interrupted()
            }
        }
        TLog.line(this, "SIDE", "poll-stop", "اللوب خرج | alive=$alive")
    }

    /** لفة واحدة: بترجع عدد المللي ثانية قبل اللفة اللي بعدها. مش بترمي حاجة لبره. */
    private fun onePass(): Long {
        heartbeat()
        if (!SettingsStore.armed(this)) {
            if (!pausedLogged) {
                pausedLogged = true
                TLog.line(this, "SIDE", "poll-paused", "armed=false")
            }
            return 10_000L
        }
        pausedLogged = false
        if (!networkOnline) {
            if (!offlineLogged) {
                offlineLogged = true
                TLog.line(this, "SIDE", "poll-offline", "مفيش شبكة — بستنى ترجع")
            }
            return 10_000L
        }
        offlineLogged = false
        val base = (SettingsStore.pollSeconds(this) * 1000L).coerceAtLeast(1000L)
        try {
            pollOnce()
            consecutiveErrors = 0
            if (restartStreak > 0) {
                TLog.line(this, "SIDE", "poll-recovered", "رجع يفحص بعد $restartStreak مرة قطع")
                restartStreak = 0
            }
            return base
        } catch (e: InterruptedException) {
            if (!alive) return 30_000L
            restartStreak += 1
            val wait = restartBackoff(restartStreak)
            logRestart(restartStreak, wait)
            return wait
        } catch (e: Exception) {
            val raw = (e.message ?: e.javaClass.simpleName)
            if (raw.contains("interrupted", true)) {
                // علم المقاطعة القديم بيفضل مرفوع، فبنشيله عشان المحاولة الجاية تبقى حقيقية
                Thread.interrupted()
                restartStreak += 1
                val wait = restartBackoff(restartStreak)
                logRestart(restartStreak, wait)
                return wait
            }
            restartStreak = 0
            consecutiveErrors += 1
            val msg = raw.take(140)
            _state.value = _state.value.copy(lastError = msg)
            // ٢ ثانية، ٥ ثانية، ١٥ ثانية، وبعدها كل ٣٠ ثانية — من غير ما اللوب يبطّل
            val wait = when (consecutiveErrors) {
                1 -> 2_000L
                2 -> 5_000L
                3 -> 15_000L
                else -> 30_000L
            }
            TLog.line(this, "SIDE", "poll-error", "try=$consecutiveErrors | $msg | next=${wait / 1000}s")
            return wait
        }
    }

    /** سطر كل دقيقة يوري إن الفحص عايش، حتى لو مفيش مكالمات جديدة. */
    private fun heartbeat() {
        val now = System.currentTimeMillis()
        if (now - lastHeartbeat < 60_000L) return
        lastHeartbeat = now
        val armed = SettingsStore.armed(this)
        TLog.line(
            this, "SIDE", "poll-heartbeat",
            "polls=$heartbeatPolls | armed=$armed | net=$networkOnline | err=$consecutiveErrors"
        )
    }

    private fun pollOnce() {
        val relayKey = SettingsStore.relayKey(this)
        if (relayKey.isEmpty()) {
            if (!noKeyLogged) {
                noKeyLogged = true
                TLog.line(this, "SIDE", "poll-nokey", "مفيش مفتاح ريلاي — الفحص مستني مفتاح")
            }
            _state.value = _state.value.copy(
                lastError = "مفيش مفتاح للريلاي",
                lastInfo = "أضف مفتاح الريلاي من الإعدادات"
            )
            return
        }
        noKeyLogged = false
        heartbeatPolls += 1
        val relay = RelayClient(SettingsStore.relayUrl(this), relayKey)
        val calls = relay.list(lastSeen, SettingsStore.target(this))
        val now = System.currentTimeMillis()
        val count = _state.value.pollCount + 1
        if (!okLogged) {
            okLogged = true
            lastBeat = now
            TLog.line(this, "SIDE", "poll-ok", "HTTP 200 | ${calls.size} مكالمة جديدة")
        } else if (now - lastBeat >= 60_000L) {
            lastBeat = now
            TLog.line(this, "SIDE", "poll-ok",
                "HTTP 200 | نبضة | $count فحص · كل ${SettingsStore.pollSeconds(this)} ث")
        }
        val timeText = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(now))
        _state.value = _state.value.copy(
            running = true,
            lastPollAt = now,
            lastOkAt = now,
            pollCount = count,
            lastError = "",
            lastInfo = "آخر فحص $timeText — ${calls.size} مكالمة جديدة"
        )
        for (c in calls) {
            if (c.ts > lastSeen) {
                lastSeen = c.ts
                SettingsStore.set(this, "last_seen", lastSeen.toString())
            }
        }
        val fresh = calls.filter { it.id.isNotEmpty() && !isRung(it.id) }
        if (fresh.isEmpty()) return
        val newest = fresh.last()
        for (old in fresh.dropLast(1)) {
            markRung(old.id)
            runCatching { relay.state(old.id, "declined", "burst-skip") }
        }
        ringFor(relay, newest)
    }

    private fun isRung(id: String): Boolean = synchronized(rung) { rung.contains(id) }

    private fun markRung(id: String) = synchronized(rung) {
        rung.add(id)
        if (rung.size > 64) {
            val it = rung.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            }
        }
    }

    private fun ringFor(relay: RelayClient, call: RelayClient.Call) {
        // Briefly acquire a short 30s wake lock only while ringing a real incoming call
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TomaSide::Ring")?.acquire(30_000L)
        }
        markRung(call.id)
        _state.value = _state.value.copy(pendingCall = call)
        // كل منطق الرن (مشغول، مردش، مكالمة واحدة في المرة، القفل في الوش) في RingController
        RingController.offer(this, call)
    }

    private fun makeChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CH_ONGOING, "استقبال تومة", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_CALL, "مكالمات تومة الواردة", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(true)
            }
        )
    }

    private fun ongoingNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_ONGOING)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return b
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun showCallNotification(call: RelayClient.Call) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("incoming_call_id", call.id)
        }
        val acceptIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_ACCEPT_CALL
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("incoming_call_id", call.id)
        }
        val declineIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_DECLINE_CALL
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("incoming_call_id", call.id)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPi = PendingIntent.getActivity(this, 10, openIntent, flags)
        val acceptPi = PendingIntent.getActivity(this, 11, acceptIntent, flags)
        val declinePi = PendingIntent.getActivity(this, 12, declineIntent, flags)

        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_CALL)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        val notif = b
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("تومة بيتصل بيك")
            .setContentText(call.briefReason.ifBlank { call.text.ifBlank { "خلصت المهمة، تعالى شوف" } })
            .setContentIntent(openPi)
            .setFullScreenIntent(openPi, true)
            .setCategory(Notification.CATEGORY_CALL)
            .setAutoCancel(true)
            .addAction(
                Notification.Action.Builder(
                    null,
                    getString(R.string.call_accept),
                    acceptPi
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    null,
                    getString(R.string.call_decline),
                    declinePi
                ).build()
            )
            .build()
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIF_CALL, notif)
        }
    }

    private fun registerNetCallback() {
        runCatching {
            val cm = getSystemService(ConnectivityManager::class.java) ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    networkOnline = true
                    consecutiveErrors = 0
                    worker?.interrupt()
                }

                override fun onLost(network: Network) {
                    networkOnline = false
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            netCallback = cb
        }
    }

    private fun unregisterNetCallback() {
        runCatching {
            val cb = netCallback ?: return
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
        }
        netCallback = null
    }

    private fun scheduleWatchdog() {
        runCatching {
            val am = getSystemService(AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(
                this,
                77,
                Intent(this, WatchdogReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 15 * 60 * 1000L,
                15 * 60 * 1000L,
                pi
            )
        }
    }

    private fun appVersion(): String = try {
        val pi = packageManager.getPackageInfo(packageName, 0)
        "v" + pi.versionName + " (" +
            (if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()) + ")"
    } catch (e: Exception) {
        "v?"
    }
}
