package com.pluxy.onde

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastDevice
import com.google.android.gms.cast.CastMediaControlIntent
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal class CastGroupMixer(context: Context, private val main: Handler) : AutoCloseable {
    data class Member(val id: String, val name: String, val percent: Int, val available: Boolean)
    data class State(val name: String, val members: List<Member> = emptyList(), val message: String? = null)
    private data class Target(val id: String, val endpoint: CastVolumeChannel.Endpoint)
    private val worker = Executors.newSingleThreadExecutor()
    private val router = MediaRouter.getInstance(context)
    private val discovery = object : MediaRouter.Callback() {}
    private val selector = MediaRouteSelector.Builder().addControlCategory(
        CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
    ).build()
    private var target: Target? = null
    @Volatile private var counter = 0
    private var nextRefresh = 0L
    private var busy = false
    private var changing = false
    private var adjustmentFailed = false
    private val queued = LinkedHashMap<String, Int>()
    var state: State? = null
        private set

    fun update(device: CastDevice?) {
        val group = device?.takeIf { it.hasCapability(CastDevice.CAPABILITY_MULTIZONE_GROUP) }
        val selected = group?.endpoint()?.let { Target(group.deviceId, it) }
        if (selected != target || (group == null) != (state == null)) {
            if (target != null) router.removeCallback(discovery)
            target = selected
            counter++
            busy = false
            changing = false
            adjustmentFailed = false
            queued.clear()
            nextRefresh = 0
            state = group?.let {
                State(it.friendlyName, message = if (selected == null)
                    "Réglage individuel indisponible" else "Recherche des enceintes…")
            }
            if (selected != null) router.addCallback(selector, discovery, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        }
        if (selected != null && !busy && !changing && SystemClock.elapsedRealtime() >= nextRefresh) refresh(selected)
    }

    private fun refresh(group: Target) {
        val generation = counter
        val endpoints = availableEndpoints()
        busy = true
        worker.execute {
            val result = runCatching { readMembers(group.endpoint, endpoints) }
            main.post {
                if (generation == counter) {
                    busy = false
                    nextRefresh = SystemClock.elapsedRealtime() + 1800
                    state = state?.copy(
                        members = result.getOrDefault(emptyList()),
                        message = when {
                            result.isFailure -> "Enceintes du groupe temporairement indisponibles"
                            adjustmentFailed -> "Réglage individuel non confirmé"
                            else -> null
                        },
                    )
                    runQueued()
                }
            }
        }
    }

    fun setMemberVolume(id: String, percent: Int) {
        if (state?.members?.any { it.id == id && it.available } != true) return
        queued[id] = percent.coerceIn(0, 100)
        runQueued()
    }

    private fun runQueued() {
        val (id, percent) = queued.entries.firstOrNull() ?: return
        val group = target ?: return
        if (changing) return
        queued.remove(id)
        val endpoint = availableEndpoints()[id] ?: return
        val generation = counter
        changing = true
        adjustmentFailed = false
        worker.execute {
            if (generation != counter) return@execute
            val changed = runCatching {
                val volume = JSONObject().put("level", percent / 100.0).put("muted", percent == 0)
                val response = CastVolumeChannel.request(endpoint, CastVolumeChannel.RECEIVER,
                    JSONObject().put("type", "SET_VOLUME").put("volume", volume))
                response.optString("type") == "RECEIVER_STATUS"
            }.getOrDefault(false)
            main.post {
                if (generation == counter) {
                    changing = false
                    adjustmentFailed = !changed
                    nextRefresh = 0
                    if (changed) state = state?.let { previous ->
                        previous.copy(members = previous.members.map { if (it.id == id) it.copy(percent = percent) else it }, message = null)
                    }
                    runQueued()
                    if (!busy && !changing) refresh(group)
                }
            }
        }
    }

    private fun availableEndpoints(): Map<String, CastVolumeChannel.Endpoint> =
        router.routes.asSequence().filter { it.isEnabled && !it.isSystemRoute }
            .mapNotNull { it.extras?.let(CastDevice::getFromBundle) }
            .filterNot { it.hasCapability(CastDevice.CAPABILITY_MULTIZONE_GROUP) }
            .mapNotNull { device -> device.endpoint()?.let { device.deviceId.normalized() to it } }.toMap()

    private fun readMembers(group: CastVolumeChannel.Endpoint, endpoints: Map<String, CastVolumeChannel.Endpoint>): List<Member> {
        val response = CastVolumeChannel.request(group, CastVolumeChannel.MULTIZONE,
            JSONObject().put("type", "GET_STATUS"))
        val devices = response.getJSONObject("status").getJSONArray("devices")
        return (0 until devices.length()).mapNotNull { index ->
            val device = devices.getJSONObject(index)
            val id = device.optString("deviceId").normalized()
            val name = device.optString("name")
            val volume = device.optJSONObject("volume") ?: return@mapNotNull null
            val level = volume.optDouble("level")
            if (name.isBlank() || id.isBlank() || level !in 0.0..1.0) return@mapNotNull null
            Member(id, name, if (volume.optBoolean("muted")) 0 else (level * 100).roundToInt(), id in endpoints)
        }.distinctBy { it.id }
    }

    private fun CastDevice.endpoint(): CastVolumeChannel.Endpoint? {
        val host = inetAddress ?: return null
        if ((!host.isSiteLocalAddress && !host.isLinkLocalAddress) || servicePort !in 1..65535) return null
        return CastVolumeChannel.Endpoint(host, servicePort)
    }

    private fun String.normalized() = replace("-", "").lowercase()

    override fun close() {
        update(null)
        worker.shutdownNow()
    }
}
