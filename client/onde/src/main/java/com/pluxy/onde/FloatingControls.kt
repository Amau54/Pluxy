package com.pluxy.onde

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

internal class FloatingControls(
    private val context: Context,
    private val onVolume: (Int) -> Unit,
    private val onStop: () -> Unit,
) : AutoCloseable {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private var slider: SeekBar? = null
    private var volumeText: TextView? = null
    private var volume = 100
    private val mint = 0xffb6f2cf.toInt()

    fun update(percent: Int) {
        if (!enabled(context) || !Settings.canDrawOverlays(context)) {
            close()
            return
        }
        volume = percent
        if (root == null) attach()
        slider?.let { if (!it.isPressed) it.progress = volume }
        volumeText?.text = "Volume général · $volume %"
    }

    private fun attach() {
        val panel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val params = WindowManager.LayoutParams(
            -2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = dp(12)
        }
        render(panel, expanded = false)
        try {
            windows.addView(panel, params)
            root = panel
        } catch (_: WindowManager.BadTokenException) {
            // Permission may change between the check and addView.
        } catch (_: SecurityException) {
            // Android can withdraw the permission while the direct is active.
        }
    }

    private fun render(panel: LinearLayout, expanded: Boolean) {
        panel.removeAllViews()
        slider = null
        volumeText = null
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
        if (!expanded) return
        volumeText = TextView(context).apply {
            text = "Volume général · $volume %"
            setTextColor(mint)
            setPadding(dp(12), dp(6), dp(12), 0)
            panel.addView(this)
        }
        slider = SeekBar(context).apply {
            max = 100
            progress = volume
            keyProgressIncrement = 5
            progressTintList = ColorStateList.valueOf(mint)
            thumbTintList = progressTintList
            contentDescription = "Volume général du direct"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        volumeText?.text = "Volume général · $value %"
                        onVolume(value)
                    }
                }
            })
            panel.addView(this, -1, dp(48))
        }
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
        slider = null
        volumeText = null
    }

    companion object {
        private const val KEY = "floating_controls"
        fun enabled(context: Context) = context.getSharedPreferences("onde_options", Context.MODE_PRIVATE)
            .getBoolean(KEY, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences("onde_options", Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply()
        }
    }
}
