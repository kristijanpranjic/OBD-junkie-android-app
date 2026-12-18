package com.example.obdgauges

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Color schemes of the gauges (same colors as the MFD Theme). The first color is the background, the second
 * is the accent (gauge bars, highlights). Only one scheme is active at a time; the choice is saved.
 */
enum class ThemeScheme(
    val label: String,
    val bg: Color,
    val accent: Color,
    val ink: Color,      // text and icon color on the background
    val line: Color,     // cell outlines
    val chipBg: Color = Color(0xFF2A2A2A),   // DEMO ON and other small buttons
    val chipFg: Color = Color(0xFFBBBBBB),
    val chipLine: Color = Color(0xFF555555),
    val muted: Color = Color(0xFF9A9A9A),    // secondary text
) {
    BLUE("BLUE", Color.Black, Color(0xFF66C8CC), Color.White, Color(0xFFD8D8D8)),
    RED("RED", Color.Black, Color(0xFFFF1A12), Color.White, Color(0xFFD8D8D8)),
    YELLOW("RRT4", Color(0xFFF5C400), Color.Black, Color.Black, Color.Black),
    VIOLET("VIOLET", Color.Black, Color(0xFFA66BFF), Color.White, Color(0xFFD8D8D8)),
    GREEN("GREEN", Color.Black, Color(0xFF3CE070), Color.White, Color(0xFFD8D8D8)),
    ORANGE("ORANGE", Color.Black, Color(0xFFFF8C1A), Color.White, Color(0xFFD8D8D8)),
    PS1("PS1", Color(0xFF9299A9), Color(0xFFF69DC8), Color.Black, Color.Black,
        chipBg = Color.Black, chipFg = Color(0xFF9299A9), chipLine = Color.Black, muted = Color(0xFF3E4458));
}

object Schemes {
    private const val PREFS = "obd_gauges"
    private const val KEY = "scheme"

    /** The active scheme. Composables that read it redraw when it changes. */
    var current by mutableStateOf(ThemeScheme.BLUE)
        private set

    fun load(ctx: Context) {
        val name = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        current = ThemeScheme.entries.firstOrNull { it.name == name } ?: ThemeScheme.BLUE
    }

    fun select(ctx: Context, scheme: ThemeScheme) {
        current = scheme
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, scheme.name).apply()
    }
}
