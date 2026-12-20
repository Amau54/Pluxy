package com.pluxy.onde

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.projection.*
import android.net.*
import android.os.*
import com.google.android.gms.cast.framework.*
import java.net.Inet4Address

class BroadcastService : Service() {
    companion object {
        const val PROFILE = "com.pluxy.onde.PROFILE"
        const val PROFILE_CAST = "profileCast"
        const val PROFILE_BLUETOOTH = "profileBluetooth"
        const val MANUAL_CAST = "com.pluxy.onde.MANUAL_CAST"
        const val STOP = "com.pluxy.onde.STOP"
        const val RETRY_CAST = "com.pluxy.onde.RETRY_CAST"
        const val LOWER_VOLUME = "com.pluxy.onde.LOWER_VOLUME"
        const val RAISE_VOLUME = "com.pluxy.onde.RAISE_VOLUME"
        const val SET_CAST_VOLUME = "com.pluxy.onde.SET_CAST_VOLUME"
        const val SET_BLUETOOTH_VOLUME = "com.pluxy.onde.SET_BLUETOOTH_VOLUME"
        const val SET_VOLUME = "com.pluxy.onde.SET_VOLUME"
        const val TOGGLE_LOCAL_AUDIO = "com.pluxy.onde.TOGGLE_LOCAL_AUDIO"
        const val SET_CAST_DELAY = "com.pluxy.onde.SET_CAST_DELAY"
        const val CAST_DELAY_SEGMENTS = "castDelaySegments"
        internal val castDelayStepMs: Int get() = if (calibrationStream()?.streamingSender != null) StreamingSender.STEP_MS else 1024
        internal var castDelaySegments = 0
            private set
        const val SET_MEMBER_VOLUME = "com.pluxy.onde.SET_MEMBER_VOLUME"
        const val MEMBER_ID = "memberId"
        const val VOLUME_PERCENT = "volumePercent"
        const val TOGGLE_MUTE = "com.pluxy.onde.TOGGLE_MUTE"
        const val MUTE = "com.pluxy.onde.MUTE"
        const val UNMUTE = "com.pluxy.onde.UNMUTE"
        @Volatile var gainPercent = 100; private set
        var localAudioMuted = false; private set
        @Volatile var castVolumePercent: Int? = null; private set
        internal var castGroup: CastGroupMixer.State? = null; private set
        @Volatile var signalAt = 0L; private set
        @Volatile var active = false; private set
        @Volatile var url = ""; private set
        @Volatile private var activeStream: LiveStream? = null

        internal fun calibrationStream() = activeStream

        internal fun allowPcVolume(stream: String, id: String, name: String) {
            activeStream?.takeIf { it.url == stream }?.let { it.pcNames[id] = name; it.allowVolume(id) }
        }

        @Volatile internal var wifiListeners = emptyList<LiveStream.Listener>()
            private set
        @Volatile var error = ""; private set
        @Volatile var level = 0f; private set
        @Volatile var since = 0L; private set
        @Volatile var casting = ""; private set
        var castInitialized = false
        val castContext: CastContext? get() = if (castInitialized) CastContext.getSharedInstance() else null
    }
    private val main = Handler(Looper.getMainLooper())
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private var savedLocalVolume: Int? = null
    @Volatile private var capturing = false
    private var stream: LiveStream? = null
    private var projection: MediaProjection? = null
    private var network: Network? = null
    private val sync by lazy { getSharedPreferences("cast_sync", MODE_PRIVATE) }
    private val cast = CastPlayback { sync.getInt(it, 0).coerceIn(0, LiveStream.MAX_DELAY_SEGMENTS) }
    private var profileCast: String? = null
    private var profileBluetooth = false
    private var profileOutputAvailable = false
    private val groupMixer by lazy { CastGroupMixer(this, main) }
    private var notification: BroadcastNotification? = null
    private var lastAudibleGain = 100
    private val levels by lazy { OutputLevels(this) }
    private var bluetoothEnabled = false
    private val ui by lazy { OndeStyle(this) }
    private val floatingControls by lazy {
        FloatingControls(this, onVolume = { handleMediaAction(SET_VOLUME, it) }, onStop = { stopSelf() })
    }

    private fun floatingOutputs(source: LiveStream) = buildList {
        castVolumePercent?.let { percent ->
            val device = castContext?.sessionManager?.currentCastSession?.castDevice
            add(FloatingControls.Output("cast", device?.friendlyName ?: "Google Cast", ui.cast, percent) {
                cast.setReceiverVolume(it)
                refreshCastVolume()
            })
        }
        castGroup?.members?.forEach { member ->
            add(FloatingControls.Output("cast:${member.id}", member.name, ui.cast,
                member.percent, member.available) { groupMixer.setMemberVolume(member.id, it) })
        }
        val bluetooth = audioManager.bluetoothMediaOutputs()
        if (bluetooth.isNotEmpty()) {
            val name = bluetooth.joinToString(" · ") { it.productName.toString() }
            add(FloatingControls.Output("bluetooth", name, ui.bluetooth,
                if (localAudioMuted) 0 else levels.get("bluetooth"), bluetoothEnabled) {
                levels.set("bluetooth", it)
                updateBluetoothVolume()
            })
        }
        val pcs = source.activePcIds().sortedBy { source.pcNames[it] ?: it }
        pcs.forEachIndexed { index, id ->
            add(FloatingControls.Output("pc:$id", source.pcNames[id] ?: "PC Wi-Fi ${index + 1}",
                ui.pc, levels.get(id)) { levels.set(id, it) })
        }
    }

    private val favorites by lazy { Favorites(this) }
    private var rememberedOutputs: Favorite? = null

    private fun rememberOutputs(source: LiveStream, session: CastSession?) {
        val castOutput = session?.castDevice?.takeIf { casting.startsWith("Lecture sur ") }
            ?.let { Destination(it.deviceId, it.friendlyName) }
        val pcs = source.activePcIds().sorted().map { Destination(it, source.pcNames[it] ?: "PC Wi-Fi") }
        val bluetooth = bluetoothEnabled
        if (castOutput == null && pcs.isEmpty() && !bluetooth) return
        val profile = Favorite("last-connected", "Dernières sorties", pcs, castOutput, bluetooth)
        if (profile != rememberedOutputs) {
            favorites.saveLastConnected(profile)
            rememberedOutputs = profile
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() { stopSelf() }
    }
    private val update = object : Runnable {
        override fun run() {
            val source = stream ?: return
            if (!capturing) return
            updateLocalOutput()
            wifiListeners = source.listeners()
            localAudioMuted = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
            if (getSystemService(ConnectivityManager::class.java).getNetworkCapabilities(network) == null) {
                fail("Réseau déconnecté. Reconnectez le téléphone puis relancez le direct.")
                return
            }
            if (source.ready) {
                val session = castContext?.sessionManager?.currentCastSession?.takeIf {
                    it.isConnected && (profileCast == null || profileCast == it.castDevice?.deviceId)
                }
                casting = cast.update(session, url)
                castDelaySegments = cast.delaySegments
                groupMixer.update(session?.castDevice)
                castGroup = groupMixer.state
                refreshCastVolume()
                rememberOutputs(source, session)
            }
            refreshNotification()
            floatingControls.update(gainPercent) { floatingOutputs(source) }
            main.postDelayed(this, 500)
        }
    }

    private fun fail(message: String) { error = message; stopSelf() }

    private fun updateLocalOutput(force: Boolean = false) {
        if (!profileBluetooth && !force) return
        val available = profileBluetooth && audioManager.bluetoothMediaOutputs().isNotEmpty()
        if (!force && available == profileOutputAvailable) return
        profileOutputAvailable = available
        bluetoothEnabled = available
        if (available) {
            restoreLocalAudio()
            updateBluetoothVolume()
        } else muteLocalAudio()
    }

    private fun updateBluetoothVolume() {
        if (!bluetoothEnabled || audioManager.bluetoothMediaOutputs().isEmpty()) return
        val stream = AudioManager.STREAM_MUSIC
        if (savedLocalVolume == null) savedLocalVolume = audioManager.getStreamVolume(stream)
        val max = audioManager.getStreamMaxVolume(stream)
        val volume = (max * gainPercent * levels.get("bluetooth") + 5000) / 10000
        runCatching { audioManager.setStreamVolume(stream, volume, 0) }
    }

    private fun applyProfile(intent: Intent) {
        cast.stop(url)
        profileCast = intent.getStringExtra(PROFILE_CAST)
        profileBluetooth = intent.getBooleanExtra(PROFILE_BLUETOOTH, false)
        updateLocalOutput(force = true)
    }

    private fun muteLocalAudio() {
        val stream = AudioManager.STREAM_MUSIC
        if (audioManager.isVolumeFixed || audioManager.getStreamVolume(stream) == 0) return
        val previous = audioManager.getStreamVolume(stream)
        runCatching { audioManager.setStreamVolume(stream, 0, 0) }
        if (savedLocalVolume == null && audioManager.getStreamVolume(stream) == 0) savedLocalVolume = previous
    }

    private fun restoreLocalAudio() {
        val previous = savedLocalVolume ?: return
        savedLocalVolume = null
        if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 || bluetoothEnabled) {
            runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previous, 0) }
        }
    }

    private fun refreshNotification() {
        val now = SystemClock.elapsedRealtime()
        val hasSignal = signalAt > 0 && now - signalAt < 2500
        val status = when {
            cast.volumeFailed -> "Le récepteur n’a pas confirmé le réglage"
            gainPercent == 0 -> "Son coupé"
            url.isEmpty() -> "Préparation du direct…"
            !hasSignal -> "En attente de son"
            else -> casting.ifEmpty { "Signal audio capté" }
        }
        notification?.update(gainPercent, status, "Volume général")
    }

    private fun refreshCastVolume() {
        castVolumePercent = cast.receiverVolume()
    }

    private fun handleMediaAction(action: String, requested: Int = 0) {
        if (action == STOP) {
            stopSelf()
            return
        }
        refreshCastVolume()
        val previous = gainPercent
        val next = when (action) {
            LOWER_VOLUME -> previous - 5
            RAISE_VOLUME -> previous + 5
            SET_VOLUME -> requested
            MUTE -> 0
            UNMUTE -> if (previous == 0) lastAudibleGain else previous
            TOGGLE_MUTE -> if (previous == 0) lastAudibleGain else 0
            else -> return
        }.coerceIn(0, 100)
        if (next != previous) {
            if (previous > 0 && next == 0) lastAudibleGain = previous
            gainPercent = next
            updateBluetoothVolume()
        }
        refreshNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || intent == null) { stopSelf(); return START_NOT_STICKY }
        if (intent.action == RETRY_CAST) {
            if (url.isNotEmpty()) cast.retry(url)
            if (!active) stopSelf()
            return START_NOT_STICKY
        }
        val action = intent.action
        if (action == PROFILE || action == MANUAL_CAST) {
            if (!active) stopSelf()
            else if (action == PROFILE) applyProfile(intent)
            else profileCast = null
            return START_NOT_STICKY
        }
        if (action == SET_CAST_VOLUME || action == SET_BLUETOOTH_VOLUME) {
            if (!active) stopSelf()
            else {
                val value = intent.getIntExtra(VOLUME_PERCENT, 100).coerceIn(0, 100)
                if (action == SET_CAST_VOLUME) { cast.setReceiverVolume(value); refreshCastVolume() }
                else if (audioManager.bluetoothMediaOutputs().isNotEmpty()) {
                    bluetoothEnabled = true
                    levels.set("bluetooth", value)
                    updateBluetoothVolume()
                }
            }
            return START_NOT_STICKY
        }
        if (action == TOGGLE_LOCAL_AUDIO) {
            if (active) {
                if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                    if (savedLocalVolume != null) restoreLocalAudio()
                    else runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0) }
                    bluetoothEnabled = audioManager.bluetoothMediaOutputs().isNotEmpty()
                    updateBluetoothVolume()
                } else {
                    bluetoothEnabled = false
                    muteLocalAudio()
                }
                localAudioMuted = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
            } else stopSelf()
            return START_NOT_STICKY
        }
        if (action == SET_CAST_DELAY) {
            if (active && url.isNotEmpty() && castVolumePercent != null) {
                castDelaySegments = intent.getIntExtra(CAST_DELAY_SEGMENTS, 0)
                    .coerceIn(0, LiveStream.MAX_DELAY_SEGMENTS)
                castContext?.sessionManager?.currentCastSession?.castDevice?.deviceId?.let {
                    val key = if (stream?.streamingSender != null) "streaming:$it" else it
                    sync.edit().putInt(key, castDelaySegments).apply()
                }
                cast.setDelay(url, castDelaySegments)
            } else if (!active) stopSelf()
            return START_NOT_STICKY
        }
        if (action == SET_MEMBER_VOLUME) {
            if (active) intent.getStringExtra(MEMBER_ID)?.let {
                groupMixer.setMemberVolume(it, intent.getIntExtra(VOLUME_PERCENT, 0))
            } else stopSelf()
            return START_NOT_STICKY
        }
        if (action != null) {
            if (active) handleMediaAction(action, intent.getIntExtra(VOLUME_PERCENT, 0)) else stopSelf()
            return START_NOT_STICKY
        }
        if (active) return START_NOT_STICKY
        try {
            gainPercent = intent.getIntExtra(VOLUME_PERCENT, 100).coerceIn(0, 100)
            val controls = BroadcastNotification(this, main) { handleMediaAction(it) }
            notification = controls
            startForeground(BroadcastNotification.ID, controls.initial(gainPercent),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            active = true; error = ""; since = SystemClock.elapsedRealtime()
            val cm = getSystemService(ConnectivityManager::class.java)
            network = (listOfNotNull(cm.activeNetwork) + cm.allNetworks).firstOrNull { n ->
                val cap = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
                // A VPN can advertise Wi-Fi as its underlying transport. Its
                // tunnel address is unreachable from a receiver on the LAN.
                cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                    (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                     cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                    cm.getLinkProperties(n)?.linkAddresses?.any { it.address is Inet4Address } == true
            }
            val ip = cm.getLinkProperties(network)?.linkAddresses?.map { it.address }
                ?.filterIsInstance<Inet4Address>()?.firstOrNull()
                ?: throw IllegalStateException("Connectez le téléphone au Wi-Fi ou à Ethernet.")
            val source = LiveStream(ip, assets.open("listen.html").use { it.readBytes() }, levels)
            stream = source
            activeStream = source
            source.start()
            val consent = intent.getParcelableExtra<Intent>("consent") ?: error("Autorisation manquante.")
            val token = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK, consent) ?: error("Autorisation expirée.")
            projection = token
            token.registerCallback(projectionCallback, main)
            applyProfile(intent)
            localAudioMuted = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
            capturing = true
            url = source.url
            Thread({
                try {
                    PlaybackCapture.run(token, source, { capturing },
                        { gainPercent }) { peak ->
                        if (capturing) {
                            level = peak
                            if (peak > 0.001f) signalAt = SystemClock.elapsedRealtime()
                        }
                    }
                }
                catch (e: Exception) { main.post { if (capturing) fail("Capture interrompue. Vérifiez l’autorisation audio puis réessayez.") } }
            }, "Onde capture").start()
            main.post(update)
        } catch (e: Exception) { fail(e.localizedMessage ?: "Impossible de démarrer la diffusion.") }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        capturing = false
        restoreLocalAudio()
        localAudioMuted = false
        main.removeCallbacksAndMessages(null)
        floatingControls.close()
        cast.stop(url)
        groupMixer.close()
        projection?.unregisterCallback(projectionCallback)
        projection?.stop()
        stream?.close()
        notification?.close()
        gainPercent = 100
        castVolumePercent = null
        castDelaySegments = 0
        activeStream = null
        wifiListeners = emptyList()
        castGroup = null
        level = 0f; signalAt = 0L; url = ""; casting = ""; active = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?) = null
}
