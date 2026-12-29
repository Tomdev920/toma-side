package com.tamer.tomaside

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView

/**
 * الشخصية كفيديو — نفس طريقة Doyouni: mp4 عادي + TextureView + MediaPlayer.
 *
 * ليه مش WebP متحرك: أندرويد بيفك كل فريم ويحتفظ بيه في الرام، و١١١ فريم
 * 320×320 RGBA = حوالي ٤٥ ميجا، وده اللي كان بيجمّد التطبيق. الفيديو
 * بيتفك فريم فريم، فالتكلفة ثابتة وصغيرة.
 *
 * الخلفية في الفيديو نفسه بلون الصفحة (#FFF6E9) متظبّطة في الترميز لحد ما
 * الفريم المفكوك يطلع (254,246,233) — فرق نقطة واحدة في الأحمر، مش باين.
 */
class CharacterVideo(ctx: Context, private val texture: TextureView, private val resId: Int) {

    private val app = ctx.applicationContext
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var wantPlay = true

    private val listener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = attach(st)
        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            detach()
            return true
        }
        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    }

    fun start() {
        wantPlay = true
        texture.surfaceTextureListener = listener
        if (texture.isAvailable && surface == null) attach(texture.surfaceTexture)
    }

    fun stop() {
        wantPlay = false
        detach()
    }

    private fun attach(st: SurfaceTexture?) {
        if (st == null || !wantPlay) return
        try {
            val s = Surface(st)
            surface = s
            val mp = MediaPlayer()
            val afd = app.resources.openRawResourceFd(resId) ?: return
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            mp.setSurface(s)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnPreparedListener { it.start() }
            mp.setOnErrorListener { _, what, extra ->
                TLog.line(app, "SIDE", "char-video-failed", "what=$what extra=$extra")
                true
            }
            mp.prepareAsync()
            player = mp
        } catch (e: Exception) {
            TLog.line(app, "SIDE", "char-video-failed", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun detach() {
        // لازم نفصل السطح قبل ما الـSurfaceTexture يتبهدل، زي ما Doyouni بتعمل
        try { player?.setSurface(null) } catch (e: Exception) {}
        try { player?.release() } catch (e: Exception) {}
        player = null
        try { surface?.release() } catch (e: Exception) {}
        surface = null
    }
}
