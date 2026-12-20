package com.pluxy.onde

import android.content.ClipData
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class OndeUpdateActivity : AppCompatActivity() {
    private val ui by lazy { OndeStyle(this) }
    private lateinit var status: TextView
    private lateinit var action: Button
    private lateinit var progress: ProgressBar
    private var release: OndeUpdates.Release? = null
    private var apk: File? = null
    private var busy = false
    private var phase = READY
    private var offeredCode = 0L

    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        phase = READY
        if (packageManager.canRequestPackageInstalls() && apk != null) prepareInstall()
        else if (packageManager.canRequestPackageInstalls()) check()
        else setStatus("Installation non autorisée.", "Réessayer")
    }
    private val installer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        phase = READY
        setStatus("Installation non terminée.", "Réessayer")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showUpdateScreen()

        offeredCode = savedInstanceState?.getLong("offeredCode") ?: intent.getLongExtra(OFFERED_CODE, 0)
        release = savedInstanceState?.let { saved ->
            val name = saved.getString("releaseName") ?: return@let null
            OndeUpdates.Release(name, saved.getLong("releaseCode"), saved.getString("releaseHash").orEmpty(),
                saved.getStringArrayList("releaseCerts").orEmpty().toSet())
        }
        apk = release?.let { File(cacheDir, "onde-updates/onde-${it.code}.apk").takeIf(File::isFile) }
        phase = savedInstanceState?.getInt("phase") ?: READY
        when (phase) {
            PERMISSION -> setStatus("Autorisation Android requise.", "Installer", enabled = false)
            INSTALLER -> setStatus("Confirmez dans la fenêtre Android.", "Installer", enabled = false)
            else -> if (release != null) showOffer() else check()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("offeredCode", offeredCode)
        outState.putInt("phase", phase)
        release?.let {
            outState.putString("releaseName", it.name)
            outState.putLong("releaseCode", it.code)
            outState.putString("releaseHash", it.sha)
            outState.putStringArrayList("releaseCerts", ArrayList(it.certs))
        }
        super.onSaveInstanceState(outState)
    }

    private fun showUpdateScreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(ui.ground)
            isFillViewport = true
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        val column = object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = minOf(MeasureSpec.getSize(widthMeasureSpec), dp(560))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }
        val center = FrameLayout(this)
        center.addView(column, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        scroll.addView(center)
        setContentView(scroll)

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(backButton(), dp(48), dp(48))
        header.addView(label("Mises à jour", 24, ui.paper).apply {
            isAccessibilityHeading = true
            gravity = Gravity.START
            setPaddingRelative(dp(14), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        column.addView(header, -1, -2)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xff18332f.toInt(), ui.panel)).apply { cornerRadius = dp(26).toFloat() }
            setPadding(dp(20), dp(8), dp(20), dp(24))
        }
        column.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })
        card.addView(appMark(), -1, dp(164))
        card.addView(label("Pluxy Onde", 24, ui.paper))
        val installed = OndeUpdates.installed(this)
        val version = installed.versionName.orEmpty().ifBlank { installed.longVersionCode.toString() }
        card.addView(label("Version installée · $version", 15, ui.muted).apply {
            setPadding(0, dp(6), 0, dp(24))
        })
        card.addView(View(this).apply { setBackgroundColor(0x20ffffff) }, -1, dp(1))
        status = label("", 16, ui.paper).apply {
            setPadding(0, dp(22), 0, 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        card.addView(status, -1, -2)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(ui.accent)
            indeterminateTintList = progressTintList
            progressBackgroundTintList = ColorStateList.valueOf(0xff35443f.toInt())
            visibility = View.GONE
        }
        card.addView(progress, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(16) })
        action = Button(this).apply {
            isAllCaps = false
            textSize = 16f
            typeface = ui.medium
            background = RippleDrawable(ColorStateList.valueOf(0x22000000), rounded(ui.accent, 20), null)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            minimumHeight = dp(56)
            setTextColor(ui.ground)
            setOnClickListener {
                if (apk != null) prepareInstall()
                else release?.let { download(it) } ?: check()
            }
        }
        column.addView(action, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    }

    private fun label(value: String, size: Int, color: Int) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        gravity = Gravity.CENTER
        includeFontPadding = false
        typeface = if (size >= 20) ui.bold else ui.normal
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun appMark() = FrameLayout(this).apply {
        for (size in listOf(160, 128, 98)) {
            addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(1), 0x2278e4c4)
                }
            }, FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
        }
        addView(ImageView(context).apply {
            background = rounded(ui.ground, 21)
            clipToOutline = true
            setImageResource(R.drawable.onde)
        }, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
    }

    private fun backButton() = object : AppCompatImageButton(this) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ui.paper
            strokeWidth = dp(2).toFloat()
            strokeCap = Paint.Cap.ROUND
        }

        init {
            contentDescription = "Retour"
            background = RippleDrawable(ColorStateList.valueOf(0x22ffffff), rounded(ui.panel, 24), null)
            setOnClickListener { finish() }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.translate(width / 2f, height / 2f)
            val arm = dp(8).toFloat()
            canvas.drawLine(-arm, 0f, arm, 0f, stroke)
            canvas.drawLine(-arm, 0f, 0f, -arm, stroke)
            canvas.drawLine(-arm, 0f, 0f, arm, stroke)
        }
    }

    private fun setStatus(message: String, button: String, enabled: Boolean = true) {
        status.text = message
        action.text = button
        action.isEnabled = enabled
        action.alpha = if (enabled) 1f else .56f
    }

    private fun showOffer() {
        val info = release ?: return
        setStatus("Pluxy Onde ${info.name} est disponible.", "Télécharger et installer")
    }

    private fun check() {
        if (busy) return
        busy = true
        apk = null
        release = null
        setStatus("Vérification sur GitHub…", "Vérifier", enabled = false)
        progress.contentDescription = "Vérification sur GitHub"
        progress.isIndeterminate = true
        progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                release = OndeUpdates.check(this@OndeUpdateActivity)
                progress.visibility = View.GONE
                val info = release
                if (info == null) setStatus("Aucune mise à jour disponible sur GitHub.", "Vérifier à nouveau")
                else showOffer()
                busy = false
                val shouldDownload = info != null && info.code == offeredCode
                offeredCode = 0
                if (shouldDownload && info != null) download(info)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                busy = false
                progress.visibility = View.GONE
                setStatus("Vérification impossible. ${error.message.orEmpty()}", "Réessayer")
            }
        }
    }

    private fun download(info: OndeUpdates.Release) {
        if (busy) return
        if (BroadcastService.active) stopService(Intent(this, BroadcastService::class.java))
        busy = true
        setStatus("Téléchargement de la version ${info.name}…", "Installer", enabled = false)
        progress.contentDescription = "Téléchargement de la mise à jour"
        progress.isIndeterminate = true
        progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                apk = OndeUpdates.download(this@OndeUpdateActivity, info) { percent ->
                    withContext(Dispatchers.Main) {
                        progress.isIndeterminate = percent == null
                        if (percent != null) progress.progress = percent
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                setStatus("Téléchargement impossible. ${error.message.orEmpty()}", "Réessayer")
            } finally {
                busy = false
                progress.visibility = View.GONE
            }
            if (apk != null) prepareInstall()
        }
    }

    private fun prepareInstall() {
        val file = apk ?: return
        val info = release ?: return
        if (busy || phase != READY) return
        if (BroadcastService.active) stopService(Intent(this, BroadcastService::class.java))
        busy = true
        setStatus("Vérification de la version ${info.name}…", "Installer", enabled = false)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { OndeUpdates.verify(this@OndeUpdateActivity, file, info) }
                if (!packageManager.canRequestPackageInstalls()) {
                    phase = PERMISSION
                    setStatus("Autorisez les mises à jour d’Onde dans Android.", "Installer", enabled = false)
                    permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                } else {
                    val uri = FileProvider.getUriForFile(this@OndeUpdateActivity, "$packageName.updates", file)
                    phase = INSTALLER
                    setStatus("Confirmez dans la fenêtre Android.", "Installer", enabled = false)
                    installer.launch(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        clipData = ClipData.newRawUri("Mise à jour Onde", uri)
                    })
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                phase = READY
                apk = null
                setStatus("Installation impossible. ${error.message.orEmpty()}", "Réessayer")
            } finally { busy = false }
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val OFFERED_CODE = "ondeOfferedCode"
        private const val READY = 0
        private const val PERMISSION = 1
        private const val INSTALLER = 2
    }
}
