package com.hallan.hotmanager

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.OverScroller
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class LauncherTheme(
    val name: String,
    val accent: Int,
    val secondary: Int,
    val glassFillTint: Int,
    val glassStrokeTint: Int,
    val defaultWallpaperIdx: Int
)

data class LauncherFontSpec(
    val name: String,
    val sample: String,
    val assetReg: String?,
    val assetBold: String?,
    val family: String?,
    val isBoldDefault: Boolean = false
)

object LauncherPrefs {
    private const val PREF = "mwc_launcher"
    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    val WALLPAPER_NAMES = listOf(
        "Liquid Aurora",
        "Glass Cobalt",
        "Sunset Liquid",
        "Cyber Prism",
        "Midnight Emerald",
        "Crimson Liquid",
        "Custom Gallery"
    )

    val THEMES = listOf(
        LauncherTheme("Liquid Sapphire", 0xFF38BDF8.toInt(), 0xFF0284C7.toInt(), Color.rgb(225, 244, 255), Color.WHITE, 0),
        LauncherTheme("Crimson Red", 0xFFFF2D55.toInt(), 0xFFB91C1C.toInt(), Color.rgb(255, 224, 232), 0xFFFF8FA3.toInt(), 5),
        LauncherTheme("Emerald Aurora", 0xFF10B981.toInt(), 0xFF047857.toInt(), Color.rgb(218, 255, 240), 0xFFA7F3D0.toInt(), 4),
        LauncherTheme("Royal Amethyst", 0xFFA855F7.toInt(), 0xFF6D28D9.toInt(), Color.rgb(240, 228, 255), 0xFFD8B4FE.toInt(), 3),
        LauncherTheme("Solar Amber", 0xFFFF9F0A.toInt(), 0xFFD97706.toInt(), Color.rgb(255, 243, 214), 0xFFFDE68A.toInt(), 2),
        LauncherTheme("Cyber Neon", 0xFF00E5FF.toInt(), 0xFFAA00FF.toInt(), Color.rgb(210, 250, 255), 0xFF67E8F9.toInt(), 3),
        LauncherTheme("Rose Quartz", 0xFFFB7185.toInt(), 0xFFBE185D.toInt(), Color.rgb(255, 228, 236), 0xFFFBCFE8.toInt(), 2),
        LauncherTheme("Obsidian Matte", 0xFF94A3B8.toInt(), 0xFF334155.toInt(), Color.rgb(30, 41, 59), 0xFFCBD5E1.toInt(), 4),
        LauncherTheme("Arctic Crystal", 0xFF60A5FA.toInt(), 0xFF93C5FD.toInt(), Color.rgb(248, 250, 252), Color.WHITE, 1),
        LauncherTheme("Sunset Coral", 0xFFFF5A1F.toInt(), 0xFFE11D48.toInt(), Color.rgb(255, 235, 224), 0xFFFDBA74.toInt(), 2),
        LauncherTheme("Deep Indigo", 0xFF6366F1.toInt(), 0xFF312E81.toInt(), Color.rgb(224, 231, 255), 0xFFA5B4FC.toInt(), 1),
        LauncherTheme("Mint Frost", 0xFF2DD4BF.toInt(), 0xFF0F766E.toInt(), Color.rgb(204, 251, 241), 0xFF99F6E4.toInt(), 0)
    )

    val FONTS = listOf(
        LauncherFontSpec("Inter Clean", "Balanced modern UI", "Inter-Regular.ttf", "Inter-Bold.ttf", null),
        LauncherFontSpec("Space Grotesk", "Geometric display", "SpaceGrotesk-Regular.ttf", "SpaceGrotesk-Bold.ttf", null),
        LauncherFontSpec("JetBrains Mono", "Technical precision", "JetBrainsMono-Regular.ttf", "JetBrainsMono-Bold.ttf", null),
        LauncherFontSpec("Roboto Clean", "Crisp Android sans", null, null, "sans-serif"),
        LauncherFontSpec("SF Light", "Thin airy glass", null, null, "sans-serif-light"),
        LauncherFontSpec("Display Black", "Heavy bold punch", null, null, "sans-serif-black", true),
        LauncherFontSpec("Condensed Pro", "Compact narrow fit", null, null, "sans-serif-condensed"),
        LauncherFontSpec("Editorial Serif", "Classic magazine", null, null, "serif"),
        LauncherFontSpec("Rounded Casual", "Friendly warm feel", null, null, "casual"),
        LauncherFontSpec("Classic Medium", "Medium crisp legibility", null, null, "sans-serif-medium")
    )

    val TRANSITION_NAMES = listOf("Classic Slide", "Depth Zoom", "Cube Turn", "Soft Crossfade")
    val ICON_STYLES = listOf(
        "Liquid Squircle",
        "Crystal Circle",
        "Neon Rim Glow",
        "Frosted Glass Tile",
        "Golden Prestige",
        "Soft Pill Square",
        "Dark Slate Plate",
        "Crimson Glass"
    )
    val ICON_SIZES = listOf("Compact (46dp)", "Balanced (52dp)", "Large (58dp)")
    val FONT_SIZES = listOf("Compact", "Standard", "Large")
    val WALLPAPER_DIMS = listOf("Bright (0%)", "Soft Dim (20%)", "Medium Dim (38%)", "Deep Dark (56%)")

    fun themeIdx(c: Context): Int = p(c).getInt("theme_idx", 0).coerceIn(0, THEMES.lastIndex)
    fun setThemeIdx(c: Context, v: Int) = p(c).edit().putInt("theme_idx", v.coerceIn(0, THEMES.lastIndex)).apply()
    fun currentTheme(c: Context): LauncherTheme = THEMES[themeIdx(c)]

    fun fontIdx(c: Context): Int = p(c).getInt("font_idx", 0).coerceIn(0, FONTS.lastIndex)
    fun setFontIdx(c: Context, v: Int) = p(c).edit().putInt("font_idx", v.coerceIn(0, FONTS.lastIndex)).apply()

    fun fontSizeMode(c: Context): Int = p(c).getInt("font_sz", 1).coerceIn(0, 2)
    fun setFontSizeMode(c: Context, v: Int) = p(c).edit().putInt("font_sz", v.coerceIn(0, 2)).apply()
    fun fontScale(c: Context): Float = when (fontSizeMode(c)) { 0 -> 0.88f; 2 -> 1.15f; else -> 1.0f }

    private val loadedFaces = HashMap<Int, Pair<Typeface, Typeface>>()
    fun typeface(c: Context, bold: Boolean = false, overrideIdx: Int = -1): Typeface {
        val idx = (if (overrideIdx >= 0) overrideIdx else fontIdx(c)).coerceIn(0, FONTS.lastIndex)
        val pair = loadedFaces.getOrPut(idx) {
            val f = FONTS[idx]
            fun loadAsset(n: String?): Typeface? = try {
                n?.let { Typeface.createFromAsset(c.applicationContext.assets, "fonts/$it") }
            } catch (_: Exception) { null }
            val r = loadAsset(f.assetReg) ?: Typeface.create(f.family ?: "sans-serif", if (f.isBoldDefault) Typeface.BOLD else Typeface.NORMAL)
            val b = loadAsset(f.assetBold) ?: Typeface.create(f.family ?: "sans-serif", Typeface.BOLD)
            r to b
        }
        return if (bold) pair.second else pair.first
    }

    fun wallpaperIdx(c: Context): Int = p(c).getInt("wp_idx", 0).coerceIn(0, WALLPAPER_NAMES.lastIndex)
    fun setWallpaperIdx(c: Context, v: Int) = p(c).edit().putInt("wp_idx", v.coerceIn(0, WALLPAPER_NAMES.lastIndex)).apply()

    fun wallpaperDimMode(c: Context): Int = p(c).getInt("wp_dim", 0).coerceIn(0, 3)
    fun setWallpaperDimMode(c: Context, v: Int) = p(c).edit().putInt("wp_dim", v.coerceIn(0, 3)).apply()

    fun customWallpaperFile(c: Context): File = File(c.filesDir, "mwc_launcher_wallpaper.jpg")
    fun hasCustomWallpaper(c: Context): Boolean = customWallpaperFile(c).let { it.exists() && it.length() > 100L }

    fun gridCols(c: Context): Int = p(c).getInt("grid_cols", 4).coerceIn(4, 5)
    fun setGridCols(c: Context, v: Int) = p(c).edit().putInt("grid_cols", v.coerceIn(4, 5)).apply()

    fun gridRows(c: Context): Int = p(c).getInt("grid_rows", 5).coerceIn(4, 6)
    fun setGridRows(c: Context, v: Int) = p(c).edit().putInt("grid_rows", v.coerceIn(4, 6)).apply()

    fun showHomeWidgets(c: Context): Boolean = p(c).getBoolean("home_widgets", true)
    fun setShowHomeWidgets(c: Context, v: Boolean) = p(c).edit().putBoolean("home_widgets", v).apply()

    fun showIconLabels(c: Context): Boolean = p(c).getBoolean("icon_labels", true)
    fun setShowIconLabels(c: Context, v: Boolean) = p(c).edit().putBoolean("icon_labels", v).apply()

    fun showBadges(c: Context): Boolean = p(c).getBoolean("badges", true)
    fun setShowBadges(c: Context, v: Boolean) = p(c).edit().putBoolean("badges", v).apply()

    fun appAnimations(c: Context): Boolean = p(c).getBoolean("anim", true)
    fun setAppAnimations(c: Context, v: Boolean) = p(c).edit().putBoolean("anim", v).apply()

    fun appLibraryEnabled(c: Context): Boolean = p(c).getBoolean("app_lib", true)
    fun setAppLibraryEnabled(c: Context, v: Boolean) = p(c).edit().putBoolean("app_lib", v).apply()

    fun transitionEffect(c: Context): Int = p(c).getInt("trans_fx", 1).coerceIn(0, TRANSITION_NAMES.lastIndex)
    fun setTransitionEffect(c: Context, v: Int) = p(c).edit().putInt("trans_fx", v.coerceIn(0, TRANSITION_NAMES.lastIndex)).apply()

    fun iconShape(c: Context): Int = p(c).getInt("icon_shape", 0).coerceIn(0, ICON_STYLES.lastIndex)
    fun setIconShape(c: Context, v: Int) = p(c).edit().putInt("icon_shape", v.coerceIn(0, ICON_STYLES.lastIndex)).apply()

    fun iconSizeMode(c: Context): Int = p(c).getInt("icon_sz", 1).coerceIn(0, 2)
    fun setIconSizeMode(c: Context, v: Int) = p(c).edit().putInt("icon_sz", v.coerceIn(0, 2)).apply()
    fun iconDp(c: Context): Int = when (iconSizeMode(c)) { 0 -> 46; 2 -> 58; else -> 52 }

    fun use24Hour(c: Context): Boolean = p(c).getBoolean("clock_24h", true)
    fun setUse24Hour(c: Context, v: Boolean) = p(c).edit().putBoolean("clock_24h", v).apply()

    fun searchWebEngine(c: Context): String = p(c).getString("search_eng", "Google (MWCbroWser)") ?: "Google (MWCbroWser)"
    fun setSearchWebEngine(c: Context, v: String) = p(c).edit().putString("search_eng", v).apply()

    fun hiddenPkgs(c: Context): MutableSet<String> =
        HashSet(p(c).getStringSet("hidden_pkgs", emptySet()) ?: emptySet())

    fun setHiddenPkgs(c: Context, set: Set<String>) =
        p(c).edit().putStringSet("hidden_pkgs", HashSet(set)).apply()

    fun pinnedDockPkgs(c: Context): List<String> =
        (p(c).getString("dock_pkgs", "") ?: "").split(",").filter { it.isNotBlank() }

    fun setPinnedDockPkgs(c: Context, list: List<String>) =
        p(c).edit().putString("dock_pkgs", list.distinct().take(4).joinToString(",")).apply()

    fun customFavorites(c: Context): List<Pair<String, String>> {
        val raw = p(c).getString("fav_contacts", "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size >= 2) parts[0] to parts[1] else null
        }
    }

    fun toggleFavoriteContact(c: Context, name: String, phone: String): Boolean {
        val cur = customFavorites(c).toMutableList()
        val idx = cur.indexOfFirst { it.second == phone }
        val added = if (idx >= 0) {
            cur.removeAt(idx); false
        } else {
            cur.add(0, name to phone); true
        }
        p(c).edit().putString("fav_contacts", cur.joinToString("\n") { "${it.first.replace("\t", " ")}\t${it.second}" }).apply()
        return added
    }

    fun localRecents(c: Context): List<Triple<String, String, Long>> {
        val raw = p(c).getString("call_recents", "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").mapNotNull { line ->
            val p3 = line.split("\t")
            if (p3.size >= 3) Triple(p3[0], p3[1], p3[2].toLongOrNull() ?: 0L) else null
        }
    }

    fun pushRecentCall(c: Context, name: String, phone: String) {
        val cur = localRecents(c).toMutableList()
        cur.add(0, Triple(name.ifBlank { phone }, phone, System.currentTimeMillis()))
        val trimmed = cur.take(35)
        p(c).edit().putString("call_recents", trimmed.joinToString("\n") { "${it.first.replace("\t", " ")}\t${it.second}\t${it.third}" }).apply()
    }

    fun clearRecents(c: Context) = p(c).edit().remove("call_recents").apply()

    fun inAppCallScreen(c: Context): Boolean = p(c).getBoolean("in_app_call_ui", true)
    fun setInAppCallScreen(c: Context, v: Boolean) = p(c).edit().putBoolean("in_app_call_ui", v).apply()
}

object GlassUi {
    private var redMwcCache: Bitmap? = null

    /**
     * Generates the MWC Launcher emblem from MWCvpn's artwork (`R.drawable.mwcvpn_bg`),
     * shifting its neon/color hues cleanly to luminous Crimson Red while keeping
     * dark obsidian shadows and bright white highlights intact.
     */
    fun redMwcEmblem(c: Context): Bitmap? {
        redMwcCache?.let { if (!it.isRecycled) return it }
        val rawOpts = BitmapFactory.Options().apply { inSampleSize = 2 }
        val raw = BitmapFactory.decodeResource(c.resources, R.drawable.mwcvpn_bg, rawOpts) ?: return null
        val w = raw.width; val h = raw.height
        val px = IntArray(w * h)
        raw.getPixels(px, 0, w, 0, 0, w, h)
        raw.recycle()
        for (i in px.indices) {
            val p = px[i]
            val a = (p ushr 24) and 0xFF
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val hi = max(r, max(g, b))
            val lo = min(r, min(g, b))
            val chroma = hi - lo
            val nr = hi.coerceIn(0, 255)
            val ng = (lo + (chroma * 0.06f).toInt()).coerceIn(0, 255)
            val nb = (lo + (chroma * 0.11f).toInt()).coerceIn(0, 255)
            px[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            it.setPixels(px, 0, w, 0, 0, w, h)
            redMwcCache = it
        }
    }

    fun card(c: Context, alphaFill: Int = 0x38, strokeAlpha: Int = 0x58, radiusDp: Float = 22f): GradientDrawable {
        val th = LauncherPrefs.currentTheme(c)
        val tint = th.glassFillTint
        val st = th.glassStrokeTint
        val tr = Color.red(tint); val tg = Color.green(tint); val tb = Color.blue(tint)
        val sr = Color.red(st); val sg = Color.green(st); val sb = Color.blue(st)
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.argb(min(255, alphaFill + 22), tr, tg, tb),
                Color.argb(alphaFill, tr, tg, tb),
                Color.argb(max(14, alphaFill - 10), (tr * 0.22f).toInt(), (tg * 0.22f).toInt(), (tb * 0.28f).toInt())
            )
        ).apply {
            cornerRadius = U.dp(c, radiusDp.roundToInt()).toFloat()
            setStroke(max(1, U.dp(c, 1)), Color.argb(strokeAlpha, sr, sg, sb))
        }
    }

    fun darkGlass(c: Context, alphaFill: Int = 0x62, strokeAlpha: Int = 0x45, radiusDp: Float = 22f): GradientDrawable {
        val th = LauncherPrefs.currentTheme(c)
        val st = th.glassStrokeTint
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.argb(alphaFill, 20, 28, 46),
                Color.argb(min(255, alphaFill + 26), 8, 12, 22)
            )
        ).apply {
            cornerRadius = U.dp(c, radiusDp.roundToInt()).toFloat()
            setStroke(max(1, U.dp(c, 1)), Color.argb(strokeAlpha, Color.red(st), Color.green(st), Color.blue(st)))
        }
    }

    fun pill(c: Context, color: Int = 0x34FFFFFF, strokeColor: Int = 0x55FFFFFF): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = U.dp(c, 28).toFloat()
            setColor(color)
            setStroke(max(1, U.dp(c, 1)), strokeColor)
        }

    fun themedText(c: Context, text: String, sp: Float, color: Int = Color.WHITE, bold: Boolean = false): TextView =
        TextView(c).apply {
            this.text = text
            textSize = sp * LauncherPrefs.fontScale(c)
            setTextColor(color)
            typeface = LauncherPrefs.typeface(c, bold)
            includeFontPadding = false
        }

    private fun clipPathForStyle(rf: RectF, sizePx: Int, style: Int): Path {
        val rad = when (style) {
            1 -> sizePx * 0.5f        // Crystal Circle
            5 -> sizePx * 0.16f       // Soft Pill Square
            else -> sizePx * 0.25f    // Squircle / Framed Styles
        }
        return Path().apply { addRoundRect(rf, rad, rad, Path.Direction.CW) }
    }

    fun styleIconBitmap(c: Context, rawIcon: Bitmap, sizePx: Int, style: Int): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val padOuter = if (style == 2) max(2f, sizePx * 0.05f) else 0f
        val rf = RectF(padOuter, padOuter, sizePx - padOuter, sizePx - padOuter)
        val path = clipPathForStyle(rf, sizePx, style)
        val theme = LauncherPrefs.currentTheme(c)

        // Outer Neon Halo for style 2 (Neon Rim Glow)
        if (style == 2) {
            val glowP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = max(2.5f, sizePx * 0.055f)
                color = theme.accent
                maskFilter = BlurMaskFilter(max(2f, sizePx * 0.05f), BlurMaskFilter.Blur.NORMAL)
            }
            cv.drawRoundRect(rf, sizePx * 0.24f, sizePx * 0.24f, glowP)
        }

        cv.save()
        cv.clipPath(path)

        val inset = when (style) {
            3 -> sizePx * 0.14f // Frosted Glass Tile
            6 -> sizePx * 0.13f // Dark Slate Plate
            7 -> sizePx * 0.12f // Crimson Glass
            else -> 0f
        }
        when (style) {
            3 -> { // Frosted Glass Tile backdrop
                cv.drawRect(rf, Paint().apply {
                    shader = LinearGradient(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), 0x88FFFFFF.toInt(), 0x3894A3B8, Shader.TileMode.CLAMP)
                })
            }
            6 -> { // Dark Slate Plate backdrop
                cv.drawRect(rf, Paint().apply {
                    shader = LinearGradient(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), 0xFF1E293B.toInt(), 0xFF090D16.toInt(), Shader.TileMode.CLAMP)
                })
            }
            7 -> { // Crimson Glass backdrop
                cv.drawRect(rf, Paint().apply {
                    shader = LinearGradient(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), 0xFFE11D48.toInt(), 0xFF4C0519.toInt(), Shader.TileMode.CLAMP)
                })
            }
        }

        val inner = RectF(rf.left + inset, rf.top + inset, rf.right - inset, rf.bottom - inset)
        if (inset > 0f) {
            val innerPath = Path().apply { addRoundRect(inner, inner.width() * 0.22f, inner.width() * 0.22f, Path.Direction.CW) }
            cv.save()
            cv.clipPath(innerPath)
            cv.drawBitmap(rawIcon, null, inner, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            cv.restore()
        } else {
            cv.drawBitmap(rawIcon, null, inner, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }

        // Specular liquid gloss
        cv.drawRect(rf.left, rf.top, rf.right, rf.top + rf.height() * 0.45f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, rf.top, 0f, rf.top + rf.height() * 0.45f, 0x30FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        })

        // Frame strokes (Golden Prestige / Neon / Glass)
        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            when (style) {
                2 -> { strokeWidth = max(2f, sizePx * 0.045f); color = theme.accent }
                4 -> { strokeWidth = max(2.5f, sizePx * 0.055f); color = 0xFFFFD54F.toInt() }
                7 -> { strokeWidth = max(2f, sizePx * 0.045f); color = 0xFFFF6B8A.toInt() }
                else -> { strokeWidth = max(1.2f, sizePx * 0.025f); color = 0x55FFFFFF }
            }
        }
        cv.drawPath(path, strokeP)
        cv.restore()
        return out
    }

    fun shapeDrawableToIconBitmap(c: Context, drawable: Drawable, sizePx: Int, style: Int): Bitmap {
        val raw = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val cv = Canvas(raw)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(cv)
        val out = styleIconBitmap(c, raw, sizePx, style)
        raw.recycle()
        return out
    }

    fun builtInBadgeBitmap(c: Context, iconName: String, bgColor: Int, sizePx: Int, style: Int): Bitmap {
        val raw = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val cv = Canvas(raw)
        val rf = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        val darkEnd = Color.rgb(
            (Color.red(bgColor) * 0.56f).toInt(),
            (Color.green(bgColor) * 0.56f).toInt(),
            (Color.blue(bgColor) * 0.56f).toInt()
        )
        cv.drawRect(rf, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), bgColor, darkEnd, Shader.TileMode.CLAMP)
        })
        val iv = Icons.IconView(c, iconName, Color.WHITE)
        val pad = (sizePx * 0.22f).toInt()
        val innerSz = max(8, sizePx - pad * 2)
        iv.measure(
            View.MeasureSpec.makeMeasureSpec(innerSz, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(innerSz, View.MeasureSpec.EXACTLY)
        )
        iv.layout(0, 0, innerSz, innerSz)
        cv.save()
        cv.translate(pad.toFloat(), pad.toFloat())
        iv.draw(cv)
        cv.restore()
        val out = styleIconBitmap(c, raw, sizePx, style)
        raw.recycle()
        return out
    }

    /** Safely decodes, EXIF-rotates, and downsamples any gallery image URI to max [maxDim]px. */
    fun decodeGalleryBitmap(c: Context, uri: android.net.Uri, maxDim: Int = 1440): Bitmap? {
        val tmp = File(c.cacheDir, "wp_import_tmp.jpg")
        c.contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        } ?: return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(tmp.path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = BitmapFactory.decodeFile(tmp.path, opts)
        val orient = runCatching {
            ExifInterface(tmp.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        tmp.delete()
        if (bmp == null) return null

        val rot = when (orient) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (rot != 0f) {
            val m = Matrix().apply { postRotate(rot) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
        }
        return bmp
    }
}

object LiquidWallpaperRenderer {
    fun drawWallpaper(cv: Canvas, w: Float, h: Float, idx: Int, customBmp: Bitmap? = null, dimMode: Int = 0) {
        if (idx == 6 && customBmp != null && !customBmp.isRecycled) {
            val s = max(w / max(1, customBmp.width), h / max(1, customBmp.height))
            val dw = customBmp.width * s
            val dh = customBmp.height * s
            cv.drawBitmap(
                customBmp,
                null,
                RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
        } else {
            val (bgTop, bgBot, wave1, wave2, glow) = when (idx) {
                1 -> intArrayOf(0xFF023E8A.toInt(), 0xFF03045E.toInt(), 0xFF0096C7.toInt(), 0xFF00B4D8.toInt(), 0xFF48CAE4.toInt())
                2 -> intArrayOf(0xFF2B052E.toInt(), 0xFF9D174D.toInt(), 0xFFF97316.toInt(), 0xFFFBBF24.toInt(), 0xFFEC4899.toInt())
                3 -> intArrayOf(0xFF090D2E.toInt(), 0xFF2E1065.toInt(), 0xFF00E5FF.toInt(), 0xFFAA00FF.toInt(), 0xFF38BDF8.toInt())
                4 -> intArrayOf(0xFF07111A.toInt(), 0xFF0B221E.toInt(), 0xFF10B981.toInt(), 0xFF0F766E.toInt(), 0xFF34D399.toInt())
                5 -> intArrayOf(0xFF2A040E.toInt(), 0xFF7F1D1D.toInt(), 0xFFE11D48.toInt(), 0xFFFB7185.toInt(), 0xFFFF2D55.toInt())
                else -> intArrayOf(0xFF062C6E.toInt(), 0xFF0B5C70.toInt(), 0xFF6B9E1F.toInt(), 0xFF1789B5.toInt(), 0xFFB8C928.toInt())
            }

            cv.drawRect(0f, 0f, w, h, Paint().apply {
                shader = LinearGradient(0f, 0f, w * 0.4f, h, bgTop, bgBot, Shader.TileMode.CLAMP)
            })

            val p1 = Path().apply {
                moveTo(0f, h * 0.34f)
                cubicTo(w * 0.32f, h * 0.20f, w * 0.68f, h * 0.56f, w, h * 0.38f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            cv.drawPath(p1, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, h * 0.25f, w, h * 0.95f, wave1, bgBot, Shader.TileMode.CLAMP)
                alpha = 215
            })

            val p2 = Path().apply {
                moveTo(0f, h * 0.56f)
                cubicTo(w * 0.35f, h * 0.42f, w * 0.62f, h * 0.78f, w, h * 0.54f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            cv.drawPath(p2, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(w * 0.2f, h * 0.48f, w * 0.9f, h, wave2, bgTop, Shader.TileMode.CLAMP)
                alpha = 210
            })

            cv.drawCircle(w * 0.78f, h * 0.32f, max(w, h) * 0.46f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(w * 0.78f, h * 0.32f, max(w, h) * 0.46f, (glow and 0xFFFFFF) or 0x77000000, 0x00000000, Shader.TileMode.CLAMP)
            })
            cv.drawCircle(w * 0.18f, h * 0.74f, max(w, h) * 0.42f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(w * 0.18f, h * 0.74f, max(w, h) * 0.42f, (wave1 and 0xFFFFFF) or 0x66000000, 0x00000000, Shader.TileMode.CLAMP)
            })
        }

        val dimAlpha = when (dimMode) { 1 -> 0x33; 2 -> 0x62; 3 -> 0x90; else -> 0x14 }
        cv.drawRect(0f, 0f, w, h, Paint().apply { color = dimAlpha shl 24 })
    }

    fun renderThumbnail(c: Context, idx: Int, w: Int, h: Int): Bitmap {
        val custom = if (idx == 6 && LauncherPrefs.hasCustomWallpaper(c)) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(LauncherPrefs.customWallpaperFile(c).path, opts)
            }.getOrNull()
        } else null
        return Bitmap.createBitmap(max(16, w), max(16, h), Bitmap.Config.ARGB_8888).also { bmp ->
            drawWallpaper(Canvas(bmp), bmp.width.toFloat(), bmp.height.toFloat(), idx, custom, LauncherPrefs.wallpaperDimMode(c))
            custom?.recycle()
        }
    }
}

class LiquidWallpaperView(c: Context, attrs: AttributeSet? = null) : View(c, attrs) {
    private var wpIdx = 0
    private var dimMode = 0
    private var customBmp: Bitmap? = null

    fun refreshFromPrefs() {
        wpIdx = LauncherPrefs.wallpaperIdx(context)
        dimMode = LauncherPrefs.wallpaperDimMode(context)
        customBmp?.let { if (!it.isRecycled) it.recycle() }
        customBmp = if (wpIdx == 6 && LauncherPrefs.hasCustomWallpaper(context)) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
                BitmapFactory.decodeFile(LauncherPrefs.customWallpaperFile(context).path, opts)
            }.getOrNull()
        } else null
        invalidate()
    }

    override fun onDraw(cv: Canvas) {
        LiquidWallpaperRenderer.drawWallpaper(cv, width.toFloat(), height.toFloat(), wpIdx, customBmp, dimMode)
    }
}

data class LauncherAppItem(
    val id: String,
    val label: String,
    val packageName: String?,
    val category: String,
    val installTime: Long,
    val isBuiltIn: Boolean = false,
    val builtInIcon: String = "box",
    val builtInColor: Int = 0xFF00B0FF.toInt()
)

object LauncherRepository {
    fun loadAllApps(c: Context): List<LauncherAppItem> {
        val out = ArrayList<LauncherAppItem>()
        out.add(LauncherAppItem("builtin:home", "Hallan Home", c.packageName, "Hallan Suite", Long.MAX_VALUE, true, "home", 0xFFFF5A1F.toInt()))
        out.add(LauncherAppItem("builtin:contacts", "Liquide Contacts", null, "Social & Communication", Long.MAX_VALUE - 1, true, "user", 0xFF34C759.toInt()))
        out.add(LauncherAppItem("builtin:browser", "MWCbroWser", null, "Productivity", Long.MAX_VALUE - 2, true, "globe", 0xFFE91E63.toInt()))
        out.add(LauncherAppItem("builtin:vpn", "MWCvpn", null, "Hallan Suite", Long.MAX_VALUE - 3, true, "shield", 0xFF00D4FF.toInt()))
        out.add(LauncherAppItem("builtin:editor", "MWeditor", null, "Photos & Images", Long.MAX_VALUE - 4, true, "wand", 0xFF7C4DFF.toInt()))
        out.add(LauncherAppItem("builtin:applock", "APPLock", null, "Hallan Suite", Long.MAX_VALUE - 5, true, "lock", 0xFF7E57C2.toInt()))
        out.add(LauncherAppItem("builtin:vault", "Baby Box", null, "Hallan Suite", Long.MAX_VALUE - 6, true, "baby", 0xFF9C27B0.toInt()))
        out.add(LauncherAppItem("builtin:music", "Music Player", null, "Music & Audio", Long.MAX_VALUE - 7, true, "music", 0xFFFF2D55.toInt()))
        out.add(LauncherAppItem("builtin:gallery", "Gallery", null, "Photos & Images", Long.MAX_VALUE - 8, true, "image", 0xFFFF9500.toInt()))
        out.add(LauncherAppItem("builtin:wallpapers", "Wallpapers", null, "Hallan Suite", Long.MAX_VALUE - 9, true, "backdrop", 0xFF00BFA5.toInt()))
        out.add(LauncherAppItem("builtin:settings", "Launcher Settings", null, "Hallan Suite", Long.MAX_VALUE - 10, true, "settings", 0xFFE11D48.toInt()))

        val pm = c.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
        val seenPkg = HashSet<String>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == c.packageName || !seenPkg.add(pkg)) continue
            val label = runCatching { ri.loadLabel(pm)?.toString() }.getOrNull()?.ifBlank { pkg } ?: pkg
            val pi = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()
            val installTime = pi?.firstInstallTime ?: 0L
            val appInfo = ri.activityInfo?.applicationInfo
            val cat = classifyApp(pkg, label, appInfo)
            out.add(LauncherAppItem(pkg, label, pkg, cat, installTime, false))
        }
        return out
    }

    private fun classifyApp(pkg: String, label: String, ai: ApplicationInfo?): String {
        val p = pkg.lowercase(Locale.US)
        val l = label.lowercase(Locale.US)
        if (Build.VERSION.SDK_INT >= 26 && ai != null) {
            when (ai.category) {
                ApplicationInfo.CATEGORY_SOCIAL -> return "Social & Communication"
                ApplicationInfo.CATEGORY_IMAGE -> return "Photos & Images"
                ApplicationInfo.CATEGORY_VIDEO -> return "Movies & Video"
                ApplicationInfo.CATEGORY_AUDIO -> return "Music & Audio"
                ApplicationInfo.CATEGORY_PRODUCTIVITY -> return "Productivity"
            }
        }
        return when {
            p.contains("whatsapp") || p.contains("telegram") || p.contains("instagram") || p.contains("facebook") ||
                p.contains("messenger") || p.contains("snapchat") || p.contains("dialer") || p.contains("contacts") ||
                p.contains("messaging") || p.contains("mms") || p.contains("twitter") || p.contains("discord") ||
                l.contains("chat") || l.contains("phone") || l.contains("message") -> "Social & Communication"
            p.contains("camera") || p.contains("gallery") || p.contains("photos") || p.contains("snapseed") ||
                l.contains("camera") || l.contains("photo") || l.contains("gallery") -> "Photos & Images"
            p.contains("youtube") || p.contains("netflix") || p.contains("vlc") || p.contains("mxtech") ||
                p.contains("tiktok") || p.contains("video") || l.contains("tv") || l.contains("video") -> "Movies & Video"
            p.contains("spotify") || p.contains("music") || p.contains("audio") || p.contains("podcast") ||
                p.contains("soundcloud") || l.contains("music") -> "Music & Audio"
            p.contains("mail") || p.contains("gmail") || p.contains("calendar") || p.contains("docs") ||
                p.contains("drive") || p.contains("notes") || p.contains("office") || p.contains("chrome") ||
                p.contains("browser") || p.contains("calculator") || p.contains("clock") || l.contains("notes") -> "Productivity"
            else -> "Other"
        }
    }

    fun buildIconBitmap(c: Context, item: LauncherAppItem, sizePx: Int, style: Int): Bitmap {
        if (item.id == "builtin:settings") {
            val redBmp = GlassUi.redMwcEmblem(c)
            if (redBmp != null) return GlassUi.styleIconBitmap(c, redBmp, sizePx, style)
        }
        if (item.id == "builtin:vpn") {
            val vpnBmp = BitmapFactory.decodeResource(c.resources, R.drawable.mwcvpn_bg)
            if (vpnBmp != null) {
                val out = GlassUi.styleIconBitmap(c, vpnBmp, sizePx, style)
                vpnBmp.recycle()
                return out
            }
        }
        if (item.isBuiltIn) {
            return GlassUi.builtInBadgeBitmap(c, item.builtInIcon, item.builtInColor, sizePx, style)
        }
        val d = runCatching { item.packageName?.let { c.packageManager.getApplicationIcon(it) } }.getOrNull()
        return if (d != null) {
            GlassUi.shapeDrawableToIconBitmap(c, d, sizePx, style)
        } else {
            GlassUi.builtInBadgeBitmap(c, "box", LauncherPrefs.currentTheme(c).accent, sizePx, style)
        }
    }

    fun launchItem(c: Context, item: LauncherAppItem): Boolean {
        if (item.isBuiltIn) {
            val intent = when (item.id) {
                "builtin:home" -> Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                "builtin:contacts" -> Intent(c, MwcLauncherContactsActivity::class.java)
                "builtin:browser" -> Intent(c, MwcBrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                "builtin:vpn" -> Intent(c, MwcVpnActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                "builtin:editor" -> Intent(c, MwEditorActivity::class.java)
                "builtin:applock" -> Intent(c, AppLockActivity::class.java)
                "builtin:vault" -> Intent(c, VaultActivity::class.java)
                "builtin:music" -> Intent(c, FileListActivity::class.java).putExtra("mode", 2).putExtra("title", "Music")
                "builtin:gallery" -> Intent(c, FileListActivity::class.java).putExtra("mode", 1).putExtra("title", "Images")
                else -> null
            }
            if (intent != null) {
                c.startActivity(intent)
                return true
            }
            return false
        }
        val pkg = item.packageName ?: return false
        val launch = c.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { c.startActivity(launch); true }.getOrDefault(false)
    }
}

/** Live ticking Analog Clock Widget matching Screenshots 4 & 6 with themed accent. */
class LiveAnalogClockView(c: Context) : View(c) {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private val ticker = object : Runnable {
        override fun run() {
            invalidate()
            if (running) handler.postDelayed(this, 1000L)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        handler.post(ticker)
    }

    override fun onDetachedFromWindow() {
        running = false
        handler.removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 4f || h <= 4f) return
        val cx = w / 2f; val cy = h / 2f
        val r = min(w, h) * 0.43f
        val accent = LauncherPrefs.currentTheme(context).accent

        cv.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF8FAFC.toInt() })
        cv.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = max(1.5f, r * 0.035f); color = (accent and 0xFFFFFF) or 0x55000000
        })

        val numP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1E293B.toInt()
            textSize = r * 0.24f
            textAlign = Paint.Align.CENTER
            typeface = LauncherPrefs.typeface(context, true)
        }
        val fm = numP.fontMetrics
        val vOff = -(fm.ascent + fm.descent) / 2f
        for (i in 1..12) {
            val ang = Math.toRadians((i * 30 - 90).toDouble())
            val tr = r * 0.75f
            cv.drawText(i.toString(), (cx + cos(ang) * tr).toFloat(), (cy + sin(ang) * tr + vOff).toFloat(), numP)
        }

        val cal = Calendar.getInstance()
        val sec = cal.get(Calendar.SECOND)
        val min = cal.get(Calendar.MINUTE) + sec / 60f
        val hr = (cal.get(Calendar.HOUR) % 12) + min / 60f

        fun drawHand(deg: Double, len: Float, strokeW: Float, col: Int, tail: Float = 0f) {
            val a = Math.toRadians(deg - 90.0)
            cv.drawLine(
                (cx - cos(a) * tail).toFloat(),
                (cy - sin(a) * tail).toFloat(),
                (cx + cos(a) * len).toFloat(),
                (cy + sin(a) * len).toFloat(),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = col; strokeWidth = strokeW; strokeCap = Paint.Cap.ROUND
                }
            )
        }
        drawHand(hr * 30.0, r * 0.50f, max(3f, r * 0.075f), 0xFF0F172A.toInt())
        drawHand(min * 6.0, r * 0.72f, max(2f, r * 0.055f), 0xFF1E293B.toInt())
        drawHand(sec * 6.0, r * 0.80f, max(1.5f, r * 0.028f), accent, r * 0.16f)
        cv.drawCircle(cx, cy, max(3f, r * 0.05f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
    }
}

/** Live Battery Ring Widget matching Screenshot 4 with launcher font & theme accent. */
class LiveBatteryWidgetView(c: Context) : View(c) {
    private var pct = 90
    private var charging = false

    fun refreshBattery() {
        val bm = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bm?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: 90
        val scale = bm?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = bm?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        pct = if (scale > 0 && level >= 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else 91
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshBattery()
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 8f || h <= 8f) return
        val ringR = min(w, h) * 0.21f
        val rcx = w * 0.34f
        val rcy = h * 0.36f
        val strokeW = max(5f, ringR * 0.24f)

        cv.drawCircle(rcx, rcy, ringR, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; this.strokeWidth = strokeW; color = 0x33FFFFFF
        })
        val arcRect = RectF(rcx - ringR, rcy - ringR, rcx + ringR, rcy + ringR)
        val ringCol = if (pct <= 20 && !charging) 0xFFFF3B30.toInt() else 0xFF34C759.toInt()
        cv.drawArc(arcRect, -90f, 360f * (pct / 100f), false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; this.strokeWidth = strokeW; strokeCap = Paint.Cap.ROUND; color = ringCol
        })
        val pw = ringR * 0.38f; val ph = ringR * 0.56f
        cv.drawRoundRect(RectF(rcx - pw, rcy - ph, rcx + pw, rcy + ph), pw * 0.35f, pw * 0.35f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        cv.drawCircle(rcx, rcy + ph * 0.65f, max(1.5f, pw * 0.18f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0F172A.toInt() })

        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = min(w, h) * 0.24f
            typeface = LauncherPrefs.typeface(context, false)
        }
        cv.drawText("$pct%", w * 0.14f, h * 0.84f, tp)
        if (charging) {
            val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF4ADE80.toInt()
                textSize = min(w, h) * 0.095f
                typeface = LauncherPrefs.typeface(context, true)
            }
            cv.drawText("Charging", w * 0.60f, h * 0.38f, sp)
        }
    }
}

/** Monthly Calendar Glass Widget matching Screenshots 4 & 6. */
object CalendarWidgetFactory {
    fun buildMiniMonthCard(c: Context): LinearLayout {
        val cal = Calendar.getInstance()
        val monthName = SimpleDateFormat("MMMM", Locale.US).format(Date()).uppercase(Locale.US)
        val today = cal.get(Calendar.DAY_OF_MONTH)
        val first = (cal.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
        val offset = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val accent = LauncherPrefs.currentTheme(c).accent

        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.card(c, 0x36, 0x55, 20f)
            setPadding(U.dp(c, 12), U.dp(c, 10), U.dp(c, 12), U.dp(c, 10))
        }
        card.addView(GlassUi.themedText(c, monthName, 11f, Color.WHITE, bold = true).apply {
            setPadding(0, 0, 0, U.dp(c, 4))
        })

        val hdr = LinearLayout(c)
        listOf("M", "T", "W", "T", "F", "S", "S").forEach { d ->
            hdr.addView(GlassUi.themedText(c, d, 9f, 0xBBFFFFFF.toInt(), bold = true).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        card.addView(hdr)

        var day = 1 - offset
        while (day <= maxDay) {
            val row = LinearLayout(c).apply { setPadding(0, U.dp(c, 1), 0, U.dp(c, 1)) }
            for (col in 0..6) {
                val cell = TextView(c).apply {
                    gravity = Gravity.CENTER
                    textSize = 9.5f * LauncherPrefs.fontScale(c)
                    typeface = LauncherPrefs.typeface(c, day == today)
                    if (day in 1..maxDay) {
                        text = day.toString()
                        setTextColor(Color.WHITE)
                        if (day == today) {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(accent)
                            }
                        }
                    } else {
                        text = ""
                    }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, U.dp(c, 16), 1f))
                day++
            }
            card.addView(row)
        }
        return card
    }
}

/** Smooth horizontal snap pager with 4 transition effects (Slide, Depth Zoom, Cube, Crossfade). */
class LauncherPagerView(c: Context) : ViewGroup(c) {
    private val scroller = OverScroller(c)
    private var velocityTracker: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(c).scaledTouchSlop
    private val maxVel = ViewConfiguration.get(c).scaledMaximumFlingVelocity
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var dragging = false
    var currentPage = 0
        private set
    var transitionEffect = 1
        set(value) {
            field = value
            applyPageTransforms()
        }
    var onPageChanged: ((Int) -> Unit)? = null

    fun setCurrentPage(page: Int, smooth: Boolean = true) {
        if (childCount == 0 || width <= 0) {
            currentPage = page.coerceIn(0, max(0, childCount - 1))
            return
        }
        val target = page.coerceIn(0, childCount - 1)
        val dx = target * width - scrollX
        if (smooth) {
            scroller.startScroll(scrollX, 0, dx, 0, 320)
        } else {
            scroller.abortAnimation()
            scrollTo(target * width, 0)
        }
        if (currentPage != target) {
            currentPage = target
            onPageChanged?.invoke(target)
        }
        invalidate()
        applyPageTransforms()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val h = MeasureSpec.getSize(hSpec)
        setMeasuredDimension(w, h)
        val cw = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        val ch = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(cw, ch)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        for (i in 0 until childCount) {
            getChildAt(i).layout(i * w, 0, (i + 1) * w, h)
        }
        val targetX = currentPage.coerceIn(0, max(0, childCount - 1)) * w
        if (scrollX != targetX && scroller.isFinished && !dragging) {
            scrollTo(targetX, 0)
        }
        applyPageTransforms()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (childCount <= 1) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; lastX = ev.x
                dragging = false
                if (!scroller.isFinished) {
                    scroller.abortAnimation()
                    dragging = true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(ev.x - downX)
                val dy = abs(ev.y - downY)
                if (dx > touchSlop && dx > dy * 1.15f) {
                    dragging = true
                    lastX = ev.x
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return dragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (childCount <= 1 || width <= 0) return false
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(ev)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished) scroller.abortAnimation()
                lastX = ev.x
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (lastX - ev.x).toInt()
                lastX = ev.x
                val maxScroll = (childCount - 1) * width
                val nextX = (scrollX + dx).coerceIn(0, maxScroll)
                scrollTo(nextX, 0)
                applyPageTransforms()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val vt = velocityTracker
                vt?.computeCurrentVelocity(1000, maxVel.toFloat())
                val vx = vt?.xVelocity ?: 0f
                val page = when {
                    vx < -450f -> min(childCount - 1, currentPage + 1)
                    vx > 450f -> max(0, currentPage - 1)
                    else -> ((scrollX + width / 2f) / width).toInt().coerceIn(0, childCount - 1)
                }
                setCurrentPage(page, smooth = true)
                dragging = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return true
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, scroller.currY)
            applyPageTransforms()
            postInvalidateOnAnimation()
        }
    }

    private fun applyPageTransforms() {
        val w = width.toFloat()
        if (w <= 0f) return
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val offset = (i * w - scrollX) / w
            when (transitionEffect) {
                1 -> {
                    val sc = (1f - abs(offset) * 0.14f).coerceIn(0.84f, 1f)
                    child.scaleX = sc; child.scaleY = sc
                    child.rotationY = 0f
                    child.alpha = (1f - abs(offset) * 0.35f).coerceIn(0.3f, 1f)
                }
                2 -> {
                    child.pivotX = if (offset < 0f) w else 0f
                    child.pivotY = height / 2f
                    child.rotationY = (-offset * 24f).coerceIn(-30f, 30f)
                    child.scaleX = 1f; child.scaleY = 1f
                    child.alpha = 1f
                }
                3 -> {
                    child.scaleX = 1f; child.scaleY = 1f; child.rotationY = 0f
                    child.alpha = (1f - abs(offset) * 0.72f).coerceIn(0.15f, 1f)
                }
                else -> {
                    child.scaleX = 1f; child.scaleY = 1f; child.rotationY = 0f; child.alpha = 1f
                }
            }
        }
    }
}
