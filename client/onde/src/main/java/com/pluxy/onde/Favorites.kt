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
        List(array.length()) { index ->
            val item = array.getJSONObject(index)
            val pcs = item.getJSONArray("pcs")
            Favorite(item.getString("id"), item.getString("name"),
                List(pcs.length()) { pcs.getJSONObject(it).destination() },
                item.optJSONObject("cast")?.destination(), item.optBoolean("bluetooth"))
        }
    }.getOrDefault(emptyList())

    fun save(items: List<Favorite>) {
        val array = JSONArray()
        for (item in items) {
            val pcs = JSONArray()
            item.pcs.forEach { pcs.put(it.json()) }
            array.put(JSONObject().put("id", item.id).put("name", item.name)
                .put("pcs", pcs).put("cast", item.cast?.json()).put("bluetooth", item.bluetooth))
        }
        prefs.edit().putString("profiles", array.toString()).apply()
    }

    private fun JSONObject.destination() = Destination(getString("id"), getString("name"))
    private fun Destination.json() = JSONObject().put("id", id).put("name", name)
}
