package com.pluxy.onde

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.*
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.*

class Studio : AppCompatActivity() {
    private val paper = 0xffe0edd8.toInt()
    private val accent = 0xffb6f2cf.toInt()
    private val ink = 0xff10251e.toInt()
    private val ground = 0xff0f1c19.toInt()
    private val panel = 0xff21322c.toInt()
    private val border = 0xff385044.toInt()
    private val muted = 0xffbccac1.toInt()
    private lateinit var body: LinearLayout
    private lateinit var hero: TextView
    private lateinit var timer: TextView
    private lateinit var meter: SignalMeter
    private lateinit var action: Button
    private lateinit var feedback: TextView
    private lateinit var volumeSlider: SeekBar
    private lateinit var volumeLabel: TextView
    private lateinit var volumeValue: TextView
    private lateinit var groupButton: Button
    private lateinit var syncButton: Button
    private lateinit var phoneAudioButton: Button
    private lateinit var groupPanel: LinearLayout
    private lateinit var groupStatus: TextView
    private lateinit var memberList: LinearLayout
    private var expandedGroup: String? = null
    private val memberRows = linkedMapOf<String, MemberRow>()
    private lateinit var castLabel: TextView
    private lateinit var linkLabel: TextView
    private lateinit var localOutputLabel: TextView
    private lateinit var favoritePcs: LinearLayout
    private val pcWorker = Executors.newSingleThreadExecutor()
    private val pcDiscovery by lazy { PcDiscovery(applicationContext) }
    private val pcPreferences by lazy { getSharedPreferences("onde_pc_favorites", MODE_PRIVATE) }
    private var pcPlayers = emptyList<PcDiscovery.Player>()
    private var pcSearchRunning = false
    private var onPcSearchComplete: (() -> Unit)? = null
    private var nextPcSearch = 0L
    private val mediaAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private var nextOutputCheck = 0L
    private lateinit var route: MediaRouteButton
    private var castAvailable = false
    private var castChecked = false
    private var localMessage = ""
    private val handler = Handler(Looper.getMainLooper())
    private var draggingVolume = false
    private var pendingVolume: Int? = null
    private val sendVolume = Runnable {
        val percent = pendingVolume ?: return@Runnable
        pendingVolume = null
        if (BroadcastService.active) startService(Intent(this, BroadcastService::class.java)
            .setAction(BroadcastService.SET_VOLUME)
            .putExtra(BroadcastService.VOLUME_PERCENT, percent))
    }
    private val update = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 150) }
    }
    private val castWorker = Executors.newSingleThreadExecutor()
    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
    private fun shape(color: Int, radius: Int, outline: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (outline != null) setStroke(dp(1), outline)
    }
    private fun pressable(color: Int, radius: Int, outline: Int? = null): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x29b6f2cf), shape(color, radius, outline), null)
    private fun label(value: String, size: Int, color: Int, font: String = "sans-serif") =
        TextView(this).apply { text = value; textSize = size.toFloat(); setTextColor(color)
            typeface = Typeface.create(font, Typeface.NORMAL); includeFontPadding = false }
    private fun gap(parent: LinearLayout, size: Int) { parent.addView(Space(this), 1, dp(size)) }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this).apply { setBackgroundColor(ground); isFillViewport = true }
        scroll.setOnApplyWindowInsetsListener { view, insets ->
            view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom); insets
        }
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        val center = FrameLayout(this)
        scroll.addView(center)
        body = column().apply { setPadding(dp(22), dp(22), dp(22), dp(24)) }
        center.addView(body, FrameLayout.LayoutParams(
            minOf(resources.displayMetrics.widthPixels, dp(630)), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        setContentView(scroll)
        addHeader()
        gap(body, 26)
        body.addView(label("Diffusion", 44, paper, "serif"))
        gap(body, 16)
        addSignalCard()
        gap(body, 12)
        addVolumeCard(body)
        gap(body, 24)
        addDestinations()
        initializeCast()
        render()
    }

    private fun addHeader() {
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        body.addView(bar)
        val logo = ImageView(this).apply { setImageResource(R.drawable.onde) }
        bar.addView(logo, dp(32), dp(32))
        bar.addView(label("   Pluxy Onde", 19, paper, "sans-serif-medium"), LinearLayout.LayoutParams(0, -2, 1f))
        val help = Button(this).apply {
            text = "?"
            textSize = 19f
            contentDescription = "Aide à la diffusion"
            setTextColor(paper)
            background = shape(panel, 24)
            setOnClickListener { guide() }
        }
        bar.addView(help, dp(48), dp(48))
    }

    private fun addSignalCard() {
        meter = SignalMeter(this, accent).apply {
            background = shape(paper, 22)
            clipToOutline = true
            setWillNotDraw(false)
        }
        body.addView(meter, -1, -2)
        val copy = column().apply { setPadding(dp(20), dp(20), dp(20), dp(16)) }
        meter.addView(copy)
        copy.addView(label("SIGNAL AUDIO", 11, ink, "sans-serif-medium").apply { letterSpacing = .16f })
        gap(copy, 38)
        hero = label("En veille", 36, ink, "serif")
        copy.addView(hero)
        gap(copy, 8)
        timer = label("", 13, ink, "monospace")
        copy.addView(timer)
        gap(copy, 23)
        copy.addView(label("STÉRÉO    /    48 kHz", 11, ink, "monospace"))
        gap(body, 12)
        action = Button(this).apply {
            isAllCaps = false
            textSize = 17f
            setTextColor(ink)
            background = shape(accent, 18)
            minimumHeight = dp(56)
            setOnClickListener {
                if (BroadcastService.active) stopService(Intent(this@Studio, BroadcastService::class.java))
                else authorize()
            }
        }
        body.addView(action, -1, -2)
        feedback = label("", 14, muted).apply { setPadding(dp(3), dp(10), dp(3), 0) }
        feedback.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        body.addView(feedback)
    }

    private fun addDestinations() {
        body.addView(label("Destinations", 25, paper, "serif"))
        gap(body, 12)
        favoritePcs = column()
        body.addView(favoritePcs, -1, -2)
        renderPcFavorites()
        route = MediaRouteButton(this)
        castLabel = destination("Google Cast", route) {
            when {
                BroadcastService.casting.contains("touchez pour réessayer") ->
                    startService(Intent(this, BroadcastService::class.java).setAction(BroadcastService.RETRY_CAST))
                castAvailable -> route.showDialog()
                else -> guideCast()
            }
        }
        gap(body, 8)
        val linkIcon = label("↗", 26, accent).apply { gravity = Gravity.CENTER }
        linkLabel = destination("Ordinateur · Wi-Fi", linkIcon) {
            showPcPicker()
        }
        gap(body, 8)
        val bluetoothIcon = ImageView(this).apply {
            setImageResource(R.drawable.bluetooth)
            imageTintList = ColorStateList.valueOf(accent)
            scaleType = ImageView.ScaleType.CENTER
        }
        localOutputLabel = destination("Casque et Bluetooth", bluetoothIcon, ::showLocalOutput)
    }

    private fun searchPcs(after: (() -> Unit)? = null) {
        if (after != null) onPcSearchComplete = after
        if (pcSearchRunning) return
        pcSearchRunning = true
        nextPcSearch = SystemClock.elapsedRealtime() + 8000
        pcWorker.execute {
            val found = runCatching { pcDiscovery.find() }.getOrDefault(emptyList())
            handler.post {
                if (isDestroyed) return@post
                pcSearchRunning = false
                if (pcPlayers != found) {
                    pcPlayers = found
                    renderPcFavorites()
                }
                val complete = onPcSearchComplete
                onPcSearchComplete = null
                complete?.invoke()
            }
        }
    }

    private fun showPcPicker() {
        val list = column().apply { setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val dialog = AlertDialog.Builder(this).setTitle("Choisir un PC")
            .setView(ScrollView(this).apply { addView(list) })
            .setNegativeButton("Fermer", null)
            .setNeutralButton("Lien manuel") { _, _ ->
                if (BroadcastService.url.isEmpty()) message("Ordinateur · Wi-Fi", "Lancez le direct pour obtenir le lien.")
                else shareLink()
            }.create()
        list.addView(label("Recherche sur le réseau…", 15, muted))
        dialog.show()
        fun populate() {
            if (!dialog.isShowing) return
            list.removeAllViews()
            if (pcPlayers.isEmpty()) {
                list.addView(label("Aucun PC détecté. Ouvrez Pluxy sur Windows.", 15, muted))
            }
            for (pc in pcPlayers) {
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                val open = Button(this).apply {
                    text = pc.name
                    isAllCaps = false
                    setOnClickListener { dialog.dismiss(); offerPc(pc) }
                }
                row.addView(open, LinearLayout.LayoutParams(0, -2, 1f))
                val star = Button(this).apply {
                    minimumWidth = dp(50)
                    fun updateStar() {
                        val saved = pcPreferences.contains(pc.id)
                        text = if (saved) "★" else "☆"
                        contentDescription = if (saved) "Retirer ${pc.name} des favoris" else "Épingler ${pc.name}"
                    }
                    updateStar()
                    setOnClickListener {
                        val edit = pcPreferences.edit()
                        if (pcPreferences.contains(pc.id)) edit.remove(pc.id) else edit.putString(pc.id, pc.name)
                        edit.apply()
                        updateStar()
                        renderPcFavorites()
                    }
                }
                row.addView(star, dp(52), dp(48))
                list.addView(row)
            }
        }
        searchPcs(::populate)
    }

    private fun renderPcFavorites() {
        favoritePcs.removeAllViews()
        for ((id, value) in pcPreferences.all.entries.sortedBy { it.value.toString().lowercase() }) {
            val pc = pcPlayers.firstOrNull { it.id == id }
            val name = pc?.name ?: value.toString()
            val button = Button(this).apply {
                text = if (pc == null) "$name · Hors ligne" else "$name · Envoyer"
                isAllCaps = false
                setTextColor(if (pc == null) muted else accent)
                background = pressable(panel, 12, border)
                minimumHeight = dp(48)
                setOnClickListener { if (pc == null) showPcPicker() else offerPc(pc) }
                setOnLongClickListener {
                    AlertDialog.Builder(this@Studio).setTitle(name)
                        .setNegativeButton("Annuler", null)
                        .setPositiveButton("Retirer des favoris") { _, _ ->
                            pcPreferences.edit().remove(id).apply()
                            renderPcFavorites()
                        }.show()
                    true
                }
            }
            favoritePcs.addView(button, -1, -2)
            gap(favoritePcs, 8)
        }
    }

    private fun offerPc(pc: PcDiscovery.Player) {
        val url = BroadcastService.url
        if (url.isEmpty()) {
            Toast.makeText(this, "Lancez le direct pour envoyer le son.", Toast.LENGTH_SHORT).show()
            return
        }
        pcWorker.execute {
            val result = runCatching { pcDiscovery.offer(pc, url) }.getOrDefault("Envoi impossible")
            handler.post { if (!isDestroyed) Toast.makeText(this, result, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun showLocalOutput() {
        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    private fun refreshLocalOutput(now: Long) {
        if (now < nextOutputCheck) return
        nextOutputCheck = now + 1000
        val devices = if (Build.VERSION.SDK_INT >= 33) {
            runCatching { getSystemService(AudioManager::class.java).getAudioDevicesForAttributes(mediaAttributes) }
                .getOrDefault(emptyList())
        } else emptyList()
        val bluetooth = devices.filter { device ->
            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                device.type == AudioDeviceInfo.TYPE_BLE_BROADCAST ||
                device.type == AudioDeviceInfo.TYPE_HEARING_AID
        }
        localOutputLabel.showText(when {
            bluetooth.any { it.type == AudioDeviceInfo.TYPE_BLE_BROADCAST } -> "Partage audio Bluetooth actif"
            bluetooth.isNotEmpty() -> bluetooth.map { it.productName.toString() }.distinct().joinToString(" · ")
            else -> "Gérer la sortie audio du téléphone"
        })
    }

    private fun addVolumeCard(parent: LinearLayout) {
        val card = column().apply {
            background = shape(panel, 20, border)
            setPadding(dp(16), dp(14), dp(16), dp(6))
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        volumeLabel = label("Volume du direct", 19, paper, "sans-serif-medium").apply { isAccessibilityHeading = true }
        volumeValue = label("100 %", 14, accent, "monospace")
        header.addView(volumeLabel, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(volumeValue)
        card.addView(header)
        volumeSlider = SeekBar(this).apply {
            max = 100
            progress = 100
            keyProgressIncrement = 5
            styleSlider()
            contentDescription = "Volume du direct"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) { draggingVolume = true }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    draggingVolume = false
                    handler.removeCallbacks(sendVolume)
                    sendVolume.run()
                }
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    volumeValue.showText("$value %")
                    pendingVolume = value
                    handler.removeCallbacks(sendVolume)
                    handler.postDelayed(sendVolume, 90)
                }
            })
        }
        card.addView(volumeSlider, -1, dp(48))
        groupButton = Button(this).apply {
            isAllCaps = false
            setTextColor(accent)
            minimumHeight = dp(48)
            background = pressable(ground, 12, border)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener {
                val group = BroadcastService.castGroup ?: return@setOnClickListener
                expandedGroup = if (expandedGroup == group.name) null else group.name
                renderGroup(group)
            }
        }
        card.addView(groupButton, -1, -2)
        groupPanel = column().apply { setPadding(0, dp(8), 0, 0) }
        groupStatus = label("", 13, muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        groupPanel.addView(groupStatus)
        memberList = column()
        groupPanel.addView(memberList)
        card.addView(groupPanel, -1, -2)
        syncButton = Button(this).apply {
            text = "Synchronisation"
            isAllCaps = false
            setTextColor(accent)
            minimumHeight = dp(48)
            background = pressable(panel, 12, border)
            setOnClickListener { showSyncSettings() }
        }
        card.addView(syncButton, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        })
        phoneAudioButton = Button(this).apply {
            isAllCaps = false
            setTextColor(accent)
            minimumHeight = dp(48)
            background = pressable(panel, 12, border)
            setOnClickListener {
                if (BroadcastService.active) startService(Intent(this@Studio, BroadcastService::class.java)
                    .setAction(BroadcastService.TOGGLE_LOCAL_AUDIO))
            }
        }
        card.addView(phoneAudioButton, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(6)
        })
        parent.addView(card, -1, -2)
    }

    private fun showSyncSettings() {
        val dialog = AlertDialog.Builder(this).setTitle("Synchroniser les sorties")
            .setNegativeButton("Fermer", null)
        val pc = "PC · Synchronisation dans le lecteur Wi-Fi."
        if (BroadcastService.castVolumePercent == null) {
            dialog.setMessage("$pc\nCast · Connectez un récepteur.")
                .show()
            return
        }
        val content = column().apply { setPadding(dp(24), dp(12), dp(24), dp(4)) }
        content.addView(label(pc, 14, paper))
        gap(content, 16)
        val caption = label("", 16, paper, "sans-serif-medium")
        content.addView(caption)
        val slider = SeekBar(this).apply {
            max = LiveStream.MAX_DELAY_SEGMENTS
            progress = BroadcastService.castDelaySegments
            contentDescription = "Retard supplémentaire du Cast"
            styleSlider()
        }
        fun updateCaption(value: Int) {
            caption.text = "Retard Cast · + " + String.format(Locale.FRANCE, "%.1f s", value * 1.024)
        }
        updateCaption(slider.progress)
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) = updateCaption(value)
        })
        content.addView(slider, -1, dp(48))
        content.addView(label("Appliquer relance la lecture Cast.", 13, muted))
        dialog.setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("Appliquer") { _, _ ->
                if (BroadcastService.active) startService(Intent(this, BroadcastService::class.java)
                    .setAction(BroadcastService.SET_CAST_DELAY)
                    .putExtra(BroadcastService.CAST_DELAY_SEGMENTS, slider.progress))
            }.show()
    }

    private fun SeekBar.styleSlider() {
        val colors = ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(0xff627a6c.toInt(), accent))
        progressTintList = colors
        thumbTintList = colors
        progressBackgroundTintList = ColorStateList.valueOf(border)
    }

    private fun renderGroup(group: CastGroupMixer.State?) {
        groupButton.visibility = if (group == null) View.GONE else View.VISIBLE
        if (group == null) expandedGroup = null
        val expanded = group != null && expandedGroup == group.name
        groupPanel.visibility = if (expanded) View.VISIBLE else View.GONE
        groupButton.showText(if (expanded) "Masquer les enceintes" else "Régler chaque enceinte")
        val members = if (expanded) group?.members.orEmpty() else emptyList()
        if (members.map { it.id } != memberRows.keys.toList()) {
            memberList.removeAllViews()
            memberRows.clear()
            for (member in members) memberRows[member.id] = MemberRow(member)
        }
        for (member in members) memberRows[member.id]?.render(member)
        val message = group?.message ?: if (members.isEmpty()) "Recherche des enceintes…" else ""
        groupStatus.showText(message)
        groupStatus.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
    }

    private inner class MemberRow(member: CastGroupMixer.Member) {
        private val id = member.id
        private var dragging = false
        private var pending: Int? = null
        private var requestedUntil = 0L
        private val value = label("", 14, accent, "monospace")
        private val send = Runnable {
            val percent = pending ?: return@Runnable
            pending = null
            if (memberRows[id] !== this || !BroadcastService.active) return@Runnable
            requestedUntil = SystemClock.elapsedRealtime() + 1800
            startService(Intent(this@Studio, BroadcastService::class.java)
                .setAction(BroadcastService.SET_MEMBER_VOLUME)
                .putExtra(BroadcastService.MEMBER_ID, id)
                .putExtra(BroadcastService.VOLUME_PERCENT, percent))
        }
        private val slider = SeekBar(this@Studio).apply {
            max = 100
            keyProgressIncrement = 5
            styleSlider()
            contentDescription = "Volume de ${member.name}"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    dragging = false
                    handler.removeCallbacks(send)
                    send.run()
                }
                override fun onProgressChanged(bar: SeekBar, percent: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    value.showText("$percent %")
                    pending = percent
                    handler.removeCallbacks(send)
                    if (!dragging) handler.postDelayed(send, 120)
                }
            })
        }

        init {
            val header = LinearLayout(this@Studio).apply { gravity = Gravity.CENTER_VERTICAL }
            header.addView(label(member.name, 15, paper), LinearLayout.LayoutParams(0, -2, 1f))
            header.addView(value)
            memberList.addView(header, -1, -2)
            memberList.addView(slider, -1, dp(48))
        }

        fun render(member: CastGroupMixer.Member) {
            slider.isEnabled = member.available
            if (dragging || pending != null) return
            if (member.percent == slider.progress) requestedUntil = 0
            if (SystemClock.elapsedRealtime() < requestedUntil) return
            slider.progress = member.percent
            value.showText(if (member.available) "${member.percent} %" else "Indisponible")
        }
    }

    private fun destination(title: String, icon: View, click: () -> Unit): TextView {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = shape(panel, 16)
            setPadding(dp(12), dp(14), dp(15), dp(14)); isFocusable = true
            setOnClickListener { click() }
        }
        body.addView(row,-1,-2)
        val holder = FrameLayout(this)
        holder.background = shape(0xff2e473b.toInt(), 13)
        row.addView(holder,dp(44),dp(44))
        holder.addView(icon, FrameLayout.LayoutParams(-1,-1))
        val labels = column().apply { setPadding(dp(14),0,dp(6),0) }
        row.addView(labels, LinearLayout.LayoutParams(0,-2,1f))
        labels.addView(label(title,17,paper,"sans-serif-medium"))
        gap(labels,4)
        val sub = label("",13,muted)
        labels.addView(sub)
        row.addView(label("›",26,muted))
        return sub
    }

    private fun initializeCast() {
        runCatching {
            CastContext.getSharedInstance(applicationContext, castWorker).addOnCompleteListener(this) { task ->
                castChecked = true
                if (task.isSuccessful) {
                    BroadcastService.castInitialized = true
                    runCatching { CastButtonFactory.setUpMediaRouteButton(this, route) }
                        .onSuccess { castAvailable = true }
                }
                render()
            }
        }
    }
    private fun guideCast() = message("Google Cast", "Services Google Play indisponibles.")
    private fun guide() {
        AlertDialog.Builder(this).setTitle("Diffuser le son du téléphone")
            .setMessage("1. Connectez vos appareils au même réseau Wi-Fi ou Ethernet.\n\n2. Lancez le direct et autorisez la capture. Si Android le propose, choisissez l’écran entier pour passer d’une application à l’autre.\n\n3. Sélectionnez un récepteur Google Cast ou partagez le lien, puis lancez votre musique.\n\nRéglez le volume du direct dans la notification. Les appels et les applications qui bloquent la capture restent silencieux.")
            .setNeutralButton("Mises à jour") { _, _ -> openUpdates() }
            .setPositiveButton("Compris", null).show()
    }

    private fun openUpdates(code: Long = 0) {
        startActivity(Intent(this, OndeUpdateActivity::class.java).putExtra(OndeUpdateActivity.OFFERED_CODE, code))
    }

    private fun checkUpdatesAutomatically() {
        val now = SystemClock.elapsedRealtime()
        if (BroadcastService.active || now < nextUpdateCheck) return
        nextUpdateCheck = now + TimeUnit.HOURS.toMillis(6)
        lifecycleScope.launch {
            try {
                val release = OndeUpdates.check(this@Studio) ?: return@launch
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !hasWindowFocus() ||
                    BroadcastService.active || isFinishing) {
                    nextUpdateCheck = 0
                    return@launch
                }
                val preferences = getSharedPreferences("onde_updates", MODE_PRIVATE)
                val whenOffered = System.currentTimeMillis()
                if (preferences.getLong("offered_code", 0) == release.code &&
                    whenOffered < preferences.getLong("offer_after", 0)) return@launch
                preferences.edit().putLong("offered_code", release.code)
                    .putLong("offer_after", whenOffered + TimeUnit.HOURS.toMillis(24)).apply()
                AlertDialog.Builder(this@Studio).setTitle("Mise à jour disponible")
                    .setMessage("Pluxy Onde ${release.name}")
                    .setNegativeButton("Plus tard", null)
                    .setPositiveButton("Installer") { _, _ -> openUpdates(release.code) }
                    .show()
            } catch (cancelled: CancellationException) {
                nextUpdateCheck = 0
                throw cancelled
            } catch (_: Exception) {
                nextUpdateCheck = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(10)
            }
        }
    }

    private fun message(title: String, text: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("Compris",null).show()
    }
    private fun shareLink() {
        val url = BroadcastService.url
        val link = TextView(this).apply {
            text = url
            setTextIsSelectable(true)
            setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        AlertDialog.Builder(this).setTitle("Écouter sur un ordinateur")
            .setView(link)
            .setPositiveButton("Partager") { _,_ -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                .setType("text/plain").putExtra(Intent.EXTRA_TEXT,url), "Partager le direct")) }
            .setNeutralButton("Copier") { _,_ -> getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Pluxy Onde",url)) }
            .setNegativeButton("Fermer",null).show()
    }
    private fun authorize() {
        localMessage = ""
        val permissions = buildList {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (permissions.isEmpty()) consent() else requestPermissions(permissions.toTypedArray(), 1)
    }
    private fun consent() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val request = if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else manager.createScreenCaptureIntent()
        startActivityForResult(request, 2)
    }
    override fun onRequestPermissionsResult(requestCode:Int, permissions:Array<out String>, grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if (requestCode != 1) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) consent()
        else localMessage = "Autorisez l’audio dans les paramètres de l’application pour lancer le direct."
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode != 2) return
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(Intent(this,BroadcastService::class.java).putExtra("consent",data))
        } else localMessage = "Capture annulée. Vous pouvez relancer le direct."
    }
    private fun TextView.showText(value: String) { if (text.toString() != value) text = value }

    private fun render() {
        val live = BroadcastService.active
        val castVolume = BroadcastService.castVolumePercent
        val volume = castVolume ?: BroadcastService.gainPercent
        val group = BroadcastService.castGroup
        val volumeTitle = when {
            group != null -> "Volume du groupe"
            castVolume != null -> "Volume Cast"
            else -> "Volume du direct"
        }
        volumeSlider.isEnabled = live
        syncButton.visibility = if (live) View.VISIBLE else View.GONE
        phoneAudioButton.visibility = if (live) View.VISIBLE else View.GONE
        phoneAudioButton.showText(if (BroadcastService.localAudioMuted) "Rétablir le son du téléphone" else "Couper le son du téléphone")
        volumeLabel.showText(volumeTitle)
        if (volumeSlider.contentDescription != volumeTitle) volumeSlider.contentDescription = volumeTitle
        if (!draggingVolume && pendingVolume == null) {
            volumeSlider.progress = volume
            volumeValue.showText("$volume %")
        }
        renderGroup(group)
        val seconds = if (live) (SystemClock.elapsedRealtime()-BroadcastService.since)/1000 else 0
        hero.showText(if (live) "En direct" else "En veille")
        timer.showText(String.format(Locale.ROOT,"%02d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60))
        action.showText(if (live) "Arrêter le direct" else "Lancer le direct")
        castLabel.showText(BroadcastService.casting.ifEmpty {
            BroadcastService.castContext?.sessionManager?.currentCastSession?.castDevice?.friendlyName
                ?: if (castAvailable) "Choisir une enceinte ou un téléviseur" else if (castChecked) "Services Google Play indisponibles" else "Recherche des récepteurs…"
        })
        val now = SystemClock.elapsedRealtime()
        if (now >= nextPcSearch) searchPcs()
        val online = pcPlayers.size
        linkLabel.showText(when (online) {
            0 -> "Rechercher un lecteur Pluxy"
            1 -> pcPlayers.first().name
            else -> "$online PC disponibles"
        })
        refreshLocalOutput(SystemClock.elapsedRealtime())
        val status = when {
            live && volume == 0 -> "Son coupé."
            live && BroadcastService.url.isEmpty() -> "Préparation du flux audio…"
            live && BroadcastService.signalAt > 0 &&
                SystemClock.elapsedRealtime() - BroadcastService.signalAt < 2500 -> "Signal audio capté."
            live -> "Aucun son capté. Lancez un média. Certaines applications bloquent la capture."
            else -> localMessage.ifEmpty { BroadcastService.error }
        }
        if (feedback.text.toString() != status) feedback.text = status
        feedback.visibility = if (status.isEmpty()) View.GONE else View.VISIBLE

        meter.sample(live, BroadcastService.level)
    }
    override fun onStart() { super.onStart(); nextOutputCheck = 0L; nextPcSearch = 0L; handler.post(update) }
    override fun onResume() { super.onResume(); checkUpdatesAutomatically() }
    override fun onStop() { handler.removeCallbacks(update); super.onStop() }
    override fun onDestroy() { pcWorker.shutdown(); castWorker.shutdown(); super.onDestroy() }

    companion object {
        private var nextUpdateCheck = 0L
    }
}
