package com.pluxy.onde

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler

internal class BroadcastNotification(
    private val service: BroadcastService,
    handler: Handler,
    onAction: (String) -> Unit,
) : AutoCloseable {
    private val manager = service.getSystemService(NotificationManager::class.java)
    private val cover = BitmapFactory.decodeResource(service.resources, R.drawable.lake,
        BitmapFactory.Options().apply { inSampleSize = 4 })
    private val lower = pending(2, BroadcastService.LOWER_VOLUME)
    private val raise = pending(3, BroadcastService.RAISE_VOLUME)
    private val stop = pending(1, BroadcastService.STOP)
    private val pause = pending(4, BroadcastService.TOGGLE_MUTE)
    private val open = PendingIntent.getActivity(service, 0,
        Intent(service, Studio::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE)
    private val session = MediaSession(service, "Pluxy Onde").apply {
        setSessionActivity(open)
        setCallback(object : MediaSession.Callback() {
            override fun onPause() = onAction(BroadcastService.MUTE)
            override fun onPlay() = onAction(BroadcastService.UNMUTE)
            override fun onStop() = onAction(BroadcastService.STOP)
            override fun onCustomAction(action: String, extras: Bundle?) = onAction(action)
        }, handler)
    }
    private data class Display(val volume: Int, val status: String, val volumeLabel: String)
    private var last: Display? = null

    init {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Diffusion audio", NotificationManager.IMPORTANCE_LOW))
    }

    private fun pending(id: Int, action: String) = PendingIntent.getService(service, id,
        Intent(service, BroadcastService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    fun initial(gain: Int): Notification = render(Display(gain, "Préparation du direct…", "Transmission"))

    fun update(volume: Int, status: String, volumeLabel: String) {
        val display = Display(volume, status, volumeLabel)
        if (display != last) manager.notify(ID, render(display))
    }

    private fun render(display: Display): Notification {
        last = display
        val muted = display.volume == 0
        val description = "${display.volumeLabel} ${display.volume} % · ${display.status}"
        val title = "Pluxy Onde · Audio en direct"
        session.setMetadata(MediaMetadata.Builder()
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover)
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, description)
            .build())
        session.setPlaybackState(PlaybackState.Builder()
            .setState(if (muted) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (muted) 0f else 1f)
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
            .addCustomAction(BroadcastService.LOWER_VOLUME, "Baisser le volume", R.drawable.volume_down)
            .addCustomAction(BroadcastService.RAISE_VOLUME, "Monter le volume", R.drawable.volume_up)
            .addCustomAction(BroadcastService.STOP, "Arrêter le direct", android.R.drawable.ic_menu_close_clear_cancel)
            .build())
        session.isActive = true
        return Notification.Builder(service, CHANNEL).setSmallIcon(R.drawable.notification_wave)
            .setLargeIcon(cover)
            .setContentTitle(title).setContentText(description)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(R.drawable.volume_down, "Baisser", lower).build())
            .addAction(Notification.Action.Builder(
                if (muted) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                if (muted) "Rétablir le son" else "Couper le son", pause).build())
            .addAction(Notification.Action.Builder(R.drawable.volume_up, "Monter", raise).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Arrêter le direct", stop).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    override fun close() { session.release() }

    companion object {
        const val ID = 31
        private const val CHANNEL = "stream"
    }
}
