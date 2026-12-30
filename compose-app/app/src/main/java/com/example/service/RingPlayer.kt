package com.example.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.R
import com.example.data.SettingsStore
import com.example.data.TLog

object RingPlayer {
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null

    fun start(ctx: Context, loop: Boolean = true) {
        stop()
        val vol = (SettingsStore.volume(ctx) / 100f).coerceIn(0f, 1f)
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val silent = when (am?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT, AudioManager.RINGER_MODE_VIBRATE -> true
            else -> false
        }
        // نغمة الجهاز نفسها بدل النغمة المزعجة اللي كانت جوه التطبيق:
        // رنة الموبايل الافتراضية، ولو مفيش فجرس المنبه، ولو مفيش نرجع للنغمة القديمة.
        var source = "builtin"
        if (!silent) {
            val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val uri = defaultUri ?: alarmUri
            if (uri != null) {
                val ok = runCatching {
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        setDataSource(ctx, uri)
                        isLooping = loop
                        setVolume(vol, vol)
                        prepare()
                        start()
                    }
                    player = mp
                }.isSuccess
                if (ok) source = if (defaultUri != null) "default" else "alarm"
            }
            if (source == "builtin") {
                runCatching {
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        val afd = ctx.resources.openRawResourceFd(R.raw.tone)
                        setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                        afd.close()
                        isLooping = loop
                        setVolume(vol, vol)
                        prepare()
                        start()
                    }
                    player = mp
                }
            }
        }
        TLog.line(ctx, "RING", "source=$source", "silent=$silent")
        if (SettingsStore.vibrate(ctx) || silent) {
            runCatching {
                val vib = if (Build.VERSION.SDK_INT >= 31) {
                    val vm = ctx.getSystemService(VibratorManager::class.java)
                    vm?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                vibrator = vib
                val pattern = longArrayOf(0, 450, 350, 450, 1100)
                if (Build.VERSION.SDK_INT >= 26) {
                    vib?.vibrate(VibrationEffect.createWaveform(pattern, if (loop) 0 else -1))
                } else {
                    @Suppress("DEPRECATION")
                    vib?.vibrate(pattern, if (loop) 0 else -1)
                }
            }
        }
    }

    fun playTestTone(ctx: Context) {
        start(ctx, loop = false)
    }

    fun stop() {
        runCatching {
            player?.stop()
            player?.release()
        }
        player = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }
}
