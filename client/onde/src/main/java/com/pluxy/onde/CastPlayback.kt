package com.pluxy.onde

import android.os.SystemClock
import com.google.android.gms.cast.HlsSegmentFormat
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastSession
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

/** Monitors the receiver independently from the Android capture service. */
internal class CastPlayback(private val savedDelay: (String) -> Int) {
    private var session: CastSession? = null
    private var sender: StreamingSender? = null
    private var attempt = 0
    private var startedAt = 0L
    private var failed = false
    private var playing = false
    private var requestId = 0
    private data class VolumeRequest(val percent: Int, val expiresAt: Long)
    private var volumeRequest: VolumeRequest? = null
    var volumeFailed = false
        private set
    var delaySegments = 0
        private set
    private fun mediaUrl(base: String): String {
        val playlist = when (format()) {
            0 -> "cast.m3u8"
            1 -> "live.m3u8"
            else -> "cast-live.aac"
        }
        return base + playlist + if (delaySegments == 0) "" else "?delay=$delaySegments"
    }

    private fun format() = if (delaySegments == 0) (attempt + 2) % 3 else attempt

    fun setDelay(url: String, segments: Int) {
        if (segments == delaySegments) return
        delaySegments = segments
        val streaming = sender
        if (streaming == null) retry(url)
        else streaming.delayMs = StreamingSender.MIN_DELAY_MS + segments * StreamingSender.STEP_MS
    }

    private fun useSession(current: CastSession?) {
        sender?.close()
        sender = null
        BroadcastService.calibrationStream()?.streamingSender = null
        session = current
        volumeRequest = null
        volumeFailed = false
    }

    fun receiverVolume(): Int? {
        val target = session?.takeIf { it.isConnected } ?: return null
        val actual = try {
            if (target.isMute) 0 else (target.volume * 100).roundToInt().coerceIn(0, 100)
        } catch (_: IllegalStateException) {
            return null
        }
        val request = volumeRequest ?: return actual
        if (abs(request.percent - actual) <= 1 && (request.percent == 0) == (actual == 0)) {
            volumeRequest = null
            return actual
        }
        if (SystemClock.elapsedRealtime() < request.expiresAt) return request.percent
        volumeRequest = null
        volumeFailed = true
        return actual
    }

    fun setReceiverVolume(percent: Int) {
        val target = session?.takeIf { it.isConnected } ?: return
        val wasMuting = volumeRequest?.percent == 0
        volumeFailed = false
        try {
            if (percent == 0) {
                target.setMute(true)
            } else {
                target.setVolume(percent / 100.0)
                if (target.isMute || wasMuting) target.setMute(false)
            }
            volumeRequest = VolumeRequest(percent, SystemClock.elapsedRealtime() + 1800)
        } catch (_: IOException) {
            volumeRequest = null
            volumeFailed = true
        } catch (_: IllegalStateException) {
            volumeRequest = null
            volumeFailed = true
        }
    }

    fun update(current: CastSession?, url: String): String {
        if (current != null && (current.applicationMetadata?.applicationId ?: CastConfig.receiverId) == STREAMING_RECEIVER) {
            if (session !== current || sender == null) {
                useSession(current)
                val next = StreamingSender(current)
                delaySegments = current.castDevice?.deviceId?.let { savedDelay("streaming:$it") } ?: 0
                next.delayMs = StreamingSender.MIN_DELAY_MS + delaySegments * StreamingSender.STEP_MS
                sender = next
                runCatching { next.start() }.onFailure { android.util.Log.e("OndeStreaming", "Cast channel", it) }
                BroadcastService.calibrationStream()?.streamingSender = next
            }
            return sender!!.status
        }
        val remote = current?.remoteMediaClient
        if (current == null || remote == null) {
            if (session != null) useSession(null)
            return ""
        }
        if (session !== current) {
            useSession(current)
            delaySegments = current.castDevice?.deviceId?.let(savedDelay) ?: 0
            load(current, url, 0)
        }

        val status = remote.mediaStatus?.takeIf { it.mediaInfo?.contentId == mediaUrl(url) }
        val state = status?.playerState
        val idleError = state == MediaStatus.PLAYER_STATE_IDLE && status.idleReason == MediaStatus.IDLE_REASON_ERROR
        val timedOut = !playing && state != MediaStatus.PLAYER_STATE_PAUSED &&
            SystemClock.elapsedRealtime() - startedAt > 15000
        if (failed || idleError || timedOut) {
            if (attempt < if (delaySegments == 0) 2 else 1) {
                load(current, url, attempt + 1)
                return "Essai du format de repli…"
            }
            failed = true
            return "Lecture impossible · touchez pour réessayer"
        }

        val name = current.castDevice?.friendlyName ?: "Google Cast"
        return when (state) {
            MediaStatus.PLAYER_STATE_PLAYING -> {
                playing = true
                "Lecture sur $name"
            }
            MediaStatus.PLAYER_STATE_PAUSED -> "En pause sur $name"
            MediaStatus.PLAYER_STATE_IDLE -> if (playing) "Lecture arrêtée · touchez pour réessayer"
                else "Chargement sur $name…"
            else -> "Chargement sur $name…"
        }
    }

    fun retry(url: String) { session?.let { load(it, url, 0) } }

    private fun load(target: CastSession, base: String, index: Int) {
        attempt = index
        failed = false
        playing = false
        startedAt = SystemClock.elapsedRealtime()
        val request = ++requestId
        val url = mediaUrl(base)
        val info = MediaInfo.Builder(url)
            .setContentUrl(url)
            // Some Cast receivers select their HLS player from the LOAD MIME type.
            .setContentType(if (format() == 2) "audio/aac" else "application/x-mpegURL")
            .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
            .apply { if (format() < 2) setHlsSegmentFormat(if (format() == 0) HlsSegmentFormat.FMP4 else HlsSegmentFormat.AAC) }
            .setMetadata(MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                putString(MediaMetadata.KEY_TITLE, "Pluxy Onde · Audio en direct")
            }).build()
        target.remoteMediaClient?.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).build())
            ?.setResultCallback { result ->
                if (session === target && request == requestId && !result.status.isSuccess) {
                    android.util.Log.i("OndeCast", "Load format=$index status=${result.status.statusCode}")
                    failed = true
                }
            }
    }

    fun stop(base: String) {
        val remote = session?.remoteMediaClient
        if (base.isNotEmpty() && remote?.mediaInfo?.contentId == mediaUrl(base)) remote?.stop()
        useSession(null)
    }
}
