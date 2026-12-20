package com.pluxy.onde

import android.content.Context
import android.graphics.Typeface

/** Shared by the studio, update screen and floating controls. */
internal class OndeStyle(context: Context) {
    val ground = context.getColor(R.color.onde_ground)
    val panel = context.getColor(R.color.onde_panel)
    val raised = context.getColor(R.color.onde_raised)
    val border = context.getColor(R.color.onde_border)
    val paper = context.getColor(R.color.onde_paper)
    val muted = context.getColor(R.color.onde_muted)
    val accent = context.getColor(R.color.onde_accent)
    val stop = context.getColor(R.color.onde_stop)
    val ink = context.getColor(R.color.onde_ink)
    val cast = context.getColor(R.color.onde_cast)
    val bluetooth = context.getColor(R.color.onde_bluetooth)
    val pc = context.getColor(R.color.onde_pc)
    val phone = context.getColor(R.color.onde_phone)

    val normal = context.resources.getFont(R.font.dm_sans)
    val medium = Typeface.create(normal, 590, false)
    val bold = Typeface.create(normal, 720, false)
}
