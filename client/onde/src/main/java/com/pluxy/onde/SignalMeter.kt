package com.pluxy.onde

import android.content.Context
import android.graphics.Canvas
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import kotlin.math.sqrt

/** Draw the most recent audio peaks over the artwork while the direct is running. */
internal class SignalMeter(context: Context) : FrameLayout(context) {
    private val peaks = FloatArray(19)
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2f * density
        color = context.getColor(R.color.onde_accent)
    }
    private val landscape = BitmapFactory.decodeResource(resources, R.drawable.lake)
    private val placement = RectF()
    private val shade = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
        if (resources.configuration.fontScale >= 1.5f)
            intArrayOf(0xac041314.toInt(), 0x95041314.toInt(), 0x45041314)
        else intArrayOf(0x9e041314.toInt(), 0x38041314, 0x00041314))
    private var listening = false

    init {
        setWillNotDraw(false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val scale = maxOf(w.toFloat() / landscape.width, h.toFloat() / landscape.height)
        val left = (w - landscape.width * scale) * .68f
        val top = (h - landscape.height * scale) / 2f
        placement.set(left, top, left + landscape.width * scale, top + landscape.height * scale)
        shade.setBounds(0, 0, w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawBitmap(landscape, null, placement, null)
        shade.draw(canvas)
    }

    fun sample(active: Boolean, peak: Float) {
        if (!active && !listening) return
        listening = active
        if (active) {
            peaks.copyInto(peaks, 0, 1)
            peaks[peaks.lastIndex] = sqrt(peak.coerceIn(0f, 1f))
        } else peaks.fill(0f)
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!listening || width < 285 * density) return
        val center = 32 * density
        for (index in peaks.indices) {
            val x = width - (21 + (peaks.lastIndex - index) * 4) * density
            val h = (.7f + peaks[index] * 11) * density
            canvas.drawLine(x, center - h, x, center + h, paint)
        }
    }
}
