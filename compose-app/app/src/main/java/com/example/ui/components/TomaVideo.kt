package com.example.ui.components

import android.content.Context
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView

/**
 * الشخصية كفيديو — mp4 + TextureView + MediaPlayer (طريقة Doyouni).
 *
 * ليه مش WebP متحرك: أندرويد بيفك كل فريم ويحتفظ بيه، والفيديو بيتفك فريم
 * فريم فالتكلفة ثابتة. الخلفية في الفيديو بلون الصفحة متظبّطة في الترميز.
 */
object TomaVideo {

    private data class Holder(val player: MediaPlayer, val surface: Surface, var resId: Int)

    private val holders = HashMap<TextureView, Holder>()

    fun attach(ctx: Context, view: TextureView, resId: Int) {
        if (view.isAvailable) start(ctx.applicationContext, view, resId)
        else view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) =
                start(ctx.applicationContext, view, resId)
            override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                release(view); return true
            }
            override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
        }
    }

    fun switchTo(view: TextureView, resId: Int) {
        val h = holders[view] ?: return
        if (h.resId == resId) return
        val ctx = view.context.applicationContext
        release(view)
        if (view.isAvailable) start(ctx, view, resId)
    }

    private fun start(ctx: Context, view: TextureView, resId: Int) {
        release(view)
        val st = view.surfaceTexture ?: return
        try {
            val surface = Surface(st)
            val mp = MediaPlayer()
            val afd = ctx.resources.openRawResourceFd(resId) ?: return
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            mp.setSurface(surface)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnPreparedListener { it.start() }
            mp.prepareAsync()
            holders[view] = Holder(mp, surface, resId)
        } catch (e: Exception) {
            android.util.Log.w("TomaVideo", "start failed: ${e.message}")
        }
    }

    fun release(view: TextureView) {
        holders.remove(view)?.let { h ->
            runCatching { h.player.setSurface(null) }
            runCatching { h.player.release() }
            runCatching { h.surface.release() }
        }
    }
}
