package com.pluxy.onde

import android.content.Context

internal class OutputLevels(context: Context) {
    private val values = context.getSharedPreferences("onde_output_levels", Context.MODE_PRIVATE)

    fun get(id: String) = values.getInt(id, 100).coerceIn(0, 100)

    fun delay(id: String): Int? =
        if (values.contains("sync:$id")) values.getInt("sync:$id", 0).coerceIn(-75, 60000) else null

    fun setDelay(id: String, milliseconds: Int) {
        values.edit().putInt("sync:$id", milliseconds.coerceIn(-75, 60000)).apply()
    }

    fun set(id: String, percent: Int) {
        values.edit().putInt(id, percent.coerceIn(0, 100)).apply()
    }
}
