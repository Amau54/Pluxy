package com.pluxy.tv.ui

import android.app.Activity
import android.graphics.BitmapFactory
import android.util.Base64
import android.view.View
import com.pluxy.tv.api.DiscCatalogue
import com.pluxy.tv.api.DiscTitle
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Uses the same focus, contrast and sizing as the player's other TV menus. */
object DiscMenu {
    sealed interface Choice {
        data class Title(val title: DiscTitle) : Choice
        data object Original : Choice
    }

    suspend fun choose(activity: Activity, anchor: View, disc: DiscCatalogue, selectedTitle: String = disc.defaultTitle): Choice? {
        val artwork = withContext(Dispatchers.Default) {
            disc.artwork?.takeIf { it.length <= 256 * 1024 }?.let { encoded ->
                val data = try { Base64.decode(encoded, Base64.DEFAULT) } catch (_: IllegalArgumentException) {
                    return@let null
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return@let null
                val options = BitmapFactory.Options().apply {
                    while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize.coerceAtLeast(1) > 640) {
                        inSampleSize = inSampleSize.coerceAtLeast(1) * 2
                    }
                }
                BitmapFactory.decodeByteArray(data, 0, data.size, options)
            }
        }
        val format = if (disc.kind == "bluray") "Blu-ray" else "DVD"
        val menuLabel = when (disc.menuType) {
            "bdj" -> "BD-J"
            "hdmv" -> "HDMV"
            else -> null
        }
        return suspendCancellableCoroutine { continuation ->
            var menu: android.widget.PopupWindow? = null
            menu = CompactChoiceMenu.show(activity, anchor,
                title = listOfNotNull(disc.discName, format, menuLabel, "${disc.titles.size} titre(s)").joinToString(" · "),
                choices = listOfNotNull(CompactChoiceMenu.Choice("Menu original du disque", "original",
                    "Navigation avec la télécommande").takeIf { disc.originalMenuAvailable }) + disc.titles.map { title ->
                    val minutes = (title.duration / 60).toInt()
                    CompactChoiceMenu.Choice(title.label, title.key,
                        "${minutes / 60} h ${minutes % 60} min · Vidéo originale")
                },
                selectedValue = selectedTitle,
                dismissOnSelect = false,
                onSelect = { key ->
                    val choice = if (key == "original") Choice.Original else disc.titles
                        .firstOrNull { it.key == key }?.let { Choice.Title(it) }
                    if (continuation.isActive) continuation.resume(choice)
                    menu?.dismiss()
                },
                onDismiss = { if (continuation.isActive) continuation.resume(null) },
                headerArtwork = artwork)
            if (menu == null && continuation.isActive) continuation.resume(null)
            continuation.invokeOnCancellation { anchor.post { menu?.dismiss() } }
        }
    }
}
