package com.dailyfocus.app.domain

import kotlin.math.pow

object ColorUtils {
    private val HEX = Regex("^#?([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

    fun isValidHex(s: String) = HEX.matches(s.trim())

    /** Parses #RRGGBB or #AARRGGBB into an ARGB int, or null. */
    fun parse(s: String?): Int? {
        if (s == null) return null
        val t = s.trim().removePrefix("#")
        if (!HEX.matches(t)) return null
        val v = t.toLong(16)
        return if (t.length == 6) (0xFF000000 or v).toInt() else v.toInt()
    }

    fun toHex(argb: Int): String = "#%06X".format(argb and 0xFFFFFF)

    private fun channel(c: Int): Double {
        val v = c / 255.0
        return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    fun luminance(argb: Int): Double {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
    }

    /** WCAG contrast ratio between two colors (1.0 – 21.0). */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** WCAG AA for normal text. */
    fun meetsAA(fg: Int, bg: Int) = contrast(fg, bg) >= 4.5

    /** Black or white, whichever reads better on [bg]. */
    fun onColor(bg: Int): Int = if (contrast(0xFF000000.toInt(), bg) >= contrast(0xFFFFFFFF.toInt(), bg)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
}
