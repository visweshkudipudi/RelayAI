package com.viswesh.relayai

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

/** Follows the phone's light or dark setting. */
object RelayTheme {
    fun isDark(c: Context) =
        c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun pick(c: Context, light: String, dark: String) = Color.parseColor(if (isDark(c)) dark else light)

    fun bg(c: Context) = pick(c, "#F5F5F7", "#000000")
    fun card(c: Context) = pick(c, "#FFFFFF", "#141418")
    fun row(c: Context) = pick(c, "#F0F0F8", "#22222B")
    fun stroke(c: Context) = pick(c, "#E2E2EA", "#2C2C36")
    fun text(c: Context) = pick(c, "#1D1D1F", "#ECECF2")
    fun subtext(c: Context) = pick(c, "#6E6E73", "#A4A4B2")
    fun accent(c: Context) = pick(c, "#3F3FC4", "#C0C1FF")
    fun onAccent(c: Context) = pick(c, "#FFFFFF", "#1B1B6B")
    fun success(c: Context) = pick(c, "#137A46", "#6FDCA0")
    fun successBg(c: Context) = pick(c, "#E0F5E9", "#10301F")
    fun warn(c: Context) = pick(c, "#8A5A00", "#FFCB6B")
    fun warnBg(c: Context) = pick(c, "#FFF1D6", "#33270B")
}
