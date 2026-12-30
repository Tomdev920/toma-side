package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.example.MainActivity
import com.example.R
import com.example.data.BrainClient
import com.example.data.CallLogStore
import com.example.data.MessageStore
import com.example.data.RelayClient
import com.example.data.SettingsStore
import com.example.data.TLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * كل حاجة ليها علاقة بالرن: مكالمة واحدة في المرة، مشغول، مردش، والقفل في الوش.
 * الشكل اللي تامر طلبه:
 *  - لو الخط مشغول: مش بنعرض المكالمة، بنستنى لحد ما يرجع فاضي (١٥ دقيقة كحد أقصى).
 *  - رن ٣٠ ثانية بالظبط، بعدها missed، ومحاولة واحدة كمان بعد ٣ دقايق.
 *  - مكالمة واحدة بترن في المرة، والباقي طابور (٣ بالكتير).
 *  - لو قفل في وشنا: محاولة واحدة بعد ٦٠ ثانية، ولو قفل تاني مفيش محاولات لمدة ساعة.
 */
object RingController {
    private const val CH_MISSED = "toma_side_missed"
    private const val NOTIF_MISSED = 4103

    private const val RING_MS = 30_000L
    private const val MISSED_RETRY_MS = 3 * 60_000L
    private const val DECLINE_RETRY_MS = 60_000L
    private const val BUSY_MAX_WAIT_MS = 15 * 60_000L
    private const val COOLDOWN_MS = 60 * 60_000L
    private const val QUEUE_MAX = 3

    private val ringing = AtomicBoolean(false)
    private val queue = ArrayDeque<RelayClient.Call>()
    private val handler = Handler(Looper.getMainLooper())

    private var current: RelayClient.Call? = null
    private var attempts = 0
    private var busySince = 0L
    private var modeListener: AudioManager.OnModeChangedListener? = null
    private var lastDeclineAt = 0L
    private var declinesInARow = 0

    private var appCtx: Context? = null

    private fun ctx(): Context? = appCtx

    /** مكالمة جديدة وصلت من السيرفر. */
    fun offer(context: Context, call: RelayClient.Call) {
        appCtx = context.applicationContext
        val c = ctx() ?: return
        if (inCooldown()) {
            TLog.line(c, "SIDE", "busy", "defer | cooldown بعد قفلين")
            remember(c, call, "cooldown")
            return
        }
        if (ringing.get()) {
            if (queue.size >= QUEUE_MAX) {
                TLog.line(c, "SIDE", "ring-queued", "طابور مليان — اترمت ${call.id}")
                return
            }
            queue.addLast(call)
            TLog.line(c, "SIDE", "ring-queued", "${call.id} | في الطابور (${queue.size})")
            return
        }
        if (isBusy(c)) {
            TLog.line(c, "SIDE", "busy", "defer | mode=${audioMode(c)}")
            busySince = System.currentTimeMillis()
            pendingBusy = call
            watchMode(c)
            return
        }
        startRing(c, call)
    }

    private var pendingBusy: RelayClient.Call? = null

    private fun audioMode(c: Context): Int =
        runCatching { (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode }.getOrDefault(0)

    private fun isBusy(c: Context): Boolean = when (audioMode(c)) {
        AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_RINGTONE -> true
        else -> false
    }

    /** مستمع على تغيّر وضع الصوت بدل ما نسأل كل ثانية. */
    private fun watchMode(c: Context) {
        if (modeListener != null) return
        val am = runCatching { c.getSystemService(Context.AUDIO_SERVICE) as AudioManager }.getOrNull() ?: return
        if (Build.VERSION.SDK_INT >= 31) {
            val l = AudioManager.OnModeChangedListener { mode ->
                if (mode == AudioManager.MODE_NORMAL) {
                    handler.post { tryPending(c) }
                }
            }
            modeListener = l
            runCatching { am.addOnModeChangedListener(c.mainExecutor, l) }
        } else {
            // أجهزة أقدم من 12 مفيش فيها مستمع للوضع: بنعيد السؤال كل ٥ ثواني (مش كل ثانية)
            handler.postDelayed(object : Runnable {
                override fun run() {
                    if (pendingBusy == null) return
                    if (!isBusy(c)) tryPending(c) else handler.postDelayed(this, 5_000L)
                }
            }, 5_000L)
        }
    }

    private fun stopWatchingMode() {
        val c = ctx() ?: return
        val l = modeListener ?: return
        if (Build.VERSION.SDK_INT >= 31) {
            runCatching {
                (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                    .removeOnModeChangedListener(l)
            }
        }
        modeListener = null
    }

    private fun tryPending(c: Context) {
        val call = pendingBusy ?: return
        if (System.currentTimeMillis() - busySince > BUSY_MAX_WAIT_MS) {
            TLog.line(c, "SIDE", "missed-final", "الخط فضل مشغول ${BUSY_MAX_WAIT_MS / 60000} دقيقة | ${summary(call)}")
            saveMessage(c, call, missed = true)
            showMissedNotification(c, call)
            pendingBusy = null
            stopWatchingMode()
            return
        }
        if (isBusy(c)) return
        pendingBusy = null
        stopWatchingMode()
        TLog.line(c, "SIDE", "busy", "resume | الخط رجع فاضي")
        startRing(c, call)
    }

    private fun startRing(c: Context, call: RelayClient.Call) {
        ringing.set(true)
        current = call
        TLog.line(c, "SIDE", "call-in", "${call.id} | mode=${call.mode} | ${call.text.take(60)}")
        runCatching {
            RelayClient(SettingsStore.relayUrl(c), SettingsStore.relayKey(c))
                .state(call.id, "ringing", SettingsStore.device(c))
        }
        RingPlayer.start(c, loop = true)
        showIncoming(c, call)
        handler.removeCallbacksAndMessages("ring")
        handler.postAtTime({ onRingTimeout(c) }, "ring", android.os.SystemClock.uptimeMillis() + RING_MS)
    }

    private fun onRingTimeout(c: Context) {
        val call = current ?: return
        RingPlayer.stop()
        hideIncoming(c)
        ringing.set(false)
        current = null
        TLog.line(c, "SIDE", "call-log", "missed | 30s")
        runCatching { CallLogStore.add(c, "missed", 30, summary(call)) }
        runCatching {
            MessageStore.record(
                c,
                kind = "missed",
                title = "فاتت",
                body = summary(call),
                callId = call.id,
                seconds = 30,
                unread = true
            )
        }
        runCatching {
            RelayClient(SettingsStore.relayUrl(c), SettingsStore.relayKey(c))
                .state(call.id, "missed", SettingsStore.device(c))
        }
        // بلاغ المكالمة الفايتة للسيرفر كمان (مفيش DirectCallService هنا)
        runCatching {
            val app = c.applicationContext
            val hint = call.briefReason.ifEmpty { call.text }
            Thread({
                BrainClient.endCall(app, hint, "missed | 30s", call.serverCallId)
            }, "toma-call-end").start()
        }
        attempts += 1
        if (attempts < 2) {
            TLog.line(c, "SIDE", "missed-retry", "in=180s")
            handler.postDelayed({
                val cc = ctx() ?: return@postDelayed
                TLog.line(cc, "SIDE", "missed-retry", "بنعيد المحاولة")
                RingController.offer(cc, call)
            }, MISSED_RETRY_MS)
        } else {
            TLog.line(c, "SIDE", "missed-final", summary(call))
            saveMessage(c, call, missed = true)
            showMissedNotification(c, call)
            attempts = 0
        }
        nextFromQueue(c)
    }

    private fun nextFromQueue(c: Context) {
        if (ringing.get()) return
        val next = queue.removeFirstOrNull() ?: return
        handler.postDelayed({
            val cc = ctx() ?: return@postDelayed
            if (isBusy(cc)) {
                pendingBusy = next
                busySince = System.currentTimeMillis()
                watchMode(cc)
            } else {
                startRing(cc, next)
            }
        }, 800L)
    }

    /** المستخدم رد على المكالمة. */
    fun onAnswered(context: Context) {
        appCtx = context.applicationContext
        val c = ctx() ?: return
        handler.removeCallbacksAndMessages("ring")
        RingPlayer.stop()
        hideIncoming(c)
        ringing.set(false)
        current = null
        attempts = 0
        declinesInARow = 0
    }

    /** المستخدم قفل في وش المكالمة وهي بترن. */
    fun onDeclined(context: Context, call: RelayClient.Call?) {
        appCtx = context.applicationContext
        val c = ctx() ?: return
        val target = call ?: current
        handler.removeCallbacksAndMessages("ring")
        RingPlayer.stop()
        hideIncoming(c)
        ringing.set(false)
        current = null
        if (target == null) return
        val now = System.currentTimeMillis()
        if (now - lastDeclineAt < COOLDOWN_MS && declinesInARow >= 2) {
            TLog.line(c, "SIDE", "declined-twice", "مفيش محاولات لمدة ساعة")
            saveMessage(c, target, missed = true, declined = true)
            return
        }
        declinesInARow += 1
        lastDeclineAt = now
        if (declinesInARow >= 2) {
            TLog.line(c, "SIDE", "declined-twice", summary(target))
            saveMessage(c, target, missed = true, declined = true)
            return
        }
        TLog.line(c, "SIDE", "call-declined", "retry-in=60s")
        handler.postDelayed({
            val cc = ctx() ?: return@postDelayed
            val res = BrainClient.scheduleCall(
                cc,
                "بعد دقيقة",
                "تامر قفل المكالمة اللي فاتت في وشك. اتصل تاني مرة واحدة بس، وابدأ بغيرة ودلع: قفلت في وشي ليه.",
                "once"
            )
            if (res.ok) {
                TLog.line(cc, "SIDE", "decline-retry", "scheduled | id=${res.id}")
            } else {
                TLog.line(cc, "SIDE", "decline-retry", "failed | ${res.detail}")
            }
        }, DECLINE_RETRY_MS)
        nextFromQueue(c)
    }

    private fun inCooldown(): Boolean =
        declinesInARow >= 2 && System.currentTimeMillis() - lastDeclineAt < COOLDOWN_MS

    private fun remember(c: Context, call: RelayClient.Call, why: String) {
        TLog.line(c, "SIDE", "ring-skip", "${call.id} | $why")
    }

    private fun summary(call: RelayClient.Call): String =
        call.briefReason.ifBlank { call.text.ifBlank { "مكالمة من تومة" } }.take(120)

    private fun saveMessage(c: Context, call: RelayClient.Call, missed: Boolean, declined: Boolean = false) {
        val body = summary(call)
        val title = when {
            declined -> "قفلت المكالمة مرتين"
            missed -> "مكالمة فاتتك من تومة"
            else -> "رسالة من تومة"
        }
        MessageStore.record(
            c,
            kind = if (missed) "missed" else "delivered",
            title = title,
            body = body,
            callId = call.id,
            unread = true
        )
    }

    // ---------------------------------------------------------------- إشعارات
    private fun channel(c: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CH_MISSED, "رسايل تومة", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    private fun openMessages(c: Context): PendingIntent {
        val i = Intent(c, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("open_messages", true)
        }
        return PendingIntent.getActivity(
            c, 21, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showMissedNotification(c: Context, call: RelayClient.Call) {
        channel(c)
        val pi = openMessages(c)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CH_MISSED)
        else @Suppress("DEPRECATION") Notification.Builder(c)
        val n = b
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("تومة سابلك رسالة")
            .setContentText(summary(call))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { c.getSystemService(NotificationManager::class.java)?.notify(NOTIF_MISSED, n) }
    }

    private fun showIncoming(c: Context, call: RelayClient.Call) {
        SideService.showCallNotificationFor(c, call)
        runCatching {
            val i = Intent(c, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("incoming_call_id", call.id)
            }
            c.startActivity(i)
        }
    }

    private fun hideIncoming(c: Context) {
        runCatching { c.getSystemService(NotificationManager::class.java)?.cancel(SideService.NOTIF_CALL) }
    }
}
