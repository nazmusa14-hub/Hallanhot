package com.hallan.hotmanager

import android.content.Context
import android.provider.Settings
import android.view.View

/**
 * Configuration store and pure geometry helpers for the floating Assistance button,
 * floating navigation bar, and expandable quick-tools panel.
 */
object AssistivePrefs {
    private const val PREF = "hhm_assistive_v1"

    const val MODE_BALL = 0
    const val MODE_NAVBAR = 1
    const val MODE_BOTH = 2

    val MODE_LABELS = arrayOf("Floating Ball", "Floating Nav Bar", "Both")
    val BALL_STYLES = arrayOf("Glass Orb", "Classic Halo", "Neon Ring", "Minimal Dot", "Cyber Squircle", "Gradient Pill")
    val BAR_STYLES = arrayOf("Glass Dark", "Liquid Light", "Neon Accent", "Minimal Clear")
    val ACCENT_COLORS = intArrayOf(
        0xFF00D4FF.toInt(), // Cyan
        0xFF6366F1.toInt(), // Indigo
        0xFFE11D48.toInt(), // Crimson
        0xFF10B981.toInt(), // Emerald
        0xFFF59E0B.toInt(), // Amber
        0xFF8B5CF6.toInt(), // Violet
        0xFFEC4899.toInt(), // Pink
        0xFFFFFFFF.toInt()  // Pure White
    )

    val GESTURE_ACTIONS = arrayOf(
        "Open Panel", "Back", "Home", "Recents", "Screenshot",
        "Lock Screen", "Notifications", "Quick Settings", "Power Menu",
        "Flashlight", "Hide 30s", "None"
    )

    val ALL_TOOL_KEYS = listOf(
        "back" to "Back",
        "home" to "Home",
        "recents" to "Recents",
        "lock" to "Lock Screen",
        "screenshot" to "Screenshot",
        "split" to "Split Screen",
        "notif" to "Notifications",
        "qs" to "Quick Settings",
        "power" to "Power Menu",
        "torch" to "Flashlight",
        "vol_up" to "Volume +",
        "vol_down" to "Volume -",
        "mute" to "Sound / Mute",
        "wifi" to "Wi-Fi",
        "bt" to "Bluetooth",
        "display" to "Display",
        "home_app" to "Hallan",
        "launcher" to "Launcher",
        "vpn" to "MWCvpn",
        "editor" to "MWCeditor"
    )
    private val DEFAULT_TOOLS = ALL_TOOL_KEYS.map { it.first }.toSet()

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun hasOverlayPermission(c: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c)

    fun isEnabled(c: Context): Boolean = p(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, on: Boolean) { p(c).edit().putBoolean("enabled", on).apply() }

    fun mode(c: Context): Int = p(c).getInt("mode", MODE_BOTH)
    fun setMode(c: Context, m: Int) { p(c).edit().putInt("mode", m.coerceIn(0, 2)).apply() }

    fun ballStyle(c: Context): Int = p(c).getInt("ball_style", 0)
    fun setBallStyle(c: Context, s: Int) { p(c).edit().putInt("ball_style", s.coerceIn(0, BALL_STYLES.lastIndex)).apply() }

    fun barStyle(c: Context): Int = p(c).getInt("bar_style", 0)
    fun setBarStyle(c: Context, s: Int) { p(c).edit().putInt("bar_style", s.coerceIn(0, BAR_STYLES.lastIndex)).apply() }

    fun barVertical(c: Context): Boolean = p(c).getBoolean("bar_vertical", false)
    fun setBarVertical(c: Context, on: Boolean) { p(c).edit().putBoolean("bar_vertical", on).apply() }

    fun accentColor(c: Context): Int = p(c).getInt("accent", ACCENT_COLORS[0])
    fun setAccentColor(c: Context, col: Int) { p(c).edit().putInt("accent", col).apply() }

    fun sizeDp(c: Context): Int = clampSizeDp(p(c).getInt("size_dp", 52))
    fun setSizeDp(c: Context, dp: Int) { p(c).edit().putInt("size_dp", clampSizeDp(dp)).apply() }

    fun opacityPct(c: Context): Int = p(c).getInt("opacity_pct", 88).coerceIn(35, 100)
    fun opacityPct(view: View): Int = opacityPct(view.context)
    fun setOpacityPct(c: Context, pct: Int) { p(c).edit().putInt("opacity_pct", pct.coerceIn(35, 100)).apply() }

    fun autoDim(c: Context): Boolean = p(c).getBoolean("auto_dim", true)
    fun setAutoDim(c: Context, on: Boolean) { p(c).edit().putBoolean("auto_dim", on).apply() }

    fun autoSnap(c: Context): Boolean = p(c).getBoolean("auto_snap", true)
    fun setAutoSnap(c: Context, on: Boolean) { p(c).edit().putBoolean("auto_snap", on).apply() }

    fun doubleTapAction(c: Context): Int = p(c).getInt("dbl_tap", 2) // Home
    fun setDoubleTapAction(c: Context, idx: Int) { p(c).edit().putInt("dbl_tap", idx.coerceIn(0, GESTURE_ACTIONS.lastIndex)).apply() }

    fun longPressAction(c: Context): Int = p(c).getInt("long_press", 3) // Recents
    fun setLongPressAction(c: Context, idx: Int) { p(c).edit().putInt("long_press", idx.coerceIn(0, GESTURE_ACTIONS.lastIndex)).apply() }

    fun enabledTools(c: Context): Set<String> =
        HashSet(p(c).getStringSet("tools", DEFAULT_TOOLS) ?: DEFAULT_TOOLS)

    fun setEnabledTools(c: Context, keys: Set<String>) {
        p(c).edit().putStringSet("tools", HashSet(keys)).apply()
    }

    fun ballX(c: Context): Int = p(c).getInt("ball_x", 16)
    fun ballY(c: Context): Int = p(c).getInt("ball_y", 380)
    fun saveBallPos(c: Context, x: Int, y: Int) { p(c).edit().putInt("ball_x", x).putInt("ball_y", y).apply() }

    fun barX(c: Context): Int = p(c).getInt("bar_x", 0)
    fun barY(c: Context): Int = p(c).getInt("bar_y", 960)
    fun saveBarPos(c: Context, x: Int, y: Int) { p(c).edit().putInt("bar_x", x).putInt("bar_y", y).apply() }

    // ---------- Pure Testable Helpers ----------

    fun clampSizeDp(dp: Int): Int = dp.coerceIn(40, 72)

    fun clampOpacity(pct: Int): Float = (pct.coerceIn(35, 100) / 100f)

    fun snapToEdgeX(x: Int, viewW: Int, screenW: Int, marginPx: Int): Int {
        val center = x + viewW / 2
        return if (center < screenW / 2) marginPx
        else (screenW - viewW - marginPx).coerceAtLeast(marginPx)
    }

    fun clampY(y: Int, viewH: Int, screenH: Int, topSafePx: Int, bottomSafePx: Int): Int {
        val maxY = (screenH - viewH - bottomSafePx).coerceAtLeast(topSafePx)
        return y.coerceIn(topSafePx, maxY)
    }
}
