package com.pluxy.onde

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal class SignalMeter(context: Context, private val accent: Int) : FrameLayout(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var volume = 0f

    fun sample(active: Boolean, peak: Float) {
        val next = if (active) max(peak, volume * .78f) else 0f
        if (abs(next - volume) > .001f) {
            volume = next
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val x = width * .89f
        val y = height * .49f
        val radius = min(width * .34f, height * .78f)
        canvas.save()
        canvas.clipRect(width * .55f, 0f, width.toFloat(), height.toFloat())
        paint.style = Paint.Style.FILL
        paint.color = 0xff739a79.toInt()
        canvas.drawCircle(x, y, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = resources.displayMetrics.density
        for (ring in 6..28) {
            paint.color = if (ring % 4 == 0) 0xff537a61.toInt() else 0xff8fab8c.toInt()
            canvas.drawCircle(x, y, radius * ring / 29f, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = 0xff214d3b.toInt()
        canvas.drawCircle(x, y, radius * .39f, paint)
        paint.color = accent
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = radius * .035f
        for (bar in -3..3) {
            val half = radius * (.05f + (3 - abs(bar)) * .027f) * (1 + volume * 1.8f)
            val barX = x + bar * radius * .068f
            canvas.drawLine(barX, y - half, barX, y + half, paint)
        }
        canvas.restore()
    }
}