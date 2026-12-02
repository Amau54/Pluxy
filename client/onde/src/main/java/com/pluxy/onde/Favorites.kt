package com.pluxy.onde

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class Destination(val id: String, val name: String)
internal data class Favorite(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val pcs: List<Destination>,
    val cast: Destination?,
    val bluetooth: Boolean
)

internal class Favorites(context: Context) {
    private val prefs = context.getSharedPreferences("onde_favorites", Context.MODE_PRIVATE)

    fun all(): List<Favorite> = runCatching {
        val array = JSONArray(prefs.getString("profiles", "[]"))
        List(array.length()) { index -> array.getJSONObject(index).favorite() }
    }.getOrDefault(emptyList())

    fun save(items: List<Favorite>) {
        val array = JSONArray()
        items.forEach { array.put(it.json()) }
        prefs.edit().putString("profiles", array.toString()).apply()
    }

    fun lastConnected(): Favorite? = runCatching {
        prefs.getString("last_connected", null)?.let { JSONObject(it).favorite() }
    }.getOrNull()

    fun saveLastConnected(profile: Favorite) {
        prefs.edit().putString("last_connected", profile.json().toString()).apply()
    }

    private fun JSONObject.favorite(): Favorite {
        val pcs = getJSONArray("pcs")
        return Favorite(getString("id"), getString("name"),
            List(pcs.length()) { pcs.getJSONObject(it).destination() },
            optJSONObject("cast")?.destination(), optBoolean("bluetooth"))
    }

    private fun Favorite.json(): JSONObject {
        val computers = JSONArray()
        pcs.forEach { computers.put(it.json()) }
        return JSONObject().put("id", id).put("name", name)
            .put("pcs", computers).put("cast", cast?.json()).put("bluetooth", bluetooth)
    }

    private fun JSONObject.destination() = Destination(getString("id"), getString("name"))
    private fun Destination.json() = JSONObject().put("id", id).put("name", name)
}
