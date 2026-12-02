package com.pluxy.onde

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

internal class DeviceIcon(context: Context, private val kind: String, color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = 1.65f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    private val triangle = Path().apply { moveTo(9f, 6f); lineTo(18f, 12f); lineTo(9f, 18f); close() }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width.toFloat(), height.toFloat(), 24 * resources.displayMetrics.density)
        canvas.save()
        canvas.translate((width - size) / 2, (height - size) / 2)
        canvas.scale(size / 24, size / 24)
        when (kind) {
            "Ordinateur" -> {
                canvas.drawRoundRect(3f, 4f, 21f, 17f, 2f, 2f, paint)
                canvas.drawLine(12f, 17f, 12f, 21f, paint)
                canvas.drawLine(7.5f, 21f, 16.5f, 21f, paint)
            }
            "Téléphone", "Tablette" -> {
                val inset = if (kind == "Téléphone") 6.5f else 4f
                canvas.drawRoundRect(inset, 2.5f, 24 - inset, 21.5f, 2.3f, 2.3f, paint)
                canvas.drawLine(11f, 18.5f, 13f, 18.5f, paint)
            }
            "Favori" -> {
                canvas.drawCircle(12f, 12f, 10f, paint)
                canvas.drawPath(triangle, paint)
            }
            "Bluetooth" -> {
                canvas.drawLine(7f, 7f, 17f, 17f, paint)
                canvas.drawLine(17f, 17f, 12f, 21f, paint)
                canvas.drawLine(12f, 21f, 12f, 3f, paint)
                canvas.drawLine(12f, 3f, 17f, 7f, paint)
                canvas.drawLine(17f, 7f, 7f, 17f, paint)
            }
            "Cast" -> {
                canvas.drawLine(5f, 5f, 21f, 5f, paint)
                canvas.drawLine(21f, 5f, 21f, 19f, paint)
                canvas.drawLine(21f, 19f, 13f, 19f, paint)
                canvas.drawArc(-5f, 11f, 11f, 27f, 270f, 90f, false, paint)
                canvas.drawArc(-1f, 15f, 7f, 23f, 270f, 90f, false, paint)
                canvas.drawPoint(3f, 19f, paint)
            }
            else -> {
                canvas.drawArc(-1f, 5f, 25f, 30f, 226f, 88f, false, paint)
                canvas.drawArc(4f, 10f, 20f, 26f, 226f, 88f, false, paint)
                canvas.drawPoint(12f, 20f, paint)
            }
        }
        canvas.restore()
    }
}
