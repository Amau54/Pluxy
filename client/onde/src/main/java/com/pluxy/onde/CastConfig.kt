package com.pluxy.onde

import android.content.Context
import com.google.android.gms.cast.framework.*
import com.google.android.gms.cast.framework.media.CastMediaOptions

internal const val STREAMING_RECEIVER = "85CDB22F"

class CastConfig : OptionsProvider {
    companion object {
        internal var receiverId = STREAMING_RECEIVER
    }
    override fun getCastOptions(context: Context) = CastOptions.Builder()
        .setReceiverApplicationId(receiverId)
        .setCastMediaOptions(CastMediaOptions.Builder().setNotificationOptions(null).build())
        .setResumeSavedSession(false).build()
    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
