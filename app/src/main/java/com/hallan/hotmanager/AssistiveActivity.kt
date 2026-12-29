package com.hallan.hotmanager

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/**
 * Assistance Studio: Floating Assistive Button + Floating Navigation Bar + Quick Tools Customizer.
 */
class AssistiveActivity : BaseActivity() {

    private lateinit var col: LinearLayout

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = newRoot("Assistance", listOf("sliders" to { showToolsPicker() }))
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 14), U.dp(context, 12), U.dp(context, 14), U.dp(context, 28))
        }
        root.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        addBanner(root)
        setContentView(root)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun refreshLive() {
        if (AssistivePrefs.isEnabled(this) && AssistivePrefs.hasOverlayPermission(this)) {
            AssistiveOverlayService.startOrRefresh(this)
        }
    }

    private fun render() {
        val t = Th.cur
        col.removeAllViews()

        val overlayOk = AssistivePrefs.hasOverlayPermission(this)
        val accOk = AppLockStore.isAccessibilityEnabled(this)
        val enabled = AssistivePrefs.isEnabled(this) && overlayOk
        val accent = AssistivePrefs.accentColor(this)

        // Live Preview Hero Card
        val previewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF14182B.toInt(), 0xFF1E223A.toInt())).apply {
                cornerRadius = U.dp(context, 18).toFloat()
                setStroke(U.dp(context, 1), (accent and 0x00FFFFFF) or 0x55000000)
            }
            setPadding(U.dp(context, 16), U.dp(context, 16), U.dp(context, 16), U.dp(context, 16))
        }
        previewCard.addView(U.eyebrow(this, "LIVE FLOATING PREVIEW", accent))
        val previewRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, U.dp(context, 14), 0, U.dp(context, 10))
        }

        // Mini Ball Preview
        val bSize = U.dp(this, AssistivePrefs.sizeDp(this))
        val bStyle = AssistivePrefs.ballStyle(this)
        val bPreview = FrameLayout(this).apply {
            alpha = AssistivePrefs.clampOpacity(AssistivePrefs.opacityPct(this))
            background = when (bStyle) {
                2 -> GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xBB090C14.toInt()); setStroke(U.dp(context, 3), accent) }
                4 -> GradientDrawable().apply { cornerRadius = U.dp(context, 14).toFloat(); setColor(0xDD1A1F33.toInt()); setStroke(U.dp(context, 2), accent) }
                5 -> GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(accent, 0xFF7C4DFF.toInt())).apply { shape = GradientDrawable.OVAL; setStroke(U.dp(context, 2), 0x66FFFFFF) }
                else -> GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC1B2030.toInt()); setStroke(U.dp(context, 2), accent) }
            }
            addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = if (bStyle == 4) GradientDrawable.RECTANGLE else GradientDrawable.OVAL
                    cornerRadius = U.dp(context, 6).toFloat()
                    setColor(if (bStyle == 2 || bStyle == 3 || bStyle == 4) accent else Color.WHITE)
                }
            }, FrameLayout.LayoutParams((bSize * 0.42f).toInt(), (bSize * 0.42f).toInt(), Gravity.CENTER))
        }
        previewRow.addView(bPreview, LinearLayout.LayoutParams(bSize, bSize).apply { rightMargin = U.dp(this@AssistiveActivity, 14) })

        // Mini Nav Bar Preview
        val barStyle = AssistivePrefs.barStyle(this)
        val barPreview = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            alpha = AssistivePrefs.clampOpacity(AssistivePrefs.opacityPct(this))
            background = GradientDrawable().apply {
                cornerRadius = U.dp(context, 20).toFloat()
                setColor(when (barStyle) {
                    1 -> 0xE8F3F5FA.toInt()
                    3 -> 0x44000000
                    else -> 0xE6141824.toInt()
                })
                setStroke(U.dp(context, if (barStyle == 2) 2 else 1), if (barStyle == 2) accent else 0x44FFFFFF)
            }
            setPadding(U.dp(context, 10), U.dp(context, 8), U.dp(context, 10), U.dp(context, 8))
            val fg = if (barStyle == 1) 0xFF1A1F2C.toInt() else Color.WHITE
            listOf("back", "home", "layers", "lock", "image").forEach { ic ->
                addView(Icons.IconView(context, ic, fg), LinearLayout.LayoutParams(U.dp(context, 18), U.dp(context, 18)).apply {
                    setMargins(U.dp(this@AssistiveActivity, 5), 0, U.dp(this@AssistiveActivity, 5), 0)
                })
            }
        }
        previewRow.addView(barPreview)
        previewCard.addView(previewRow)
        previewCard.addView(U.text(this, if (enabled) "Floating Assistance is ON" else "Tap the switch below to turn ON", 11.5f, 0xCCFFFFFF.toInt()))
        col.addView(previewCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@AssistiveActivity, 12) })

        // Master Enable + Permissions Card
        val ctrlCard = card()
        ctrlCard.addView(switchRow("Enable Floating Assistance", "Show draggable button & navigation bar over any app", enabled) { on ->
            if (on && !AssistivePrefs.hasOverlayPermission(this)) {
                toast("Grant 'Display over other apps' first")
                requestOverlayPermission()
                render()
            } else if (on) {
                AssistiveOverlayService.startOrRefresh(this)
                toast("Floating Assistance started")
                render()
            } else {
                AssistiveOverlayService.stop(this)
                toast("Floating Assistance stopped")
                render()
            }
        })
        ctrlCard.addView(actionRow(
            "Overlay Permission",
            if (overlayOk) "Granted — can float above other apps" else "Required to draw floating button & nav bar",
            if (overlayOk) "OK" else "Grant"
        ) { requestOverlayPermission() })
        ctrlCard.addView(actionRow(
            "Accessibility Service",
            if (accOk) "Active — Back, Home, Recents, Lock & Screenshot ready" else "Required for global navigation bar & screenshots",
            if (accOk) "Active" else "Enable"
        ) { AppLockStore.openAccessibilitySettings(this) })
        col.addView(ctrlCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@AssistiveActivity, 12) })

        // Display Mode + Bar Options
        col.addView(U.eyebrow(this, "DISPLAY MODE & STYLES", t.accent).apply { setPadding(U.dp(context, 4), 0, 0, U.dp(context, 6)) })
        val styleCard = card()
        styleCard.addView(U.text(this, "Floating Mode", 12.5f, t.text).apply { typeface = Fonts.face(Typeface.BOLD); setPadding(0, U.dp(context, 4), 0, U.dp(context, 6)) })
        styleCard.addView(chips(AssistivePrefs.MODE_LABELS.toList(), AssistivePrefs.mode(this)) { idx ->
            AssistivePrefs.setMode(this, idx); refreshLive(); render()
        })

        styleCard.addView(U.text(this, "Floating Button Style (6)", 12.5f, t.text).apply { typeface = Fonts.face(Typeface.BOLD); setPadding(0, U.dp(context, 10), 0, U.dp(context, 6)) })
        styleCard.addView(chips(AssistivePrefs.BALL_STYLES.toList(), AssistivePrefs.ballStyle(this)) { idx ->
            AssistivePrefs.setBallStyle(this, idx); refreshLive(); render()
        })

        styleCard.addView(U.text(this, "Floating Nav Bar Style (4)", 12.5f, t.text).apply { typeface = Fonts.face(Typeface.BOLD); setPadding(0, U.dp(context, 10), 0, U.dp(context, 6)) })
        styleCard.addView(chips(AssistivePrefs.BAR_STYLES.toList(), AssistivePrefs.barStyle(this)) { idx ->
            AssistivePrefs.setBarStyle(this, idx); refreshLive(); render()
        })

        styleCard.addView(switchRow("Vertical Navigation Bar", "Dock buttons vertically along the screen edge", AssistivePrefs.barVertical(this)) { on ->
            AssistivePrefs.setBarVertical(this, on); refreshLive()
        })

        styleCard.addView(U.text(this, "Accent Color", 12.5f, t.text).apply { typeface = Fonts.face(Typeface.BOLD); setPadding(0, U.dp(context, 6), 0, U.dp(context, 6)) })
        val cRow = LinearLayout(this)
        AssistivePrefs.ACCENT_COLORS.forEach { colInt ->
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colInt)
                    setStroke(U.dp(context, if (accent == colInt) 3 else 1), if (accent == colInt) Color.WHITE else 0x44FFFFFF)
                }
                setOnClickListener { AssistivePrefs.setAccentColor(this@AssistiveActivity, colInt); refreshLive(); render() }
            }
            cRow.addView(dot, LinearLayout.LayoutParams(U.dp(this, 30), U.dp(this, 30)).apply { rightMargin = U.dp(this@AssistiveActivity, 8) })
        }
        styleCard.addView(cRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@AssistiveActivity, 6) })
        col.addView(styleCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@AssistiveActivity, 12) })

        // Size / Opacity / Behavior
        col.addView(U.eyebrow(this, "BEHAVIOR & GESTURES", t.accent).apply { setPadding(U.dp(context, 4), 0, 0, U.dp(context, 6)) })
        val behCard = card()
        behCard.addView(sliderRow("Button Size", 40, 72, AssistivePrefs.sizeDp(this), { "${it}dp" }) { v ->
            AssistivePrefs.setSizeDp(this, v); refreshLive()
        })
        behCard.addView(sliderRow("Opacity", 35, 100, AssistivePrefs.opacityPct(this), { "$it%" }) { v ->
            AssistivePrefs.setOpacityPct(this, v); refreshLive()
        })
        behCard.addView(switchRow("Auto Snap to Edge", "Magnetically dock the floating ball to left/right edge", AssistivePrefs.autoSnap(this)) { on ->
            AssistivePrefs.setAutoSnap(this, on)
        })
        behCard.addView(switchRow("Idle Auto-Dim", "Softly fade the button after 3 seconds of inactivity", AssistivePrefs.autoDim(this)) { on ->
            AssistivePrefs.setAutoDim(this, on); refreshLive()
        })
        behCard.addView(actionRow("Double-Tap Action", AssistivePrefs.GESTURE_ACTIONS[AssistivePrefs.doubleTapAction(this)], "Change") {
            AlertDialog.Builder(this).setTitle("Double-Tap Action")
                .setItems(AssistivePrefs.GESTURE_ACTIONS) { _, w -> AssistivePrefs.setDoubleTapAction(this, w); render() }.show()
        })
        behCard.addView(actionRow("Long-Press Action", AssistivePrefs.GESTURE_ACTIONS[AssistivePrefs.longPressAction(this)], "Change") {
            AlertDialog.Builder(this).setTitle("Long-Press Action")
                .setItems(AssistivePrefs.GESTURE_ACTIONS) { _, w -> AssistivePrefs.setLongPressAction(this, w); render() }.show()
        })
        behCard.addView(actionRow("Quick Tools Panel (${AssistivePrefs.enabledTools(this).size}/${AssistivePrefs.ALL_TOOL_KEYS.size})", "Choose which buttons appear in the expanded floating menu", "Edit") {
            showToolsPicker()
        })
        col.addView(behCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@AssistiveActivity, 12) })

        // Quick Test Buttons
        val btnRow = LinearLayout(this)
        btnRow.addView(U.button(this, "Open Floating Panel") {
            if (!AssistivePrefs.hasOverlayPermission(this)) requestOverlayPermission()
            else {
                AssistivePrefs.setEnabled(this, true)
                startService(Intent(this, AssistiveOverlayService::class.java).setAction(AssistiveOverlayService.ACTION_OPEN_PANEL))
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = U.dp(this@AssistiveActivity, 6) })
        btnRow.addView(U.button(this, "Toggle Torch") {
            val on = AssistiveOverlayService.toggleTorch(this)
            toast(if (on) "Flashlight ON" else "Flashlight OFF")
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(btnRow)
    }

    private fun showToolsPicker() {
        val current = AssistivePrefs.enabledTools(this).toMutableSet()
        val labels = AssistivePrefs.ALL_TOOL_KEYS.map { it.second }.toTypedArray()
        val checked = AssistivePrefs.ALL_TOOL_KEYS.map { current.contains(it.first) }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle("Customize Quick Tools")
            .setMultiChoiceItems(labels, checked) { _, idx, on ->
                val key = AssistivePrefs.ALL_TOOL_KEYS[idx].first
                if (on) current.add(key) else current.remove(key)
            }
            .setPositiveButton("Save") { _, _ ->
                if (current.isEmpty()) current.add("back")
                AssistivePrefs.setEnabledTools(this, current)
                refreshLive()
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun requestOverlayPermission() {
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }.onFailure { toast("Cannot open overlay settings") }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = U.cardBg(context, Th.cur.surface, 16)
        setPadding(U.dp(context, 14), U.dp(context, 10), U.dp(context, 14), U.dp(context, 10))
    }

    private fun chips(labels: List<String>, activeIdx: Int, onPick: (Int) -> Unit): View {
        val t = Th.cur
        val row = LinearLayout(this)
        labels.forEachIndexed { idx, lbl ->
            val on = idx == activeIdx
            val tv = TextView(this).apply {
                text = lbl; textSize = 11.5f; typeface = Fonts.face(Typeface.BOLD)
                setTextColor(if (on) Color.WHITE else t.text)
                background = U.ripple(context, U.round(context, if (on) t.accent else t.bg, 10), 0x33FFFFFF)
                setPadding(U.dp(context, 11), U.dp(context, 7), U.dp(context, 11), U.dp(context, 7))
                setOnClickListener { onPick(idx) }
            }
            row.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = U.dp(this@AssistiveActivity, 6) })
        }
        return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun switchRow(title: String, sub: String, on: Boolean, fn: (Boolean) -> Unit): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, U.dp(context, 8), 0, U.dp(context, 8))
        val c = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(U.text(context, title, 14f, Th.cur.text).apply { typeface = Fonts.face(Typeface.BOLD) })
            addView(U.text(context, sub, 11.5f, Th.cur.sub))
        }
        addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        addView(Switch(context).apply {
            isChecked = on
            setOnCheckedChangeListener { _, checked -> fn(checked) }
        })
    }

    private fun actionRow(title: String, sub: String, btn: String, fn: () -> Unit): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, U.dp(context, 8), 0, U.dp(context, 8))
        val c = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(U.text(context, title, 13.5f, Th.cur.text).apply { typeface = Fonts.face(Typeface.BOLD) })
            addView(U.text(context, sub, 11.5f, Th.cur.sub))
        }
        addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        addView(U.text(context, btn, 11.5f, Color.WHITE).apply {
            typeface = Fonts.face(Typeface.BOLD)
            background = U.round(context, Th.cur.accent, 9)
            setPadding(U.dp(context, 12), U.dp(context, 6), U.dp(context, 12), U.dp(context, 6))
            setOnClickListener { fn() }
        })
    }

    private fun sliderRow(label: String, minVal: Int, maxVal: Int, cur: Int, fmt: (Int) -> String, onChange: (Int) -> Unit): View {
        val t = Th.cur
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, U.dp(context, 6), 0, U.dp(context, 4)) }
        val hdr = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val vt = U.text(this, fmt(cur), 12f, t.accent).apply { typeface = Fonts.face(Typeface.BOLD) }
        hdr.addView(U.text(this, label, 13f, t.text).apply { typeface = Fonts.face(Typeface.BOLD) }, LinearLayout.LayoutParams(0, -2, 1f))
        hdr.addView(vt)
        box.addView(hdr)
        box.addView(SeekBar(this).apply {
            max = (maxVal - minVal).coerceAtLeast(1)
            progress = (cur - minVal).coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = minVal + p
                    vt.text = fmt(v)
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        return box
    }
}
