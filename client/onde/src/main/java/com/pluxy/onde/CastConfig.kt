package com.pluxy.onde

import android.content.Context
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.*
import com.google.android.gms.cast.framework.media.CastMediaOptions

internal const val STREAMING_RECEIVER = "85CDB22F"

class CastConfig : OptionsProvider {
    override fun getCastOptions(context: Context) = CastOptions.Builder()
        .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        .setCastMediaOptions(CastMediaOptions.Builder().setNotificationOptions(null).build())
        .setResumeSavedSession(false).build()
    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
