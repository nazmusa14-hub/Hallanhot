package com.hallan.hotmanager

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs

/**
 * Floating Assistance Service providing:
 * - Customizable draggable Floating Assistive Ball (6 styles + edge snap + auto-dim + gestures)
 * - Optional Floating Navigation Bar (horizontal/vertical, 4 themes: Back/Home/Recents/Lock/Shot/Tools)
 * - Expandable Quick Tools Panel (navigation, flashlight, volume, mute, Wi-Fi/BT/Display, MWC apps)
 */
class AssistiveOverlayService : Service() {

    companion object {
        const val ACTION_REFRESH = "com.hallan.hotmanager.ASSISTIVE_REFRESH"
        const val ACTION_OPEN_PANEL = "com.hallan.hotmanager.ASSISTIVE_OPEN_PANEL"
        const val ACTION_STOP = "com.hallan.hotmanager.ASSISTIVE_STOP"
        private const val CH_ID = "hhm_assistive_ch"
        private const val NOTIF_ID = 144

        @Volatile var isRunning: Boolean = false

        fun startOrRefresh(c: Context) {
            val app = c.applicationContext
            if (!AssistivePrefs.hasOverlayPermission(app)) return
            AssistivePrefs.setEnabled(app, true)
            val i = Intent(app, AssistiveOverlayService::class.java).setAction(ACTION_REFRESH)
            runCatching { ContextCompat.startForegroundService(app, i) }
        }

        fun stop(c: Context) {
            val app = c.applicationContext
            AssistivePrefs.setEnabled(app, false)
            runCatching { app.stopService(Intent(app, AssistiveOverlayService::class.java)) }
        }

        fun toggleTorch(c: Context, onState: ((Boolean) -> Unit)? = null): Boolean {
            return runCatching {
                val cm = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val camId = cm.cameraIdList.firstOrNull { id ->
                    val chars = cm.getCameraCharacteristics(id)
                    chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                } ?: error("No flashlight available")
                val next = !torchOn
                cm.setTorchMode(camId, next)
                torchOn = next
                onState?.invoke(next)
                next
            }.getOrDefault(false)
        }

        @Volatile var torchOn: Boolean = false
    }

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var ballView: View? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private var barView: View? = null
    private var barParams: WindowManager.LayoutParams? = null
    private var panelView: View? = null
    private var lastTapAt = 0L
    private var longPressFired = false
    private val dimRunnable = Runnable {
        if (AssistivePrefs.autoDim(this)) {
            ballView?.animate()?.alpha(0.40f)?.setDuration(280L)?.start()
        }
    }
    private val wakeRunnable = Runnable {
        if (AssistivePrefs.isEnabled(this)) rebuildOverlays()
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_OPEN_PANEL -> {
                rebuildOverlays()
                openPanel()
            }
            else -> rebuildOverlays()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        removeAllViews()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun removeAllViews() {
        closePanel()
        ballView?.let { runCatching { wm.removeView(it) } }
        barView?.let { runCatching { wm.removeView(it) } }
        ballView = null; barView = null
    }

    private fun rebuildOverlays() {
        removeAllViews()
        if (!AssistivePrefs.hasOverlayPermission(this) || !AssistivePrefs.isEnabled(this)) {
            stopSelf()
            return
        }
        val mode = AssistivePrefs.mode(this)
        if (mode == AssistivePrefs.MODE_BALL || mode == AssistivePrefs.MODE_BOTH) showBall()
        if (mode == AssistivePrefs.MODE_NAVBAR || mode == AssistivePrefs.MODE_BOTH) showNavBar()
    }

    private fun dm() = resources.displayMetrics
    private fun dp(v: Int): Int = (v * dm().density).toInt()

    // ---------- Floating Ball ----------

    private fun buildBallGraphic(sizePx: Int, styleIdx: Int, accent: Int): View {
        val outer = FrameLayout(this)
        val innerDot = View(this)
        val innerSize = when (styleIdx) {
            3 -> (sizePx * 0.42f).toInt()
            else -> (sizePx * 0.44f).toInt()
        }
        when (styleIdx) {
            0 -> { // Glass Orb
                outer.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xCC262B3A.toInt(), 0xCC11141E.toInt())).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(2), (accent and 0x00FFFFFF) or 0xAA000000.toInt())
                }
                innerDot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xEEFFFFFF.toInt())
                    setStroke(dp(2), accent)
                }
            }
            1 -> { // Classic Halo
                outer.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xCC12141A.toInt())
                    setStroke(dp(1), 0x66FFFFFF)
                }
                innerDot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xEEFFFFFF.toInt())
                }
            }
            2 -> { // Neon Ring
                outer.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xBB090C14.toInt())
                    setStroke(dp(3), accent)
                }
                innerDot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accent)
                }
            }
            3 -> { // Minimal Dot
                outer.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0x66000000)
                }
                innerDot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accent)
                }
            }
            4 -> { // Cyber Squircle
                outer.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xDD1A1F33.toInt(), 0xDD0F172A.toInt())).apply {
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(2), accent)
                }
                innerDot.background = GradientDrawable().apply {
                    cornerRadius = dp(6).toFloat()
                    setColor(accent)
                }
            }
            else -> { // Gradient Pill
                outer.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(accent, 0xFF7C4DFF.toInt())).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(2), 0x66FFFFFF)
                }
                innerDot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xF0FFFFFF.toInt())
                }
            }
        }
        outer.addView(innerDot, FrameLayout.LayoutParams(innerSize, innerSize, Gravity.CENTER))
        return outer
    }

    private fun showBall() {
        val sizePx = dp(AssistivePrefs.sizeDp(this))
        val accent = AssistivePrefs.accentColor(this)
        val styleIdx = AssistivePrefs.ballStyle(this)
        val baseAlpha = AssistivePrefs.clampOpacity(AssistivePrefs.opacityPct(this))
        val view = buildBallGraphic(sizePx, styleIdx, accent).apply { alpha = baseAlpha }

        val lp = WindowManager.LayoutParams(
            sizePx, sizePx, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = AssistivePrefs.ballX(this@AssistiveOverlayService)
            y = AssistivePrefs.clampY(AssistivePrefs.ballY(this@AssistiveOverlayService), sizePx, dm().heightPixels, dp(24), dp(24))
        }

        var downX = 0f; var downY = 0f
        var startX = 0; var startY = 0
        var moved = false
        val longPressTask = Runnable {
            if (!moved) {
                longPressFired = true
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                executeGestureAction(AssistivePrefs.longPressAction(this))
            }
        }
        val singleTapTask = Runnable {
            if (!longPressFired) openPanel()
        }

        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(dimRunnable)
                    v.animate().alpha(baseAlpha).setDuration(120L).start()
                    downX = e.rawX; downY = e.rawY
                    startX = lp.x; startY = lp.y
                    moved = false; longPressFired = false
                    handler.postDelayed(longPressTask, 480L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if (!moved && (abs(dx) > dp(8) || abs(dy) > dp(8))) {
                        moved = true
                        handler.removeCallbacks(longPressTask)
                    }
                    if (moved) {
                        lp.x = startX + dx
                        lp.y = AssistivePrefs.clampY(startY + dy, sizePx, dm().heightPixels, dp(24), dp(24))
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressTask)
                    if (moved) {
                        if (AssistivePrefs.autoSnap(this)) {
                            lp.x = AssistivePrefs.snapToEdgeX(lp.x, sizePx, dm().widthPixels, dp(8))
                            runCatching { wm.updateViewLayout(v, lp) }
                        }
                        AssistivePrefs.saveBallPos(this, lp.x, lp.y)
                    } else if (!longPressFired && e.actionMasked == MotionEvent.ACTION_UP) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapAt < 280L) {
                            handler.removeCallbacks(singleTapTask)
                            lastTapAt = 0L
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            executeGestureAction(AssistivePrefs.doubleTapAction(this))
                        } else {
                            lastTapAt = now
                            handler.postDelayed(singleTapTask, 260L)
                        }
                    }
                    scheduleDim()
                    true
                }
                else -> false
            }
        }

        ballView = view
        ballParams = lp
        runCatching { wm.addView(view, lp) }
        scheduleDim()
    }

    private fun scheduleDim() {
        handler.removeCallbacks(dimRunnable)
        if (AssistivePrefs.autoDim(this)) handler.postDelayed(dimRunnable, 3_000L)
    }

    // ---------- Floating Navigation Bar ----------

    private fun showNavBar() {
        val accent = AssistivePrefs.accentColor(this)
        val style = AssistivePrefs.barStyle(this)
        val vert = AssistivePrefs.barVertical(this)
        val alphaVal = AssistivePrefs.clampOpacity(AssistivePrefs.opacityPct(this))

        val (bgStart, bgEnd, stroke, fg) = when (style) {
            1 -> Quad(0xE8F3F5FA.toInt(), 0xE8E2E7F2.toInt(), 0x44000000, 0xFF1A1F2C.toInt()) // Liquid Light
            2 -> Quad(0xDD111524.toInt(), 0xDD1B1433.toInt(), accent, 0xFFFFFFFF.toInt()) // Neon Accent
            3 -> Quad(0x44000000, 0x44000000, 0x44FFFFFF, 0xEEFFFFFF.toInt()) // Minimal Clear
            else -> Quad(0xE6141824.toInt(), 0xE61D2233.toInt(), 0x44FFFFFF, 0xFFFFFFFF.toInt()) // Glass Dark
        }

        val container = LinearLayout(this).apply {
            orientation = if (vert) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            alpha = alphaVal
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(bgStart, bgEnd)).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(if (style == 2) 2 else 1), stroke)
            }
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        val navItems = listOf(
            "back" to "back",
            "home" to "home",
            "layers" to "recents",
            "lock" to "lock",
            "image" to "screenshot",
            "grid" to "panel"
        )
        val btnSize = dp(38)
        navItems.forEach { (icon, key) ->
            val btn = FrameLayout(this).apply {
                background = U.ripple(this@AssistiveOverlayService, GradientDrawable().apply { cornerRadius = dp(18).toFloat() }, (accent and 0xFFFFFF) or 0x44000000)
                val tint = if (key == "panel") accent else fg
                addView(Icons.IconView(this@AssistiveOverlayService, icon, tint), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (key == "panel") togglePanel() else runTool(key)
                }
            }
            container.addView(btn, LinearLayout.LayoutParams(btnSize, btnSize).apply {
                if (vert) bottomMargin = dp(2) else rightMargin = dp(2)
            })
        }

        // Small drag handle
        val handle = View(this).apply {
            background = GradientDrawable().apply {
                setColor((fg and 0x00FFFFFF) or 0x66000000)
                cornerRadius = dp(3).toFloat()
            }
        }
        val handleLp = if (vert) LinearLayout.LayoutParams(dp(18), dp(5)).apply { topMargin = dp(4) }
        else LinearLayout.LayoutParams(dp(5), dp(18)).apply { leftMargin = dp(4); rightMargin = dp(2) }
        container.addView(handle, handleLp)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val defaultX = if (vert) dp(8) else ((dm().widthPixels - dp(270)) / 2).coerceAtLeast(0)
            val defaultY = (dm().heightPixels - dp(120)).coerceAtLeast(dp(100))
            x = AssistivePrefs.barX(this@AssistiveOverlayService).takeIf { it > 0 } ?: defaultX
            y = AssistivePrefs.barY(this@AssistiveOverlayService).takeIf { it > 0 } ?: defaultY
        }

        var dx0 = 0f; var dy0 = 0f; var sx = 0; var sy = 0
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx0 = e.rawX; dy0 = e.rawY; sx = lp.x; sy = lp.y; true }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (sx + (e.rawX - dx0).toInt()).coerceIn(0, dm().widthPixels - dp(50))
                    lp.y = (sy + (e.rawY - dy0).toInt()).coerceIn(dp(24), dm().heightPixels - dp(50))
                    runCatching { wm.updateViewLayout(container, lp) }
                    true
                }
                MotionEvent.ACTION_UP -> { AssistivePrefs.saveBarPos(this, lp.x, lp.y); true }
                else -> false
            }
        }

        barView = container
        barParams = lp
        runCatching { wm.addView(container, lp) }
    }

    private data class Quad(val a: Int, val b: Int, val c: Int, val d: Int)

    // ---------- Expandable Quick Tools Panel ----------

    private fun togglePanel() {
        if (panelView != null) closePanel() else openPanel()
    }

    private fun closePanel() {
        panelView?.let { runCatching { wm.removeView(it) } }
        panelView = null
    }

    private fun openPanel() {
        if (panelView != null) return
        val accent = AssistivePrefs.accentColor(this)
        val enabled = AssistivePrefs.enabledTools(this)

        val backdrop = FrameLayout(this).apply {
            setBackgroundColor(0x55000000)
            setOnClickListener { closePanel() }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF0151A26.toInt(), 0xF01E2235.toInt())).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), (accent and 0x00FFFFFF) or 0x77000000)
            }
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
        }

        val hdr = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(U.text(this, "Assistance", 14.5f, Color.WHITE).apply { typeface = Fonts.face(Typeface.BOLD) }, LinearLayout.LayoutParams(0, -2, 1f))
        hdr.addView(U.text(this, "Customize", 11.5f, accent).apply {
            typeface = Fonts.face(Typeface.BOLD)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener {
                closePanel()
                startActivity(Intent(this@AssistiveOverlayService, AssistiveActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })
        hdr.addView(U.text(this, "Hide 30s", 11f, 0xCCFFFFFF.toInt()).apply {
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { snooze30s() }
        })
        card.addView(hdr, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val iconFor = mapOf(
            "back" to "back", "home" to "home", "recents" to "layers", "lock" to "lock",
            "screenshot" to "image", "split" to "grid", "notif" to "info", "qs" to "sliders",
            "power" to "close", "torch" to "brightness", "vol_up" to "volume", "vol_down" to "mute",
            "mute" to "volume", "wifi" to "wifi", "bt" to "phone", "display" to "brightness",
            "home_app" to "launcher", "launcher" to "home", "vpn" to "shield", "editor" to "wand"
        )
        val items = AssistivePrefs.ALL_TOOL_KEYS.filter { enabled.contains(it.first) }
        val cols = 4
        val grid = GridLayout(this).apply { columnCount = cols }
        items.forEachIndexed { idx, (key, label) ->
            val active = (key == "torch" && torchOn)
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = U.ripple(this@AssistiveOverlayService, GradientDrawable().apply {
                    setColor(if (active) accent else 0x1EFFFFFF)
                    cornerRadius = dp(14).toFloat()
                }, 0x44FFFFFF)
                setPadding(dp(6), dp(10), dp(6), dp(8))
                addView(Icons.IconView(this@AssistiveOverlayService, iconFor[key] ?: "grid", if (active) Color.BLACK else Color.WHITE),
                    LinearLayout.LayoutParams(dp(20), dp(20)))
                addView(U.text(this@AssistiveOverlayService, label, 9.5f, if (active) Color.BLACK else 0xEEFFFFFF.toInt()).apply {
                    typeface = Fonts.face(Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setPadding(0, dp(4), 0, 0)
                })
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (key != "vol_up" && key != "vol_down" && key != "torch" && key != "mute") closePanel()
                    runTool(key)
                    if (key == "torch") { closePanel(); openPanel() }
                }
            }
            grid.addView(tile, GridLayout.LayoutParams(GridLayout.spec(idx / cols), GridLayout.spec(idx % cols, 1f)).apply {
                width = dp(66)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            })
        }
        card.addView(grid)

        backdrop.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        panelView = backdrop
        runCatching { wm.addView(backdrop, lp) }
    }

    private fun snooze30s() {
        removeAllViews()
        Toast.makeText(this, "Assistance hidden for 30 seconds", Toast.LENGTH_SHORT).show()
        handler.removeCallbacks(wakeRunnable)
        handler.postDelayed(wakeRunnable, 30_000L)
    }

    // ---------- Action Executor ----------

    private fun executeGestureAction(idx: Int) {
        when (idx) {
            0 -> togglePanel()
            1 -> runTool("back")
            2 -> runTool("home")
            3 -> runTool("recents")
            4 -> runTool("screenshot")
            5 -> runTool("lock")
            6 -> runTool("notif")
            7 -> runTool("qs")
            8 -> runTool("power")
            9 -> runTool("torch")
            10 -> snooze30s()
        }
    }

    private fun needAccessibility(): Boolean {
        if (MwcAppLockAccessibilityService.instance != null) return true
        Toast.makeText(this, "Enable Hallan Accessibility service for navigation buttons", Toast.LENGTH_SHORT).show()
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return false
    }

    private fun runTool(key: String) {
        when (key) {
            "back" -> if (needAccessibility()) MwcAppLockAccessibilityService.runGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> if (MwcAppLockAccessibilityService.instance != null) {
                MwcAppLockAccessibilityService.runGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            } else {
                runCatching { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            "recents" -> if (needAccessibility()) MwcAppLockAccessibilityService.runGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "notif" -> if (needAccessibility()) MwcAppLockAccessibilityService.runGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "qs" -> if (needAccessibility()) MwcAppLockAccessibilityService.runGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            "power" -> if (needAccessibility()) MwcAppLockAccessibilityService.runGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            "lock" -> {
                if (Build.VERSION.SDK_INT >= 28 && MwcAppLockAccessibilityService.instance != null) {
                    MwcAppLockAccessibilityService.runGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                } else if (!needAccessibility()) {
                    return
                } else {
                    Toast.makeText(this, "Screen lock requires Android 9+", Toast.LENGTH_SHORT).show()
                }
            }
            "screenshot" -> {
                if (Build.VERSION.SDK_INT >= 28 && MwcAppLockAccessibilityService.instance != null) {
                    MwcAppLockAccessibilityService.runGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                } else {
                    needAccessibility()
                }
            }
            "split" -> {
                if (Build.VERSION.SDK_INT >= 24 && MwcAppLockAccessibilityService.instance != null) {
                    MwcAppLockAccessibilityService.runGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
                } else {
                    needAccessibility()
                }
            }
            "torch" -> {
                val on = toggleTorch(this)
                Toast.makeText(this, if (on) "Flashlight ON" else "Flashlight OFF", Toast.LENGTH_SHORT).show()
            }
            "vol_up" -> runCatching {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            }
            "vol_down" -> runCatching {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            }
            "mute" -> runCatching {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val next = when (am.ringerMode) {
                    AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
                    AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                am.ringerMode = next
                Toast.makeText(this, when (next) {
                    AudioManager.RINGER_MODE_SILENT -> "Silent Mode"
                    AudioManager.RINGER_MODE_VIBRATE -> "Vibrate Mode"
                    else -> "Sound ON"
                }, Toast.LENGTH_SHORT).show()
            }
            "wifi" -> runCatching {
                val act = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
                startActivity(Intent(act).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            "bt" -> runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "display" -> runCatching { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "home_app" -> runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "launcher" -> runCatching { startActivity(Intent(this, MwcLauncherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "vpn" -> runCatching { startActivity(Intent(this, MwcVpnActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "editor" -> runCatching { startActivity(Intent(this, MwEditorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CH_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CH_ID, "Floating Assistance", NotificationManager.IMPORTANCE_MIN).apply {
                        setShowBadge(false)
                        enableLights(false)
                        enableVibration(false)
                        setSound(null, null)
                        lockscreenVisibility = Notification.VISIBILITY_SECRET
                    }
                )
            }
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, AssistiveActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CH_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Assistance Active")
            .setContentText("Tap to customize floating button & nav bar")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .build()
    }
}
