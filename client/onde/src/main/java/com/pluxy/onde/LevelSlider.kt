package com.pluxy.onde

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import androidx.appcompat.widget.AppCompatSeekBar

/** Keep Android's native range gestures, keyboard and accessibility behavior. */
internal class LevelSlider(context: Context, val tint: Int) : AppCompatSeekBar(context) {
    constructor(context: Context) : this(context, context.getColor(R.color.onde_accent))

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 6f * density
    }

    init {
        thumb = null
        progressDrawable = null
        background = null
        val inset = (11 * density).toInt()
        setPadding(inset, 0, inset, 0)
    }

    override fun onDraw(canvas: Canvas) {
        val x0 = paddingLeft.toFloat()
        val x1 = width - paddingRight.toFloat()
        val y = height / 2f
        val position = x0 + (x1 - x0) * progress / max.coerceAtLeast(1)
        if (layoutDirection == LAYOUT_DIRECTION_RTL) canvas.scale(-1f, 1f, width / 2f, y)
        paint.color = 0xff3a4249.toInt()
        canvas.drawLine(x0, y, x1, y, paint)
        paint.color = tint
        canvas.drawLine(x0, y, position, y, paint)
        if (isPressed || isFocused) {
            paint.alpha = 48
            canvas.drawCircle(position, y, 14f * density, paint)
            paint.alpha = 255
        }
        paint.color = 0xff13191c.toInt()
        canvas.drawCircle(position, y, 10 * density, paint)
        paint.color = tint
        canvas.drawCircle(position, y, 8 * density, paint)
    }
}
