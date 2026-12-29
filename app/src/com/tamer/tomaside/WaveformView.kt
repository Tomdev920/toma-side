package com.tamer.tomaside

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * الموجة دي بتتحرك من الصوت الحقيقي: مستوى المايك/السماعة اللي الخدمة
 * بتحسبه، مش أنيميشن جاهز. لو الصوت واقف، الموجة بتسكن.
 */
class WaveformView(ctx: Context, attrs: AttributeSet?) : View(ctx, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF97316.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val levels = FloatArray(24)
    private var phase = 0f
    private val tick = object : Runnable {
        override fun run() {
            step()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(tick, 60)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    private fun step() {
        val live = if (DirectCallService.active) DirectCallService.level
        else if (LiveCallService.active) LiveCallService.level else 0
        val talking = if (DirectCallService.active) DirectCallService.talking
        else if (LiveCallService.active) LiveCallService.talking else false
        val target = if (talking) (live.coerceAtLeast(8) / 100f) else 0.04f
        System.arraycopy(levels, 1, levels, 0, levels.size - 1)
        levels[levels.size - 1] = target
        phase += 0.35f
        invalidate()
        postDelayed(tick, 60)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val mid = h / 2f
        val stepX = w / (levels.size - 1)
        path.reset()
        for (i in levels.indices) {
            val amp = (levels[i] * (h * 0.42f)) * (0.6f + 0.4f * abs(sin(phase + i * 0.5f)))
            val x = i * stepX
            val y = mid - amp
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        for (i in levels.indices.reversed()) {
            val amp = (levels[i] * (h * 0.42f)) * (0.6f + 0.4f * abs(sin(phase + i * 0.5f)))
            path.lineTo(i * stepX, mid + amp)
        }
        canvas.drawPath(path, paint)
    }
}
