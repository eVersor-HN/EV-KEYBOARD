package com.eversorhn.keyboard

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat

/** Colors of the design standard (CORP RED). Dark is the default, light is selectable. */
data class Palette(
    val bg: Int,
    val surface: Int,
    val surfacePressed: Int,
    val line: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val onAccent: Int,
    val signal: Int,
) {
    companion object {
        val DARK = Palette(
            bg = 0xFF0B0A0A.toInt(), surface = 0xFF151313.toInt(), surfacePressed = 0xFF2A2525.toInt(),
            line = 0xFF2A2525.toInt(), text = 0xFFEDE7E7.toInt(), muted = 0xFF8C8080.toInt(),
            accent = 0xFFFF2D2D.toInt(), onAccent = 0xFF000000.toInt(), signal = 0xFFF5C518.toInt(),
        )
        val LIGHT = Palette(
            bg = 0xFFF2EFEF.toInt(), surface = 0xFFFFFFFF.toInt(), surfacePressed = 0xFFDDD5D5.toInt(),
            line = 0xFFDDD5D5.toInt(), text = 0xFF141010.toInt(), muted = 0xFF6E6363.toInt(),
            accent = 0xFFD11A1A.toInt(), onAccent = 0xFFFFFFFF.toInt(), signal = 0xFF856400.toInt(),
        )
    }
}

/** Bundled fonts (SIL OFL 1.1). */
class Fonts(context: Context) {
    val sans: Typeface = ResourcesCompat.getFont(context, R.font.plexsans_regular) ?: Typeface.SANS_SERIF
    val mono: Typeface = ResourcesCompat.getFont(context, R.font.plexmono_medium) ?: Typeface.MONOSPACE
    val head: Typeface = ResourcesCompat.getFont(context, R.font.chakrapetch_semibold) ?: Typeface.DEFAULT_BOLD
}
