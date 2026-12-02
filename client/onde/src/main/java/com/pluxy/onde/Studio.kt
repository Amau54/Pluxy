package com.pluxy.onde

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
import com.google.android.gms.cast.CastDevice
import com.google.android.gms.cast.framework.*
import androidx.mediarouter.media.MediaRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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
    private lateinit var volumeValue: TextView
    private lateinit var syncButton: Button
    private lateinit var groupPanel: LinearLayout
    private lateinit var groupStatus: TextView
    private lateinit var memberList: LinearLayout
    private val memberRows = linkedMapOf<String, MemberRow>()
    private lateinit var castLabel: TextView
    private lateinit var linkLabel: TextView
    private lateinit var localOutputLabel: TextView
    private val pcWorker = Executors.newSingleThreadExecutor()
    private val pcDiscovery by lazy { PcDiscovery(applicationContext) }
    private val pcPreferences by lazy { getSharedPreferences("onde_pc_favorites", MODE_PRIVATE) }
    private var pcPlayers = emptyList<PcDiscovery.Player>()
    private var pcSearchRunning = false
    private var onPcSearchComplete: (() -> Unit)? = null
    private var nextPcSearch = 0L
    private val outputLevels by lazy { OutputLevels(this) }
    private lateinit var mixer: LinearLayout
    private var mixerExpanded = true
    private var mixerLayoutKey = ""
    private val volumeRefresh = mutableListOf<() -> Unit>()
    private var runningFavorite: Favorite? = null
    private var connectionStarted = 0L
    private var favoriteReport = ""
    private var favoriteDisplay = ""
    private lateinit var mixerButton: Button
    private val favorites by lazy { Favorites(this) }
    private lateinit var favoriteRows: LinearLayout
    private var pendingFavorite: Favorite? = null
    private var favoriteJob: Job? = null
    private var calibrationJob: Job? = null
    private var awaitingConsent = false
    private var captureDeadline = 0L
    private val mediaRouter by lazy { MediaRouter.getInstance(this) }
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
        addFavorites()
        val pendingId = savedInstanceState?.getString("pendingFavorite")
        pendingFavorite = favorites.all().firstOrNull { it.id == pendingId }
            ?: favorites.lastConnected()?.takeIf { it.id == pendingId }
        awaitingConsent = savedInstanceState?.getBoolean("awaitingConsent") == true
        captureDeadline = savedInstanceState?.getLong("captureDeadline") ?: 0L
        gap(body, 12)
        addVolumeCard(body)
        gap(body, 24)
        addDestinations()
        initializeCast()
        searchPcs()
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
                else if (pendingFavorite == null && !awaitingConsent) {
                    val previous = favorites.lastConnected()
                    if (previous == null) startCapture() else playFavorite(previous)
                }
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
        route = MediaRouteButton(this)
        castLabel = destination("Google Cast", route) {
            when {
                BroadcastService.casting.contains("touchez pour réessayer") ->
                    startService(Intent(this, BroadcastService::class.java).setAction(BroadcastService.RETRY_CAST))
                castAvailable -> {
                    if (BroadcastService.active) startService(Intent(this, BroadcastService::class.java)
                        .setAction(BroadcastService.MANUAL_CAST))
                    route.showDialog()
                }
                else -> guideCast()
            }
        }
        gap(body, 8)
        val linkIcon = DeviceIcon(this, "Ordinateur", accent)
        linkLabel = destination("Ordinateur · Wi-Fi", linkIcon) {
            val onlyPc = pcPlayers.singleOrNull()
            if (onlyPc != null) connectPc(onlyPc)
            else if (pcSearchRunning) searchPcs {
                pcPlayers.singleOrNull()?.let(::connectPc) ?: showPcPicker()
            }
            else showPcPicker()
        }
        gap(body, 8)
        val bluetoothIcon = ImageView(this).apply {
            setImageResource(R.drawable.bluetooth)
            imageTintList = ColorStateList.valueOf(accent)
            scaleType = ImageView.ScaleType.CENTER
        }
        localOutputLabel = destination("Casque et Bluetooth", bluetoothIcon, bluetoothInfo = true, click = ::showLocalOutput)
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
                }
                val complete = onPcSearchComplete
                onPcSearchComplete = null
                complete?.invoke()
            }
        }
    }

    private fun deviceRow(kind: String, title: String, detail: String, click: (() -> Unit)? = null): LinearLayout {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            background = pressable(panel, 15, border)
            setPadding(dp(12), dp(7), dp(9), dp(7))
            if (click != null) {
                isFocusable = true
                setOnClickListener { click() }
            }
        }
        row.addView(DeviceIcon(this, kind, accent).apply {
            background = shape(ground, 11)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, dp(38), dp(38))
        val copy = column().apply { setPadding(dp(12), 0, dp(4), 0) }
        copy.addView(label(title, 16, paper, "sans-serif-medium"))
        gap(copy, 5)
        copy.addView(label(detail, 13, muted))
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        return row
    }

    private fun compactButton(title: String, click: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        setTextColor(accent)
        background = pressable(ground, 12, border)
        minimumHeight = dp(48)
        minimumWidth = dp(48)
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener { click() }
    }

    private fun showPcPicker() {
        val list = column().apply { setPadding(dp(18), dp(8), dp(18), dp(6)) }
        val dialog = AlertDialog.Builder(this).setTitle("Ordinateur · Wi-Fi")
            .setView(ScrollView(this).apply { addView(list) })
            .setNegativeButton("Fermer", null)
            .setNeutralButton("Lien manuel") { _, _ ->
                if (BroadcastService.url.isEmpty()) Toast.makeText(this, "Lancez le direct.", Toast.LENGTH_SHORT).show()
                else shareLink()
            }.create()
        list.addView(label("Recherche sur le réseau…", 15, muted))
        dialog.show()
        dialog.window?.setBackgroundDrawable(shape(ground, 24, border))
        fun populate() {
            if (!dialog.isShowing) return
            list.removeAllViews()
            if (pcPlayers.isEmpty()) {
                list.addView(label("Aucun PC détecté. Ouvrez Pluxy sur Windows.", 15, muted))
            }
            for (pc in pcPlayers.sortedByDescending { pcPreferences.contains(it.id) }) {
                val row = deviceRow("Ordinateur", pc.name, "Pluxy · Wi-Fi") {
                    dialog.dismiss()
                    connectPc(pc)
                }
                val star = compactButton("☆") {}
                fun updateStar() {
                    val saved = pcPreferences.contains(pc.id)
                    star.text = if (saved) "★" else "☆"
                    star.contentDescription = if (saved) "Retirer ${pc.name} des favoris" else "Épingler ${pc.name}"
                }
                updateStar()
                star.setOnClickListener {
                    val edit = pcPreferences.edit()
                    if (pcPreferences.contains(pc.id)) edit.remove(pc.id) else edit.putString(pc.id, pc.name)
                    edit.apply()
                    updateStar()
                }
                row.addView(star, dp(48), dp(48))
                list.addView(row, -1, -2)
                gap(list, 8)
            }
            val listeners = BroadcastService.wifiListeners
            if (listeners.isNotEmpty()) {
                gap(list, 8)
                list.addView(label("En écoute", 15, accent, "sans-serif-medium"))
                gap(list, 8)
                for (listener in listeners) {
                    list.addView(deviceRow(listener.kind, listener.kind, listener.address), -1, -2)
                    gap(list, 8)
                }
            }
        }
        searchPcs(::populate)
        val refresh = object : Runnable {
            private var last = BroadcastService.wifiListeners
            override fun run() {
                if (!dialog.isShowing) return
                val current = BroadcastService.wifiListeners
                if (last != current) { last = current; populate() }
                handler.postDelayed(this, 1000)
            }
        }
        handler.postDelayed(refresh, 1000)
        dialog.setOnDismissListener { handler.removeCallbacks(refresh) }
    }

    private fun addFavorites() {
        gap(body, 17)
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(label("Favoris de diffusion", 22, paper, "serif").apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(compactButton("☆") { editFavorite() }.apply {
            textSize = 23f
            contentDescription = "Nouveau favori de diffusion"
        }, dp(48), dp(48))
        body.addView(heading)
        gap(body, 8)
        favoriteRows = column()
        body.addView(favoriteRows, -1, -2)
        renderFavorites()
    }

    private fun renderFavorites() {
        favoriteRows.removeAllViews()
        for (favorite in favorites.all()) {
            val destinations = favorite.pcs.map { it.name } + listOfNotNull(favorite.cast?.name,
                "Bluetooth".takeIf { favorite.bluetooth })
            val row = deviceRow("Favori", favorite.name, if (favorite.id == runningFavorite?.id) favoriteDisplay else destinations.joinToString(" · ")) { playFavorite(favorite) }
            row.background = pressable(0xff293c30.toInt(), 15, border)
            row.addView(compactButton("⋯") { editFavorite(favorite) }.apply {
                contentDescription = "Modifier ${favorite.name}"
                textSize = 23f
            }, dp(48), dp(48))
            favoriteRows.addView(row, -1, -2)
            gap(favoriteRows, 8)
        }
    }

    private fun castDestination(route: MediaRouter.RouteInfo): Destination? =
        route.extras?.let(CastDevice::getFromBundle)?.let { Destination(it.deviceId, it.friendlyName) }

    private fun selectedCast() = if (castAvailable) castDestination(mediaRouter.selectedRoute) else null

    private fun castRoutes(): List<MediaRouter.RouteInfo> {
        val selector = BroadcastService.castContext?.mergedSelector ?: return emptyList()
        return mediaRouter.routes.filter { it.isEnabled && it.matchesSelector(selector) && castDestination(it) != null }
    }

    private fun chooseCast(onPicked: (Destination?) -> Unit) {
        val list = column().apply { setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val dialog = AlertDialog.Builder(this).setTitle("Choisir une destination Cast")
            .setView(ScrollView(this).apply { addView(list) })
            .setNeutralButton("Sans Cast") { _, _ -> onPicked(null) }
            .setNegativeButton("Fermer", null).create()
        fun populate() {
            list.removeAllViews()
            val choices = castRoutes().mapNotNull(::castDestination).distinctBy { it.id }
            if (choices.isEmpty()) list.addView(label("Aucun récepteur Cast disponible.", 15, muted))
            for (item in choices) {
                list.addView(deviceRow("Cast", item.name, "Google Cast") { onPicked(item); dialog.dismiss() })
                gap(list, 8)
            }
        }
        val callback = object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, info: MediaRouter.RouteInfo) = populate()
            override fun onRouteChanged(router: MediaRouter, info: MediaRouter.RouteInfo) = populate()
            override fun onRouteRemoved(router: MediaRouter, info: MediaRouter.RouteInfo) = populate()
        }
        dialog.setOnDismissListener { mediaRouter.removeCallback(callback) }
        dialog.show()
        dialog.window?.setBackgroundDrawable(shape(ground, 24, border))
        BroadcastService.castContext?.mergedSelector?.let {
            mediaRouter.addCallback(it, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        }
        populate()
    }

    private fun editFavorite(previous: Favorite? = null) {
        val panel = column().apply { setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val name = EditText(this).apply {
            hint = "Nom du favori"
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(48))
            setText(previous?.name.orEmpty())
        }
        panel.addView(name, -1, -2)
        gap(panel, 12)
        val pcs = previous?.pcs.orEmpty().associateByTo(linkedMapOf()) { it.id }
        var cast = previous?.cast ?: selectedCast().takeIf { previous == null }
        val pcButton = compactButton("Choisir des PC") {}
        fun updatePcs() { pcButton.text = pcs.values.joinToString(" · ") { it.name }.ifEmpty { "Choisir des PC" } }
        pcButton.setOnClickListener {
            val choices = (pcPlayers.map { Destination(it.id, it.name) } + pcs.values +
                pcPreferences.all.entries.map { Destination(it.key, it.value.toString()) }).distinctBy { it.id }
            if (choices.isEmpty()) {
                searchPcs { if (pcPlayers.isNotEmpty()) pcButton.performClick()
                    else Toast.makeText(this, "Aucun PC détecté.", Toast.LENGTH_SHORT).show() }
                return@setOnClickListener
            }
            val checked = BooleanArray(choices.size) { pcs.containsKey(choices[it].id) }
            AlertDialog.Builder(this).setTitle("Ordinateurs")
                .setMultiChoiceItems(choices.map { it.name }.toTypedArray(), checked) { _, i, value -> checked[i] = value }
                .setNegativeButton("Annuler", null)
                .setPositiveButton("Valider") { _, _ ->
                    pcs.clear()
                    choices.forEachIndexed { index, item -> if (checked[index]) pcs[item.id] = item }
                    updatePcs()
                }.show()
        }
        updatePcs()
        panel.addView(pcButton, -1, -2)
        gap(panel, 8)
        val castButton = compactButton(cast?.name ?: "Choisir un Cast") {}
        castButton.setOnClickListener { chooseCast { cast = it; castButton.text = it?.name ?: "Choisir un Cast" } }
        panel.addView(castButton, -1, -2)
        gap(panel, 8)
        var useBluetooth = previous?.bluetooth == true
        val routeName = getSystemService(AudioManager::class.java).bluetoothMediaOutputs()
            .firstOrNull()?.productName?.toString() ?: "Sortie Bluetooth active"
        val btButton = compactButton(if (useBluetooth) routeName else "Choisir un Bluetooth") {}
        btButton.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Sortie Bluetooth")
                .setItems(arrayOf(routeName, "Sans Bluetooth")) { _, choice ->
                    useBluetooth = choice == 0
                    btButton.text = if (useBluetooth) routeName else "Choisir un Bluetooth"
                }.show()
        }
        val btRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        btRow.addView(btButton, LinearLayout.LayoutParams(0, -2, 1f))
        btRow.addView(bluetoothInfoButton(), dp(48), dp(48))
        panel.addView(btRow, -1, -2)
        val dialog = AlertDialog.Builder(this).setTitle(if (previous == null) "Nouveau favori" else "Modifier le favori")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Enregistrer", null).apply {
                if (previous != null) setNeutralButton("Supprimer", null)
            }.create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(shape(ground, 24, border))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title = name.text.toString().trim()
            if (title.isEmpty()) { name.error = "Donnez un nom au favori."; return@setOnClickListener }
            if (pcs.isEmpty() && cast == null && !useBluetooth) {
                Toast.makeText(this, "Choisissez une destination.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val updated = Favorite(name = title, pcs = pcs.values.toList(), cast = cast, bluetooth = useBluetooth)
            favorites.save(if (previous == null) favorites.all() + updated
                else favorites.all().map { if (it.id == previous.id) updated.copy(id = previous.id) else it })
            renderFavorites()
            dialog.dismiss()
        }
        if (previous != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            AlertDialog.Builder(this).setTitle("Supprimer ${previous.name} ?").setNegativeButton("Annuler", null)
                .setPositiveButton("Supprimer") { _, _ ->
                    favorites.save(favorites.all().filterNot { it.id == previous.id })
                    renderFavorites()
                    dialog.dismiss()
                }.show()
        }
    }

    private fun playFavorite(favorite: Favorite) {
        if (awaitingConsent || pendingFavorite != null) return
        favoriteJob?.cancel()
        runningFavorite = favorite
        connectionStarted = SystemClock.elapsedRealtime()
        favoriteReport = ""
        favoriteDisplay = "Connexion en cours…"
        renderFavorites()
        if (BroadcastService.url.isNotEmpty()) {
            startService(profileIntent(favorite).setAction(BroadcastService.PROFILE))
            connectFavorite(favorite, BroadcastService.url)
        } else {
            pendingFavorite = favorite
            startCapture()
        }
    }

    private fun profileIntent(favorite: Favorite) = Intent(this, BroadcastService::class.java)
        .putExtra(BroadcastService.PROFILE_CAST, favorite.cast?.id.orEmpty())
        .putExtra(BroadcastService.PROFILE_BLUETOOTH, favorite.bluetooth)

    private fun connectFavorite(favorite: Favorite, stream: String) {
        favoriteJob = lifecycleScope.launch {
            val castResult = async { connectCast(favorite.cast, stream) }
            val knownPcs = pcPlayers.toList()
            val reports = withContext(Dispatchers.IO) {
                if (favorite.pcs.isEmpty()) emptyList()
                else {
                    val online = knownPcs.associateBy { it.id }.toMutableMap()
                    if (favorite.pcs.any { it.id !in online }) online.putAll(runCatching { pcDiscovery.find() }.getOrDefault(emptyList()).associateBy { it.id })
                    favorite.pcs.map { target ->
                        currentCoroutineContext().ensureActive()
                        if (stream != BroadcastService.url) return@map "Direct arrêté"
                        val pc = online[target.id] ?: return@map "${target.name} hors ligne"
                        runCatching { sendPc(pc, stream) }.getOrDefault("${target.name} indisponible")
                    }.distinct()
                }
            }.toMutableList()
            castResult.await()?.let(reports::add)
            if (favorite.bluetooth && getSystemService(AudioManager::class.java).bluetoothMediaOutputs().isEmpty())
                reports.add("Bluetooth non connecté")
            favoriteReport = reports.filterNot { it.startsWith("Lecture lancée") }.joinToString(" · ")

        }
    }

    private suspend fun connectCast(target: Destination?, stream: String): String? {
        target ?: return null
        val deadline = SystemClock.elapsedRealtime() + 3000
        while (!castChecked && SystemClock.elapsedRealtime() < deadline) delay(100)
        val selector = BroadcastService.castContext?.mergedSelector ?: return "${target.name} indisponible"
        val callback = object : MediaRouter.Callback() {}
        mediaRouter.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        try {
            var selected = false
            repeat(40) {
                if (stream != BroadcastService.url) return null
                val connected = BroadcastService.castContext?.sessionManager?.currentCastSession
                if (connected?.isConnected == true && connected.castDevice?.deviceId == target.id) return null
                if (!selected) castRoutes().firstOrNull { castDestination(it)?.id == target.id }?.let {
                    selected = runCatching { mediaRouter.selectRoute(it) }.isSuccess
                }
                delay(250)
            }
            return "${target.name} indisponible"
        } finally { mediaRouter.removeCallback(callback) }
    }

    private fun connectPc(pc: PcDiscovery.Player) {
        if (BroadcastService.url.isNotEmpty()) offerPc(pc)
        else playFavorite(Favorite(name = pc.name, pcs = listOf(Destination(pc.id, pc.name)),
            cast = selectedCast(), bluetooth = false))
    }

    private fun sendPc(pc: PcDiscovery.Player, url: String): String {
        if (pc.signedOffers) BroadcastService.allowPcVolume(url, pc.id, pc.name)
        return pcDiscovery.offer(pc, url)
    }

    private fun offerPc(pc: PcDiscovery.Player) {
        val url = BroadcastService.url
        if (url.isEmpty()) {
            Toast.makeText(this, "Lancez le direct pour envoyer le son.", Toast.LENGTH_SHORT).show()
            return
        }
        pcWorker.execute {
            val result = runCatching { sendPc(pc, url) }.getOrDefault("Envoi impossible")
            handler.post { if (!isDestroyed) Toast.makeText(this, result, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun showLocalOutput() {
        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    private fun refreshLocalOutput(now: Long) {
        if (now < nextOutputCheck) return
        nextOutputCheck = now + 1000
        val bluetooth = getSystemService(AudioManager::class.java).bluetoothMediaOutputs()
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
        val volumeLabel = label("Volume général", 19, paper, "sans-serif-medium").apply { isAccessibilityHeading = true }
        volumeValue = label("100 %", 14, accent, "monospace")
        header.addView(volumeLabel, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(volumeValue)
        card.addView(header)
        volumeSlider = SeekBar(this).apply {
            max = 100
            progress = 100
            keyProgressIncrement = 5
            styleSlider()
            contentDescription = "Volume général"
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
        card.addView(volumeControl(volumeSlider, "general") { level ->
            pendingVolume = level
            sendVolume.run()
        })
        groupPanel = column().apply { background = shape(ground, 14); setPadding(dp(16), dp(10), dp(8), dp(4)) }
        groupStatus = label("", 13, muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        groupPanel.addView(label("Enceintes du groupe", 13, muted, "sans-serif-medium"))
        groupPanel.addView(groupStatus)
        memberList = column()
        groupPanel.addView(memberList, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        syncButton = Button(this).apply {
            text = "Calibrer au micro"
            isAllCaps = false
            setTextColor(accent)
            minimumHeight = dp(48)
            background = pressable(panel, 12, border)
            setOnClickListener { showCalibration() }
        }
        mixer = column()
        mixerButton = compactButton("Volumes par sortie") { mixerExpanded = !mixerExpanded; render() }
        card.addView(mixerButton, -1, dp(48))
        card.addView(mixer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        card.addView(syncButton, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        })

        gap(card, 8)
        parent.addView(card, -1, -2)
    }

    private fun volumeControl(bar: SeekBar, key: String, change: (Int) -> Unit): LinearLayout {
        val prefs = getSharedPreferences("mute_restore", MODE_PRIVATE)
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(bar, LinearLayout.LayoutParams(0, dp(48), 1f))
        val mute = ImageButton(this).apply {
            background = null
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(15), dp(15), dp(15), dp(15))
            setColorFilter(bar.progressTintList?.defaultColor ?: accent)
            setOnClickListener {
                val current = bar.progress
                if (current > 0) prefs.edit().putInt(key, current).apply()
                change(if (current > 0) 0 else prefs.getInt(key, 35))
            }
        }
        row.addView(mute, dp(48), dp(48))
        val observer = android.view.ViewTreeObserver.OnPreDrawListener {
            val silent = bar.progress == 0
            if (mute.tag != silent) {
                mute.tag = silent
                mute.setImageResource(if (silent) R.drawable.muted else android.R.drawable.ic_lock_silent_mode_off)
                mute.contentDescription = (if (silent) "Rétablir" else "Couper") + " · " + bar.contentDescription
            }
            mute.isEnabled = bar.isEnabled
            true
        }
        row.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnPreDrawListener(observer) }
            override fun onViewDetachedFromWindow(v: View) { if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnPreDrawListener(observer) }
        })
        return row
    }

    private val castTint = FloatingControls.CAST_TINT
    private val bluetoothTint = FloatingControls.BLUETOOTH_TINT
    private val pcTint = FloatingControls.PC_TINT
    private val phoneTint = 0xffe6cc9d.toInt()

    private fun showMixer() {
        val content = mixer
        content.removeAllViews()
        volumeRefresh.clear()
        fun output(name: String, tint: Int, read: () -> Int, onVolume: (Int) -> Unit) {
            val tile = column().apply {
                background = shape(ground, 14)
                setPadding(dp(13), dp(10), dp(7), dp(3))
            }
            content.addView(tile, -1, -2)
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(label(name, 16, tint, "sans-serif-medium"), LinearLayout.LayoutParams(0, -2, 1f))
            val initial = read()
            val value = label("$initial %", 14, tint)
            row.addView(value)
            tile.addView(row)
            val bar = SeekBar(this).apply {
                max = 100
                progress = initial
                keyProgressIncrement = 5
                contentDescription = name
                styleSlider(tint)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            value.showText("$progress %")
                            onVolume(progress)
                        }
                    }
                })
            }
            volumeRefresh.add { if (!bar.isPressed) { val current = read(); bar.progress = current; value.showText("$current %") } }
            tile.addView(volumeControl(bar, name) { level ->
                bar.progress = level
                value.text = "$level %"
                onVolume(level)
            })
            gap(content, 12)
        }
        fun serviceVolume(action: String, percent: Int) {
            if (BroadcastService.active) startService(Intent(this@Studio, BroadcastService::class.java)
                .setAction(action).putExtra(BroadcastService.VOLUME_PERCENT, percent))
        }
        BroadcastService.castVolumePercent?.let { volume ->
            output(selectedCast()?.name ?: "Google Cast", castTint, { BroadcastService.castVolumePercent ?: volume }) { serviceVolume(BroadcastService.SET_CAST_VOLUME, it) }
        }
        (groupPanel.parent as? android.view.ViewGroup)?.removeView(groupPanel)
        content.addView(groupPanel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        renderGroup(BroadcastService.castGroup)
        val bluetooth = getSystemService(AudioManager::class.java).bluetoothMediaOutputs()
        if (bluetooth.isNotEmpty())
            output(bluetooth.joinToString(" · ") { it.productName.toString() }, bluetoothTint, { if (BroadcastService.localAudioMuted) 0 else outputLevels.get("bluetooth") }) {
                serviceVolume(BroadcastService.SET_BLUETOOTH_VOLUME, it)
            }
        else {
            val audio = getSystemService(AudioManager::class.java)
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            output("Téléphone", phoneTint, { audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max }) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (it * max + 50) / 100, 0)
            }
        }
        for (pc in pcPlayers.filter { it.signedOffers }) {
            output(pc.name, pcTint, { outputLevels.get(pc.id) }) { outputLevels.set(pc.id, it) }
        }
        if (content.childCount == 0) content.addView(label("Aucune sortie disponible.", 15, muted))

    }

    private fun showCalibration() {
        val stream = BroadcastService.calibrationStream() ?: return
        val audio = getSystemService(AudioManager::class.java)
        val castId = selectedCast()?.id
        val targets = buildList {
            if (BroadcastService.casting.startsWith("Lecture sur ")) selectedCast()?.let {
                add(AcousticCalibration.Target(it.name, AcousticCalibration.Kind.CAST, delayMs = BroadcastService.castDelaySegments * BroadcastService.castDelayStepMs))
            }
            if (!BroadcastService.localAudioMuted) audio.bluetoothMediaOutputs().firstOrNull()?.let {
                add(AcousticCalibration.Target(it.productName.toString(), AcousticCalibration.Kind.BLUETOOTH, device = it))
            }
            val names = pcPlayers.associate { it.id to it.name }
            val saved = pcPreferences.all.mapValues { it.value.toString() }
            stream.activePcIds().sortedBy { names[it] ?: saved[it] ?: it }.forEach { id ->
                add(AcousticCalibration.Target(names[id] ?: saved[id] ?: "PC Wi-Fi",
                    AcousticCalibration.Kind.PC, id, outputLevels.delay(id) ?: 0))
            }
        }
        val body = column().apply { setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val status = label(if (targets.isEmpty()) "Connectez une sortie et lancez la lecture du direct."
            else "Mettez la musique en pause et placez le téléphone à votre point d’écoute.", 15, muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        body.addView(status)
        gap(body, 12)
        val rows = column()
        body.addView(rows)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = targets.size * 2
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(accent)
            contentDescription = "Progression de la calibration"
        }
        body.addView(progress, -1, dp(8))
        val kinds = mapOf(AcousticCalibration.Kind.CAST to "Cast",
            AcousticCalibration.Kind.BLUETOOTH to "Bluetooth", AcousticCalibration.Kind.PC to "Ordinateur")
        val readings = mutableMapOf<AcousticCalibration.Target, AcousticCalibration.Reading>()
        val dialog = AlertDialog.Builder(this).setTitle("Calibration au micro")
            .setView(ScrollView(this).apply { addView(body) })
            .setNegativeButton("Fermer", null)
            .setNeutralButton("Réglage manuel") { _, _ -> showSyncSettings(targets) }
            .setPositiveButton("Calibrer tout", null).create()
        dialog.setOnDismissListener { calibrationJob?.cancel() }
        dialog.show()
        dialog.window?.setBackgroundDrawable(shape(ground, 24, border))
        val auto = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val manual = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        var busy = false
        var testing: AcousticCalibration.Target? = null
        var pass = 0
        lateinit var start: (List<AcousticCalibration.Target>) -> Unit
        fun renderRows() {
            auto.isEnabled = !busy && targets.size >= 2
            manual.isEnabled = !busy
            rows.removeAllViews()
            for (target in targets) {
                val r = readings[target]
                val detail = when {
                    target == testing -> if (pass == 3) "Vérification supplémentaire" else "Micro actif · mesure $pass/2"
                    r == null -> if (busy) "En attente" else "Toucher pour tester"
                    r.latency == null -> "Son non confirmé · retester"
                    else -> "${r.latency} ms mesurés"
                }
                val click: (() -> Unit)? = if (busy) null else ({ start(listOf(target)) })
                rows.addView(deviceRow(kinds.getValue(target.kind), target.name, detail, click))
                gap(rows, 8)
            }
        }
        start = runTests@{ chosen ->
            if (busy || BroadcastService.calibrationStream() !== stream) return@runTests
            busy = true
            chosen.forEach { readings.remove(it) }
            renderRows()
            progress.max = chosen.size * 2
            progress.progress = 0
            progress.visibility = View.VISIBLE
            dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            calibrationJob = lifecycleScope.launch {
                try {
                    val engine = AcousticCalibration(this@Studio, stream)
                    suspend fun scan(verify: Boolean, subset: List<AcousticCalibration.Target> = chosen) {
                        val measured = subset.map { original ->
                            when (original.kind) {
                                AcousticCalibration.Kind.PC -> original.copy(delayMs = outputLevels.delay(requireNotNull(original.id)) ?: 0)
                                AcousticCalibration.Kind.CAST -> original.copy(delayMs = BroadcastService.castDelaySegments * BroadcastService.castDelayStepMs)
                                else -> original
                            }
                        }
                        val gathered = mutableListOf<AcousticCalibration.Reading>()
                        engine.measure(measured, { target, test ->
                            handler.post {
                                if (dialog.isShowing) {
                                    val index = measured.indexOf(target)
                                    testing = subset[index]
                                    pass = test
                                    progress.progress = index * 2 + minOf(test, 2) - 1
                                    status.text = (if (verify) "Vérification · " else "Mesure · ") + target.name
                                    renderRows()
                                }
                            }
                        }, gathered::add)
                        subset.zip(gathered).forEach { (target, reading) -> readings[target] = reading }
                    }
                    val castAndPc = chosen.any { it.kind == AcousticCalibration.Kind.CAST } &&
                        chosen.any { it.kind == AcousticCalibration.Kind.PC }
                    val adjustable = if (castAndPc) chosen.filter { it.kind != AcousticCalibration.Kind.BLUETOOTH } else chosen
                    scan(false)
                    if (chosen.size == 1) {
                        status.text = "Mesure individuelle terminée."
                    } else if (adjustable.any { readings[it]?.latency == null }) {
                        status.text = "Mesure incomplète. Relancez la calibration au point d’écoute."
                    } else {
                        val group = chosen.firstOrNull { it.kind == AcousticCalibration.Kind.CAST }
                        val local = chosen.firstOrNull { it.kind == AcousticCalibration.Kind.BLUETOOTH }
                        fun ensureRoutes() {
                            check(BroadcastService.calibrationStream() === stream) { "Direct interrompu." }
                            check(group == null || (selectedCast()?.id == castId &&
                                BroadcastService.casting.startsWith("Lecture sur "))) { "Destination Cast modifiée." }
                            check(local == null || (!BroadcastService.localAudioMuted &&
                                audio.bluetoothMediaOutputs().any { it.id == local.device?.id })) { "Sortie Bluetooth modifiée." }
                            val online = stream.activePcIds()
                            check(chosen.none { it.kind == AcousticCalibration.Kind.PC && it.id !in online }) { "Un PC a quitté le direct." }
                        }
                        ensureRoutes()
                        if (!castAndPc && group != null && local != null) {
                            var stalled = 0
                            for (attempt in 1..5) {
                                val before = requireNotNull(readings[group]?.latency)
                                val gap = before - requireNotNull(readings[local]?.latency)
                                val trim = (gap - 35).coerceAtMost(if (stalled == 0) 900 else 240)
                                if (!stream.trimCastQueue(trim)) break
                                status.text = "Ajustement du tampon Cast"
                                delay(trim.toLong() + 1800)
                                scan(true, listOf(group))
                                val after = checkNotNull(readings[group]?.latency) { "Son Cast non confirmé après ajustement." }
                                stalled = if (before - after < 80) stalled + 1 else 0
                                if (stalled >= 2 || after > before + 250) break
                            }
                        }
                        for (attempt in 1..4) {
                            ensureRoutes()
                            val current = adjustable.map { readings.getValue(it) }
                            if (current.any { it.latency == null }) break
                            val changes = AcousticCalibration.compare(current, BroadcastService.castDelayStepMs).filter { it.correction != null }
                            if (changes.isEmpty()) break
                            for (r in changes) {
                                val delayMs = requireNotNull(r.correction)
                                when (r.target.kind) {
                                    AcousticCalibration.Kind.PC -> outputLevels.setDelay(requireNotNull(r.target.id), delayMs)
                                    AcousticCalibration.Kind.CAST -> startService(Intent(this@Studio, BroadcastService::class.java)
                                        .setAction(BroadcastService.SET_CAST_DELAY)
                                        .putExtra(BroadcastService.CAST_DELAY_SEGMENTS, delayMs / BroadcastService.castDelayStepMs))
                                    else -> Unit
                                }
                            }
                            status.text = "Réglages appliqués · stabilisation"
                            delay(2200)
                            val cast = changes.firstOrNull { it.target.kind == AcousticCalibration.Kind.CAST }
                            if (cast != null) {
                                check(kotlinx.coroutines.withTimeoutOrNull(45000) {
                                    while (BroadcastService.castDelaySegments * BroadcastService.castDelayStepMs != cast.correction ||
                                        !BroadcastService.casting.startsWith("Lecture sur ")) delay(300)
                                    true
                                } == true) { "Le Cast n’a pas repris la lecture." }
                            }
                            scan(true, adjustable)
                        }
                        ensureRoutes()
                        val arrivals = adjustable.mapNotNull { readings[it]?.latency }
                        status.text = when {
                            arrivals.size != adjustable.size -> "Vérification incomplète au micro."
                            castAndPc -> "Cast et PC · écart mesuré ${arrivals.max() - arrivals.min()} ms"
                            arrivals.max() - arrivals.min() <= 35 -> "Sorties alignées · écart mesuré ${arrivals.max() - arrivals.min()} ms"
                            chosen.any { it.kind == AcousticCalibration.Kind.BLUETOOTH } ->
                                "Écart mesuré ${arrivals.max() - arrivals.min()} ms · Bluetooth piloté par Android."
                            else -> "Écart résiduel au micro · ${arrivals.max() - arrivals.min()} ms"
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    status.text = error.localizedMessage ?: "Calibration interrompue."
                } finally {
                    busy = false
                    testing = null
                    stream.cancelTone()
                    dialog.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    progress.visibility = View.GONE
                    if (dialog.isShowing) renderRows()
                }
            }
        }
        renderRows()
        auto.setOnClickListener { start(targets) }
    }

    private fun signedMs(value: Int) = if (value > 0) "+$value ms" else "$value ms"

    private fun showSyncSettings(targets: List<AcousticCalibration.Target>) {
        val stream = BroadcastService.calibrationStream() ?: return
        val castId = selectedCast()?.id
        val castStep = BroadcastService.castDelayStepMs
        val content = column().apply { setPadding(dp(24), dp(12), dp(24), dp(12)) }
        val fields = linkedMapOf<AcousticCalibration.Target, EditText>()
        for (target in targets) {
            content.addView(label(target.name, 16, paper, "sans-serif-medium"))
            if (target.kind == AcousticCalibration.Kind.BLUETOOTH) {
                content.addView(label("Délai piloté par Android", 14, muted))
            } else {
                val field = EditText(this).apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
                    setSingleLine()
                    hint = "0 ms"
                    contentDescription = "Décalage en millisecondes pour ${target.name}"
                    val current = if (target.kind == AcousticCalibration.Kind.CAST)
                        BroadcastService.castDelaySegments * castStep
                    else outputLevels.delay(requireNotNull(target.id)) ?: 0
                    setText(current.toString())
                }
                fields[target] = field
                content.addView(field, -1, -2)
            }
            gap(content, 12)
        }
        val cast = fields.keys.firstOrNull { it.kind == AcousticCalibration.Kind.CAST }
        val pcs = fields.keys.filter { it.kind == AcousticCalibration.Kind.PC }
        val hint = when {
            fields.isEmpty() -> "Lancez la lecture sur le Cast ou sur un PC."
            cast != null -> "Saisissez des valeurs en ms. Une avance peut retarder les autres sorties réglables. Le Cast applique des paliers de $castStep ms."
            else -> "Saisissez des valeurs en ms. Le lecteur PC peut avancer jusqu’à 75 ms."
        }
        val rangeMessage = label(hint, 14, muted)
        content.addView(rangeMessage)
        val dialog = AlertDialog.Builder(this).setTitle("Synchronisation manuelle")
            .setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton("Fermer", null)
            .setPositiveButton("Appliquer", null).show()
        dialog.window?.setBackgroundDrawable(shape(ground, 24, border))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            isEnabled = fields.isNotEmpty()
            setOnClickListener {
                if (BroadcastService.calibrationStream() !== stream ||
                    (cast != null && selectedCast()?.id != castId) ||
                    pcs.any { it.id !in stream.activePcIds() }) {
                    dialog.dismiss()
                    message("Synchronisation", "Les sorties ont changé. Ouvrez à nouveau le réglage.")
                    return@setOnClickListener
                }
                val requested = fields.mapValues { (_, field) ->
                    val delay = field.text.toString().trim().toIntOrNull()
                    if (delay == null || delay !in -60000..60000) {
                        field.error = "Saisissez une valeur entre −60 000 et 60 000 ms."
                        return@setOnClickListener
                    }
                    delay
                }
                val castRequest = cast?.let(requested::getValue)
                val shift = maxOf(0, -(castRequest ?: 0),
                    pcs.maxOfOrNull { -75 - requested.getValue(it) } ?: 0)
                val shiftedCast = castRequest?.plus(shift)
                val segments = shiftedCast?.let { (it + castStep / 2) / castStep }
                val applied = requested.mapValues { (target, delay) ->
                    if (target == cast) requireNotNull(segments) * castStep else delay + shift
                }
                if ((segments ?: 0) > LiveStream.MAX_DELAY_SEGMENTS ||
                    pcs.any { applied.getValue(it) > 60000 } || (fields.size == 1 && shift > 0)) {
                    rangeMessage.text = "Décalage hors plage pour les sorties connectées."
                    return@setOnClickListener
                }
                pcs.forEach { outputLevels.setDelay(requireNotNull(it.id), applied.getValue(it)) }
                if (segments != null && segments != BroadcastService.castDelaySegments) {
                    startService(Intent(this@Studio, BroadcastService::class.java)
                        .setAction(BroadcastService.SET_CAST_DELAY)
                        .putExtra(BroadcastService.CAST_DELAY_SEGMENTS, segments))
                }
                dialog.dismiss()
                message("Réglages appliqués", applied.entries.joinToString("\n") { (target, delay) ->
                    "${target.name} · ${signedMs(delay)}"
                })
            }
        }
    }

    private fun SeekBar.styleSlider(tint: Int = accent) {
        val colors = ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(0xff627a6c.toInt(), tint))
        progressTintList = colors
        thumbTintList = colors
        progressBackgroundTintList = ColorStateList.valueOf(border)
    }

    private fun renderGroup(group: CastGroupMixer.State?) {
        val expanded = group != null && groupPanel.parent != null
        groupPanel.visibility = if (expanded) View.VISIBLE else View.GONE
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
        private val value = label("", 14, castTint, "monospace")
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
            styleSlider(castTint)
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
            if (memberList.childCount > 0) gap(memberList, 10)
            memberList.addView(header, -1, -2)
            memberList.addView(volumeControl(slider, id) { level ->
                slider.progress = level
                value.text = "$level %"
                pending = level
                send.run()
            })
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

    private fun bluetoothInfoButton() = compactButton("ⓘ") {
        message("Synchronisation Bluetooth",
            "Vous pouvez écouter sur le Bluetooth, le Cast et le PC ensemble. Une synchronisation précise est peu probable : Android envoie directement le son des autres applis en Bluetooth. Pluxy peut ajuster le Cast et le PC.")
    }.apply {
        contentDescription = "Informations sur la synchronisation Bluetooth"
        setPadding(0, 0, 0, 0)
        background = pressable(panel, 24, panel)
        setTextColor(muted)
    }

    private fun destination(title: String, icon: View, bluetoothInfo: Boolean = false, click: () -> Unit): TextView {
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
        if (bluetoothInfo) row.addView(bluetoothInfoButton(), dp(48), dp(48))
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
            .setNegativeButton("Options") { _, _ -> showOptions() }
            .setNeutralButton("Mises à jour") { _, _ -> openUpdates() }
            .setPositiveButton("Compris", null).show()
    }

    private fun showOptions() {
        AlertDialog.Builder(this).setTitle("Options")
            .setMultiChoiceItems(arrayOf("Menu flottant pendant le direct"),
                booleanArrayOf(FloatingControls.enabled(this))) { _, _, enabled ->
                FloatingControls.setEnabled(this, enabled)
                if (enabled && !Settings.canDrawOverlays(this)) {
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:$packageName")))
                    } catch (_: android.content.ActivityNotFoundException) {
                        Toast.makeText(this, "Autorisez la superposition dans les paramètres Android.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setPositiveButton("Fermer", null).show()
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
    private fun startCapture() {
        if (awaitingConsent) return
        awaitingConsent = true
        authorize()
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
        else {
            awaitingConsent = false
            pendingFavorite = null
            localMessage = "Autorisez l’audio dans les paramètres de l’application pour lancer le direct."
        }
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode != 2) return
        awaitingConsent = false
        if (resultCode == RESULT_OK && data != null) {
            captureDeadline = SystemClock.elapsedRealtime() + 20000
            val start = pendingFavorite?.let(::profileIntent) ?: Intent(this, BroadcastService::class.java)
            startForegroundService(start.putExtra("consent", data))
        } else {
            pendingFavorite = null
            localMessage = "Capture annulée. Vous pouvez relancer le direct."
        }
    }
    private fun TextView.showText(value: String) { if (text.toString() != value) text = value }

    private fun render() {
        val live = BroadcastService.active
        val launch = pendingFavorite
        if (!awaitingConsent && launch != null) {
            val stream = BroadcastService.url
            if (stream.isNotEmpty()) {
                pendingFavorite = null
                connectFavorite(launch, stream)
            } else if (SystemClock.elapsedRealtime() >= captureDeadline) pendingFavorite = null
        }
        runningFavorite?.let { favorite ->
            val btReady = !favorite.bluetooth || getSystemService(AudioManager::class.java).bluetoothMediaOutputs().isNotEmpty()
            val pcReady = BroadcastService.calibrationStream()?.activePcIds().orEmpty()
            val castReady = favorite.cast == null || (selectedCast()?.id == favorite.cast.id && BroadcastService.casting.startsWith("Lecture sur "))
            val state = when {
                !live && !awaitingConsent && pendingFavorite == null -> { runningFavorite = null; "" }
                live && btReady && castReady && favorite.pcs.all { it.id in pcReady } -> "En direct · appareils connectés"
                favoriteReport.isNotBlank() -> favoriteReport
                SystemClock.elapsedRealtime() - connectionStarted > 30000 -> "En attente · " + (favorite.pcs.filter { it.id !in pcReady }.map { it.name } + listOfNotNull(favorite.cast?.name?.takeUnless { castReady }, "Bluetooth".takeUnless { btReady })).joinToString(" · ")
                else -> "Connexion en cours…"
            }
            if (state != favoriteDisplay) { favoriteDisplay = state; renderFavorites() }
        }
        val volume = BroadcastService.gainPercent
        val group = BroadcastService.castGroup
        volumeSlider.isEnabled = live
        mixer.visibility = if (live && mixerExpanded) View.VISIBLE else View.GONE
        mixerButton.showText(if (mixerExpanded) "Volumes par sortie   ▴" else "Volumes par sortie   ▾")
        if (live && mixerExpanded) {
            val key = listOf(selectedCast()?.id, BroadcastService.castVolumePercent != null, localOutputLabel.text,
                pcPlayers.filter { it.signedOffers }.map { it.id to it.name }).toString()
            if (key != mixerLayoutKey) { mixerLayoutKey = key; showMixer() }
            volumeRefresh.forEach { it() }
        } else mixerLayoutKey = ""
        mixerButton.visibility = if (live) View.VISIBLE else View.GONE
        syncButton.visibility = if (live) View.VISIBLE else View.GONE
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
            0 -> if (pcSearchRunning) "Recherche sur le réseau…" else "Rechercher un lecteur Pluxy"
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
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pendingFavorite", pendingFavorite?.id)
        outState.putBoolean("awaitingConsent", awaitingConsent)
        outState.putLong("captureDeadline", captureDeadline)
    }

    override fun onStart() { super.onStart(); nextOutputCheck = 0L; nextPcSearch = 0L; handler.post(update) }
    override fun onResume() { super.onResume(); checkUpdatesAutomatically() }
    override fun onStop() { calibrationJob?.cancel(); handler.removeCallbacks(update); super.onStop() }
    override fun onDestroy() { pcWorker.shutdown(); castWorker.shutdown(); super.onDestroy() }

    companion object {
        private var nextUpdateCheck = 0L
    }
}
