package com.pluxy.onde

import android.content.ClipData
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class OndeUpdateActivity : AppCompatActivity() {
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
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(0xff0f1c19.toInt())
            addView(column)
        })
        column.addView(TextView(this).apply {
            text = "Mises à jour"
            textSize = 30f
            setTextColor(0xffe0edd8.toInt())
            isAccessibilityHeading = true
        })
        val installed = OndeUpdates.installed(this)
        column.addView(TextView(this).apply {
            text = "Version installée · ${installed.versionName.orEmpty().ifBlank { installed.longVersionCode.toString() }}"
            textSize = 15f
            setTextColor(0xffbccac1.toInt())
            setPadding(0, dp(6), 0, 0)
        })
        status = TextView(this).apply {
            textSize = 16f
            setTextColor(0xffbccac1.toInt())
            setPadding(0, dp(18), 0, dp(18))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        column.addView(status)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(0xffb6f2cf.toInt())
            visibility = View.GONE
            contentDescription = "Téléchargement de la mise à jour"
        }
        column.addView(progress, -1, dp(6))
        action = button("Vérifier") {
            if (apk != null) prepareInstall()
            else release?.let { download(it) } ?: check()
        }
        column.addView(action, -1, -2)
        column.addView(button("Fermer") { finish() }, -1, -2)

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

    private fun button(title: String, click: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        minimumHeight = dp(48)
        gravity = Gravity.CENTER
        setTextColor(0xff0f1c19.toInt())
        backgroundTintList = ColorStateList.valueOf(0xffb6f2cf.toInt())
        setOnClickListener { click() }
    }

    private fun setStatus(message: String, button: String, enabled: Boolean = true) {
        status.text = message
        action.text = button
        action.isEnabled = enabled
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
        lifecycleScope.launch {
            try {
                release = OndeUpdates.check(this@OndeUpdateActivity)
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
                setStatus("Vérification impossible. ${error.message.orEmpty()}", "Réessayer")
            }
        }
    }

    private fun download(info: OndeUpdates.Release) {
        if (busy) return
        if (BroadcastService.active) stopService(Intent(this, BroadcastService::class.java))
        busy = true
        setStatus("Téléchargement…", "Installer", enabled = false)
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
        action.isEnabled = false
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
