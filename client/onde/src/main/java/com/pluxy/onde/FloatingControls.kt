package com.pluxy.onde

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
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

    private data class VolumeRow(val value: TextView, val bar: SeekBar)
    private var outputList: LinearLayout? = null
    private var readOutputs: (() -> List<Output>)? = null
    private var outputs = emptyMap<String, Output>()
    private var displayed = emptyList<Pair<String, String>>()
    private val rows = linkedMapOf<String, VolumeRow>()
    private val ui by lazy { OndeStyle(context) }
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
        readOutputs = { listOf(Output("general", "Volume général", ui.accent, percent, change = onVolume)) + sources() }
        if (root == null) attach()
        outputList?.let(::refreshRows)
    }

    private fun refreshRows(list: LinearLayout) {
        val available = readOutputs?.invoke() ?: return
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
            row.bar.alpha = if (output.available) 1f else .45f
            if (!row.bar.isPressed) {
                row.bar.progress = output.percent
                row.value.text = if (output.available) "${output.percent} %" else "—"
            }
        }
    }

    private fun addVolumeRow(list: LinearLayout, output: Output): VolumeRow {
        val master = output.id == "general"
        val member = output.id.startsWith("cast:")
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (member) 24 else 12), dp(10), dp(12), 0)
            if (master) background = rounded(0xff1d312f.toInt(), 16)
        }
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        if (!master) {
            val icon = when {
                member -> View(context).apply { background = rounded(output.tint, 3) }
                output.id == "cast" -> DeviceIcon(context, "Cast", output.tint)
                output.id == "bluetooth" -> DeviceIcon(context, "Bluetooth", output.tint)
                else -> DeviceIcon(context, "Ordinateur", output.tint)
            }
            val size = dp(if (member) 5 else 18)
            header.addView(icon, LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(8) })
        }
        header.addView(TextView(context).apply {
            text = output.name
            textSize = if (member) 13f else 14f
            setTextColor(if (member) ui.muted else ui.paper)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            typeface = ui.medium
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val value = TextView(context).apply {
            setTextColor(output.tint)
            setPadding(dp(8), 0, 0, 0)
            textSize = 13f
            typeface = ui.medium
            fontFeatureSettings = "tnum"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        header.addView(value)
        row.addView(header, -1, -2)
        val bar = LevelSlider(context, output.tint).apply {
            max = 100
            keyProgressIncrement = 5
            contentDescription = if (master) output.name else "Volume · ${output.name}"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        value.text = "$progress %"
                        outputs[output.id]?.change?.invoke(progress)
                    }
                }
            })
        }
        row.addView(bar, -1, dp(48))
        list.addView(row, -1, -2)
        return VolumeRow(value, bar)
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
        val padding = if (expanded) dp(10) else dp(3)
        panel.setPadding(padding, if (expanded) dp(4) else padding, padding, padding)
        panel.background = rounded(ui.panel, if (expanded) 24 else 30).apply {
            setStroke(dp(1), if (expanded) 0xff39444a.toInt() else 0xff438b78.toInt())
        }
        val wave = ImageView(context).apply {
            setImageResource(R.drawable.notification_wave)
            setColorFilter(if (expanded) ui.accent else ui.ground)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        if (!expanded) {
            wave.apply {
                background = pressable(ui.accent, 26)
                setPadding(dp(11), dp(11), dp(11), dp(11))
                contentDescription = "Ouvrir les commandes Pluxy Onde"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                isFocusable = true
                setOnClickListener { render(panel, expanded = true) }
            }
            panel.addView(wave, dp(50), dp(50))
            makeDraggable(wave, panel)
            return
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(10), 0, dp(14), 0)
            background = pressable(ui.panel, 18)
            contentDescription = "Réduire le menu flottant"
            isFocusable = true
            setOnClickListener { render(panel, expanded = false) }
            addView(wave, dp(22), dp(22))
            addView(TextView(context).apply {
                text = "Pluxy Onde"
                textSize = 16f
                typeface = ui.medium
                setTextColor(ui.paper)
                setPadding(dp(8), 0, dp(8), 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(context).apply { background = rounded(ui.muted, 2) }, dp(16), dp(2))
        }
        val contentWidth = minOf(dp(254), screenSize().x - dp(32))
        panel.addView(header, contentWidth, -2)
        makeDraggable(header, panel)
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        outputList = list
        refreshRows(list)
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxHeight = minOf(dp(308), (screenSize().y - dp(148)).coerceAtLeast(dp(48)))
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
            }
        }
        scroll.addView(list)
        panel.addView(scroll, contentWidth, -2)
        val actions = LinearLayout(context)
        actions.addView(button("Ouvrir", "Ouvrir la diffusion", ui.accent, ui.ground) {
            render(panel, expanded = false)
            context.startActivity(Intent(context, Studio::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        actions.addView(button("Arrêter", "Arrêter le direct", ui.stop, 0xff3a2526.toInt(), onStop),
            LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(actions, LinearLayout.LayoutParams(contentWidth, -2).apply { topMargin = dp(8) })
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun pressable(color: Int, radius: Int) =
        RippleDrawable(ColorStateList.valueOf(0x28ffffff), rounded(color, radius), null)

    private fun button(title: String, description: String, tint: Int, fill: Int, click: () -> Unit) = Button(context).apply {
        text = title
        contentDescription = description
        minimumHeight = dp(48)
        textSize = 14f
        typeface = ui.medium
        isAllCaps = false
        setTextColor(tint)
        setPadding(dp(4), dp(6), dp(4), dp(6))
        background = pressable(fill, 15)
        stateListAnimator = null
        setOnClickListener { click() }
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    override fun close() {
        root?.let(windows::removeViewImmediate)
        root = null
        outputList = null
        readOutputs = null
        outputs = emptyMap()
        displayed = emptyList()
        rows.clear()
    }

    companion object {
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
