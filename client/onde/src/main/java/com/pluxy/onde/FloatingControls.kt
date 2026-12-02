package com.pluxy.onde

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView

internal class FloatingControls(
    private val context: Context,
    private val onVolume: (Int) -> Unit,
    private val onStop: () -> Unit,
) : AutoCloseable {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    data class Output(
        val id: String, val name: String, val tint: Int, val percent: Int,
        val available: Boolean = true, val change: (Int) -> Unit,
    )

    private data class VolumeRow(val label: TextView, val bar: SeekBar)
    private var outputList: LinearLayout? = null
    private var outputs = emptyMap<String, Output>()
    private var displayed = emptyList<Pair<String, String>>()
    private val rows = linkedMapOf<String, VolumeRow>()
    private val mint = 0xffb6f2cf.toInt()
    private val options = context.getSharedPreferences("onde_options", Context.MODE_PRIVATE)
    private var anchor: Point? = if (options.contains(POSITION_X) && options.contains(POSITION_Y))
        Point(options.getInt(POSITION_X, 0), options.getInt(POSITION_Y, 0)) else null

    private fun bubblePosition(): Point {
        val screen = screenSize()
        return anchor ?: Point(screen.x - dp(72), screen.y / 2)
    }

    private fun savePosition() {
        val point = anchor ?: return
        options.edit().putInt(POSITION_X, point.x).putInt(POSITION_Y, point.y).apply()
    }

    fun update(percent: Int, sources: () -> List<Output>) {
        if (!enabled(context) || !Settings.canDrawOverlays(context)) {
            close()
            return
        }
        if (root == null) attach()
        val list = outputList ?: return
        val available = listOf(Output("general", "Volume général", mint, percent, change = onVolume)) + sources()
        outputs = available.associateBy { it.id }
        val keys = available.map { it.id to it.name }
        if (keys != displayed) {
            displayed = keys
            list.removeAllViews()
            rows.clear()
            for (output in available) rows[output.id] = addVolumeRow(list, output)
        }
        for (output in available) {
            val row = rows.getValue(output.id)
            row.bar.isEnabled = output.available
            if (!row.bar.isPressed) {
                row.bar.progress = output.percent
                row.label.text = "${output.name} · ${output.percent} %"
            }
        }
    }

    private fun addVolumeRow(list: LinearLayout, output: Output): VolumeRow {
        val label = TextView(context).apply {
            setTextColor(output.tint)
            setPadding(dp(12), dp(10), dp(12), 0)
        }
        val bar = SeekBar(context).apply {
            max = 100
            keyProgressIncrement = 5
            progressTintList = ColorStateList.valueOf(output.tint)
            thumbTintList = progressTintList
            contentDescription = "Volume · ${output.name}"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        label.text = "${output.name} · $value %"
                        outputs[output.id]?.change?.invoke(value)
                    }
                }
            })
        }
        list.addView(label, -1, -2)
        list.addView(bar, -1, dp(48))
        return VolumeRow(label, bar)
    }

    @Suppress("DEPRECATION")
    private fun screenSize() = Point().also { windows.defaultDisplay.getSize(it) }

    private fun move(panel: LinearLayout, x: Int, y: Int, fromDrag: Boolean = false) {
        if (root !== panel) return
        val screen = screenSize()
        val params = panel.layoutParams as WindowManager.LayoutParams
        val nextX = x.coerceIn(0, (screen.x - panel.width).coerceAtLeast(0))
        val nextY = y.coerceIn(0, (screen.y - panel.height).coerceAtLeast(0))
        if (params.x != nextX || params.y != nextY) {
            params.x = nextX
            params.y = nextY
            windows.updateViewLayout(panel, params)
        }
        if (fromDrag) anchor = Point(nextX, nextY)
    }

    private fun makeDraggable(handle: View, panel: LinearLayout) {
        val threshold = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var origin = Point()
        var dragged = false
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    val params = panel.layoutParams as WindowManager.LayoutParams
                    origin = Point(params.x, params.y)
                    dragged = false
                    view.isPressed = true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (dragged || kotlin.math.abs(dx) > threshold || kotlin.math.abs(dy) > threshold) {
                        dragged = true
                        view.isPressed = false
                        move(panel, origin.x + dx, origin.y + dy, fromDrag = true)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    if (dragged) savePosition() else view.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    if (dragged) savePosition()
                }
            }
            true
        }
    }

    private fun attach() {
        val panel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val params = WindowManager.LayoutParams(
            -2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            val point = bubblePosition()
            x = point.x
            y = point.y
        }
        render(panel, expanded = false)
        try {
            windows.addView(panel, params)
            root = panel
            panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val point = bubblePosition()
                move(panel, point.x, point.y)
            }
        } catch (_: WindowManager.BadTokenException) {
            // Permission may change between the check and addView.
        } catch (_: SecurityException) {
            // Android can withdraw the permission while the direct is active.
        }
    }

    private fun render(panel: LinearLayout, expanded: Boolean) {
        panel.removeAllViews()
        outputList = null
        displayed = emptyList()
        rows.clear()
        panel.setPadding(dp(6), dp(6), dp(6), dp(6))
        panel.background = GradientDrawable().apply {
            setColor(0xff192a24.toInt())
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), 0xff466657.toInt())
        }
        val toggle = button(if (expanded) "Réduire" else "♫") { render(panel, !expanded) }.apply {
            contentDescription = if (expanded) "Réduire le menu flottant" else "Ouvrir les commandes Pluxy Onde"
        }
        panel.addView(toggle, dp(if (expanded) 224 else 48), dp(48))
        makeDraggable(toggle, panel)
        if (!expanded) return
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        outputList = list
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxHeight = minOf(dp(308), (screenSize().y - dp(172)).coerceAtLeast(dp(48)))
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
            }
        }
        scroll.addView(list)
        panel.addView(scroll, -1, -2)
        panel.addView(button("Ouvrir la diffusion") {
            render(panel, expanded = false)
            context.startActivity(Intent(context, Studio::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }, -1, dp(48))
        panel.addView(button("Arrêter le direct", onStop), -1, dp(48))
    }

    private fun button(title: String, click: () -> Unit) = Button(context).apply {
        text = title
        isAllCaps = false
        setTextColor(mint)
        setPadding(dp(4), 0, dp(4), 0)
        backgroundTintList = ColorStateList.valueOf(0xff284238.toInt())
        setOnClickListener { click() }
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    override fun close() {
        root?.let(windows::removeViewImmediate)
        root = null
        outputList = null
        displayed = emptyList()
        rows.clear()
    }

    companion object {
        const val CAST_TINT = 0xffffc08b.toInt()
        const val BLUETOOTH_TINT = 0xffd5c7f5.toInt()
        const val PC_TINT = 0xffa9dceb.toInt()
        private const val POSITION_X = "floating_x"
        private const val POSITION_Y = "floating_y"
        private const val KEY = "floating_controls"
        fun enabled(context: Context) = context.getSharedPreferences("onde_options", Context.MODE_PRIVATE)
            .getBoolean(KEY, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences("onde_options", Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply()
        }
    }
}
