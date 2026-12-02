package com.pluxy.tv.ui

import android.app.Dialog
import android.graphics.Color
import android.graphics.BitmapFactory
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.pluxy.tv.api.PluxyApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The PC renders the disc-authored graphics. Only menu frames travel here. */
object OriginalDiscMenu {
    suspend fun open(activity: ComponentActivity, api: PluxyApi, itemId: String): PluxyApi.DiscMenuFrame.Selected? {
        val session = api.openDiscMenu(itemId)
        try {
            return coroutineScope {
                val actions = Channel<String>(8)
                val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar_Fullscreen)
                val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                val status = TextView(activity).apply {
                    text = "Ouverture du menu Blu-ray…"
                    textSize = 16f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setPadding(24, 16, 24, 16)
                }
                val content = FrameLayout(activity).apply {
                    setBackgroundColor(Color.BLACK)
                    addView(image, FrameLayout.LayoutParams(-1, -1))
                    addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                }
                dialog.setContentView(content)
                dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                dialog.setOnKeyListener { _, code, event ->
                    val action = when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> "up"
                        KeyEvent.KEYCODE_DPAD_DOWN -> "down"
                        KeyEvent.KEYCODE_DPAD_LEFT -> "left"
                        KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> "select"
                        KeyEvent.KEYCODE_MENU -> "popup"
                        else -> null
                    }
                    if (action != null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        actions.trySend(action)
                    }
                    action != null
                }
                var selection: PluxyApi.DiscMenuFrame.Selected? = null
                val pump = launch {
                    var action: String? = null
                    while (true) {
                        when (val frame = api.discMenuFrame(session, action)) {
                            PluxyApi.DiscMenuFrame.Pending -> Unit
                            is PluxyApi.DiscMenuFrame.Selected -> {
                                selection = frame
                                return@launch
                            }
                            is PluxyApi.DiscMenuFrame.Image -> {
                                val bitmap = withContext(Dispatchers.Default) {
                                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size, bounds)
                                    if (bounds.outWidth in 1..960 && bounds.outHeight in 1..1080) {
                                        BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size)
                                    } else null
                                }
                                if (bitmap != null) {
                                    image.setImageBitmap(bitmap)
                                    status.visibility = android.view.View.GONE
                                }
                            }
                        }
                        action = withTimeoutOrNull(170) { actions.receive() }
                    }
                }
                val observer = object : DefaultLifecycleObserver {
                    override fun onStop(owner: LifecycleOwner) { dialog.dismiss() }
                }
                activity.lifecycle.addObserver(observer)
                dialog.setOnDismissListener { pump.cancel() }
                try {
                    dialog.show()
                    dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    pump.join()
                    selection
                } finally {
                    activity.lifecycle.removeObserver(observer)
                    dialog.dismiss()
                    pump.cancel()
                    actions.close()
                }
            }
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(1000) { runCatching { api.closeDiscMenu(session) } }
            }
        }
    }
}
