package com.hallan.hotmanager

import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

class MwcLauncherActivity : Activity() {
    private val context get() = this

    private lateinit var rootFrame: FrameLayout
    private lateinit var wallpaperView: LiquidWallpaperView
    private lateinit var mainColumn: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var pager: LauncherPagerView
    private lateinit var pageDots: LinearLayout
    private lateinit var dockBar: LinearLayout
    private lateinit var modalOverlay: FrameLayout

    private var allApps: List<LauncherAppItem> = emptyList()
    private val iconCache = ConcurrentHashMap<String, Bitmap>()
    private val iconExec = Executors.newFixedThreadPool(4)
    private var lastRenderSig = ""

    private var searchQuery = ""
    private var libraryQuery = ""
    private var activeWpPreview = 0
    private var openSheet = 0 // 0=none, 1=settings, 2=wallpapers

    override fun onCreate(b: Bundle?) {
        CrashHandler.install(this)
        super.onCreate(b)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        rootFrame = FrameLayout(this)
        wallpaperView = LiquidWallpaperView(this)
        rootFrame.addView(wallpaperView, FrameLayout.LayoutParams(-1, -1))

        mainColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        topBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(U.dp(this@MwcLauncherActivity, 14), U.dp(this@MwcLauncherActivity, 6), U.dp(this@MwcLauncherActivity, 14), U.dp(this@MwcLauncherActivity, 4))
        }
        rebuildTopBar()
        mainColumn.addView(topBar)

        pager = LauncherPagerView(this).apply {
            transitionEffect = LauncherPrefs.transitionEffect(this@MwcLauncherActivity)
            onPageChanged = { idx -> updateDots(idx) }
        }
        mainColumn.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))

        pageDots = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, U.dp(this@MwcLauncherActivity, 4), 0, U.dp(this@MwcLauncherActivity, 6))
        }
        mainColumn.addView(pageDots, LinearLayout.LayoutParams(-1, -2))

        val dockWrap = FrameLayout(this).apply {
            setPadding(U.dp(this@MwcLauncherActivity, 14), 0, U.dp(this@MwcLauncherActivity, 14), U.dp(this@MwcLauncherActivity, 10))
        }
        dockBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = GlassUi.card(this@MwcLauncherActivity, 0x3C, 0x5E, 26f)
            setPadding(U.dp(this@MwcLauncherActivity, 10), U.dp(this@MwcLauncherActivity, 9), U.dp(this@MwcLauncherActivity, 10), U.dp(this@MwcLauncherActivity, 9))
        }
        dockWrap.addView(dockBar, FrameLayout.LayoutParams(-1, -2))
        mainColumn.addView(dockWrap, LinearLayout.LayoutParams(-1, -2))

        rootFrame.addView(mainColumn, FrameLayout.LayoutParams(-1, -1))

        modalOverlay = FrameLayout(this).apply { visibility = View.GONE }
        rootFrame.addView(modalOverlay, FrameLayout.LayoutParams(-1, -1))

        ViewCompat.setOnApplyWindowInsetsListener(mainColumn) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(sb.left, sb.top, sb.right, sb.bottom)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(modalOverlay) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(sb.left, sb.top, sb.right, sb.bottom)
            insets
        }

        setContentView(rootFrame)
        reloadLauncher(jumpHome = true)
    }

    private fun renderSignature(): String =
        listOf(
            LauncherPrefs.iconShape(this),
            LauncherPrefs.themeIdx(this),
            LauncherPrefs.iconSizeMode(this),
            LauncherPrefs.fontIdx(this),
            LauncherPrefs.fontSizeMode(this),
            LauncherPrefs.showIconLabels(this)
        ).joinToString(":")

    override fun onResume() {
        super.onResume()
        wallpaperView.refreshFromPrefs()
        pager.transitionEffect = LauncherPrefs.transitionEffect(this)
        if (lastRenderSig != renderSignature() || allApps.isEmpty()) {
            restyleChrome()
            reloadLauncher(jumpHome = false)
        }
    }

    override fun onDestroy() {
        iconExec.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (openSheet != 0) {
            closeModalOverlay()
            return
        }
        if (pager.childCount > 1 && pager.currentPage != 1) {
            pager.setCurrentPage(1, smooth = true)
            return
        }
    }

    private fun restyleChrome() {
        wallpaperView.refreshFromPrefs()
        rebuildTopBar()
        dockBar.background = GlassUi.card(this, 0x3C, 0x5E, 26f)
        updateDots(pager.currentPage)
    }

    private fun rebuildTopBar() {
        topBar.removeAllViews()
        topBar.addView(quickTopPill("home", "Hallan Home") { openHallanHome() })
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        topBar.addView(
            quickTopPill("backdrop", "Wallpaper") { openWallpapersSheet() },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = U.dp(this@MwcLauncherActivity, 6) }
        )
        topBar.addView(quickTopPill("settings", "Settings") { openSettingsSheet() })
    }

    private fun openHallanHome() {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        )
        overridePendingTransition(R.anim.fade_in_slight, R.anim.slide_out_right)
    }

    private fun quickTopPill(icon: String, label: String, onClick: () -> Unit): LinearLayout {
        val th = LauncherPrefs.currentTheme(this)
        val stroke = (th.glassStrokeTint and 0xFFFFFF) or 0x62000000
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GlassUi.pill(context, 0x38FFFFFF, stroke)
            setPadding(U.dp(context, 10), U.dp(context, 5), U.dp(context, 11), U.dp(context, 5))
            if (icon == "settings" && GlassUi.redMwcEmblem(context) != null) {
                val badge = ImageView(context).apply {
                    setImageBitmap(GlassUi.redMwcEmblem(context))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
                    clipToOutline = true
                    outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                }
                addView(badge, LinearLayout.LayoutParams(U.dp(context, 14), U.dp(context, 14)).apply {
                    rightMargin = U.dp(context, 5)
                })
            } else {
                addView(Icons.IconView(context, icon, Color.WHITE), LinearLayout.LayoutParams(U.dp(context, 13), U.dp(context, 13)).apply {
                    rightMargin = U.dp(context, 5)
                })
            }
            addView(GlassUi.themedText(context, label, 11f, Color.WHITE, bold = true))
            setOnClickListener { onClick() }
        }
    }

    private fun reloadLauncher(jumpHome: Boolean) {
        val sig = renderSignature()
        if (sig != lastRenderSig) {
            iconCache.clear()
            lastRenderSig = sig
        }
        Thread {
            val loaded = LauncherRepository.loadAllApps(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = loaded
                rebuildPages(jumpHome)
                rebuildDock()
            }
        }.start()
    }

    private fun visibleApps(): List<LauncherAppItem> {
        val hidden = LauncherPrefs.hiddenPkgs(this)
        return allApps.filter { it.id !in hidden }
    }

    private fun bindAppIcon(iv: ImageView, item: LauncherAppItem, sizeDp: Int) {
        val shape = LauncherPrefs.iconShape(this)
        val th = LauncherPrefs.themeIdx(this)
        val sizePx = max(64, U.dp(this, sizeDp))
        val key = "${item.id}:$shape:$th:$sizePx"
        val cached = iconCache[key]
        if (cached != null && !cached.isRecycled) {
            iv.setImageBitmap(cached)
            return
        }
        iv.setImageBitmap(GlassUi.builtInBadgeBitmap(this, if (item.isBuiltIn) item.builtInIcon else "box", item.builtInColor, sizePx, shape))
        iconExec.execute {
            val bmp = LauncherRepository.buildIconBitmap(applicationContext, item, sizePx, shape)
            iconCache[key] = bmp
            iv.post { if (!bmp.isRecycled) iv.setImageBitmap(bmp) }
        }
    }

    private fun launchAppWithAnim(view: View, item: LauncherAppItem) {
        if (LauncherPrefs.appAnimations(this)) {
            view.animate().scaleX(0.88f).scaleY(0.88f).setDuration(75L).withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
            }.start()
        }
        when (item.id) {
            "builtin:wallpapers" -> openWallpapersSheet()
            "builtin:settings" -> openSettingsSheet()
            else -> if (!LauncherRepository.launchItem(this, item)) {
                Toast.makeText(this, "Could not launch ${item.label}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showAppContextMenu(item: LauncherAppItem) {
        val pinned = LauncherPrefs.pinnedDockPkgs(this).toMutableList()
        val isPinned = item.id in pinned
        val opts = ArrayList<String>().apply {
            add("Open ${item.label}")
            if (!item.isBuiltIn) add("App Info")
            add(if (isPinned) "Remove from Dock" else "Pin to Dock")
            if (item.id != "builtin:home" && item.id != "builtin:settings") add("Hide from Home Screen")
            if (!item.isBuiltIn && item.packageName != null) add("Uninstall App")
        }
        AlertDialog.Builder(this)
            .setTitle(item.label)
            .setItems(opts.toTypedArray()) { _, which ->
                when (opts[which]) {
                    "Open ${item.label}" -> launchAppWithAnim(mainColumn, item)
                    "App Info" -> item.packageName?.let { pkg ->
                        runCatching {
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
                        }
                    }
                    "Pin to Dock" -> {
                        if (pinned.size >= 4) pinned.removeAt(0)
                        pinned.add(item.id)
                        LauncherPrefs.setPinnedDockPkgs(this, pinned)
                        rebuildDock()
                    }
                    "Remove from Dock" -> {
                        pinned.remove(item.id)
                        LauncherPrefs.setPinnedDockPkgs(this, pinned)
                        rebuildDock()
                    }
                    "Hide from Home Screen" -> {
                        val h = LauncherPrefs.hiddenPkgs(this)
                        h.add(item.id)
                        LauncherPrefs.setHiddenPkgs(this, h)
                        rebuildPages(jumpHome = false)
                    }
                    "Uninstall App" -> item.packageName?.let { pkg ->
                        runCatching {
                            startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
                        }
                    }
                }
            }.show()
    }

    private fun rebuildPages(jumpHome: Boolean) {
        val prevPage = pager.currentPage
        pager.removeAllViews()

        pager.addView(buildWidgetsPage())

        val apps = visibleApps()
        val cols = LauncherPrefs.gridCols(this)
        val rows = LauncherPrefs.gridRows(this)
        val showHomeWidgets = LauncherPrefs.showHomeWidgets(this)
        val firstPageCap = if (showHomeWidgets) cols * max(2, rows - 2) else cols * rows
        val nextPageCap = cols * rows

        var cursor = 0
        if (apps.isEmpty()) {
            pager.addView(buildHomeAppPage(emptyList(), cols, showHomeWidgets))
        } else {
            val firstSlice = apps.subList(0, min(firstPageCap, apps.size))
            pager.addView(buildHomeAppPage(firstSlice, cols, showHomeWidgets))
            cursor = firstSlice.size
            while (cursor < apps.size) {
                val end = min(apps.size, cursor + nextPageCap)
                pager.addView(buildHomeAppPage(apps.subList(cursor, end), cols, includeWidgets = false))
                cursor = end
            }
        }

        if (LauncherPrefs.appLibraryEnabled(this)) {
            pager.addView(buildAppLibraryPage())
        }

        val target = if (jumpHome) 1 else prevPage.coerceIn(0, max(0, pager.childCount - 1))
        pager.setCurrentPage(target, smooth = false)
        updateDots(target)
    }

    private fun updateDots(active: Int) {
        pageDots.removeAllViews()
        val count = pager.childCount
        val accent = LauncherPrefs.currentTheme(this).accent
        for (i in 0 until count) {
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (i == active) accent else 0x55FFFFFF)
                }
                setOnClickListener { pager.setCurrentPage(i, smooth = true) }
            }
            val sz = U.dp(this, if (i == active) 8 else 6)
            pageDots.addView(dot, LinearLayout.LayoutParams(sz, sz).apply {
                leftMargin = U.dp(this@MwcLauncherActivity, 4)
                rightMargin = U.dp(this@MwcLauncherActivity, 4)
            })
        }
    }

    private fun rebuildDock() {
        dockBar.removeAllViews()
        val custom = LauncherPrefs.pinnedDockPkgs(this)
        val defaultIds = listOf("builtin:contacts", "builtin:browser", "builtin:home", "builtin:editor")
        val ids = if (custom.isNotEmpty()) custom else defaultIds
        val items = ids.mapNotNull { id -> allApps.firstOrNull { it.id == id } }.ifEmpty {
            allApps.take(4)
        }
        val iconDp = LauncherPrefs.iconDp(this).coerceAtMost(54)
        val iconSize = U.dp(this, iconDp)
        items.take(4).forEach { item ->
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            bindAppIcon(iv, item, iconDp)
            val slot = FrameLayout(this).apply {
                addView(iv, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
                setOnClickListener { launchAppWithAnim(this, item) }
                setOnLongClickListener { showAppContextMenu(item); true }
            }
            dockBar.addView(slot, LinearLayout.LayoutParams(0, U.dp(this, 56), 1f))
        }
    }

    // ---------- PAGE 0: Liquid Widgets Screen ----------
    private fun buildWidgetsPage(): View {
        val sc = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 16), U.dp(context, 6), U.dp(context, 16), U.dp(context, 16))
        }

        val resultsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GlassUi.darkGlass(context, 0x7A, 0x50, 20f)
            setPadding(U.dp(context, 10), U.dp(context, 10), U.dp(context, 10), U.dp(context, 10))
        }

        val searchPill = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GlassUi.pill(context, 0x36FFFFFF, 0x5CFFFFFF)
            setPadding(U.dp(context, 14), U.dp(context, 2), U.dp(context, 14), U.dp(context, 2))
            addView(Icons.IconView(context, "search", Color.WHITE), LinearLayout.LayoutParams(U.dp(context, 16), U.dp(context, 16)).apply { rightMargin = U.dp(context, 8) })
            addView(EditText(context).apply {
                hint = "Search apps or web…"
                setText(searchQuery)
                setSingleLine(true)
                textSize = 14f * LauncherPrefs.fontScale(context)
                typeface = LauncherPrefs.typeface(context, false)
                setTextColor(Color.WHITE)
                setHintTextColor(0xBBFFFFFF.toInt())
                background = null
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        searchQuery = s?.toString()?.trim().orEmpty()
                        populateSearchResults(resultsBox, searchQuery)
                    }
                })
            }, LinearLayout.LayoutParams(0, U.dp(context, 38), 1f))
        }
        col.addView(searchPill, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(context, 12) })
        col.addView(resultsBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(context, 12) })

        val sugCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.card(context, 0x38, 0x58, 22f)
            setPadding(U.dp(context, 10), U.dp(context, 12), U.dp(context, 10), U.dp(context, 10))
        }
        val sugGrid = GridLayout(this).apply { columnCount = 4 }
        val sugApps = visibleApps().take(8)
        sugApps.forEachIndexed { idx, item ->
            val tile = buildAppTile(item, showLabel = false, iconDp = LauncherPrefs.iconDp(this).coerceAtMost(52))
            sugGrid.addView(tile, GridLayout.LayoutParams(GridLayout.spec(idx / 4), GridLayout.spec(idx % 4, 1f)).apply {
                width = 0; setMargins(U.dp(context, 4), U.dp(context, 4), U.dp(context, 4), U.dp(context, 4))
            })
        }
        sugCard.addView(sugGrid)
        col.addView(sugCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(context, 14) })

        val calCard = LinearLayout(this).apply {
            background = GlassUi.darkGlass(context, 0x58, 0x45, 22f)
            setPadding(U.dp(context, 14), U.dp(context, 14), U.dp(context, 14), U.dp(context, 14))
            setOnClickListener {
                runCatching {
                    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)
                    startActivity(i)
                }.onFailure { Toast.makeText(context, SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(Date()), Toast.LENGTH_SHORT).show() }
            }
        }
        val leftDay = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val now = Date()
        leftDay.addView(GlassUi.themedText(this, SimpleDateFormat("EEEE", Locale.US).format(now).uppercase(Locale.US), 11f, LauncherPrefs.currentTheme(this).accent, bold = true))
        leftDay.addView(GlassUi.themedText(this, SimpleDateFormat("d", Locale.US).format(now), 28f, Color.WHITE, bold = true))
        leftDay.addView(GlassUi.themedText(this, "Today · Tap to open your Calendar & schedule.", 11.5f, 0xAAFFFFFF.toInt()).apply {
            setPadding(0, U.dp(context, 6), U.dp(context, 8), 0)
        })
        calCard.addView(leftDay, LinearLayout.LayoutParams(0, -2, 1f))
        calCard.addView(CalendarWidgetFactory.buildMiniMonthCard(this).apply { background = null; setPadding(0, 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1.15f))
        col.addView(calCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(context, 14) })

        val botRow = LinearLayout(this)
        val clockBox = FrameLayout(this).apply {
            background = GlassUi.darkGlass(context, 0x58, 0x45, 22f)
            addView(LiveAnalogClockView(context), FrameLayout.LayoutParams(-1, -1))
        }
        val battBox = FrameLayout(this).apply {
            background = GlassUi.darkGlass(context, 0x58, 0x45, 22f)
            addView(LiveBatteryWidgetView(context), FrameLayout.LayoutParams(-1, -1))
        }
        val boxH = U.dp(this, 148)
        botRow.addView(clockBox, LinearLayout.LayoutParams(0, boxH, 1f).apply { rightMargin = U.dp(context, 12) })
        botRow.addView(battBox, LinearLayout.LayoutParams(0, boxH, 1f))
        col.addView(botRow)

        sc.addView(col)
        return sc
    }

    private fun populateSearchResults(box: LinearLayout, q: String) {
        box.removeAllViews()
        if (q.isEmpty()) {
            box.visibility = View.GONE
            return
        }
        box.visibility = View.VISIBLE
        val matches = visibleApps().filter { it.label.lowercase(Locale.US).contains(q.lowercase(Locale.US)) }.take(8)
        val eng = LauncherPrefs.searchWebEngine(this)
        val accent = LauncherPrefs.currentTheme(this).accent
        if (matches.isEmpty()) {
            if (eng == "Apps Only") {
                box.addView(GlassUi.themedText(this, "No matching apps for \"$q\"", 13f, 0xBBFFFFFF.toInt()).apply {
                    setPadding(U.dp(context, 8), U.dp(context, 8), U.dp(context, 8), U.dp(context, 8))
                })
            } else {
                val baseUrl = if (eng.startsWith("DuckDuckGo")) "https://duckduckgo.com/?q=" else "https://www.google.com/search?q="
                box.addView(GlassUi.themedText(this, "Search \"$q\" in $eng →", 13.5f, accent, bold = true).apply {
                    setPadding(U.dp(context, 8), U.dp(context, 8), U.dp(context, 8), U.dp(context, 8))
                    setOnClickListener {
                        startActivity(Intent(this@MwcLauncherActivity, MwcBrowserActivity::class.java)
                            .putExtra("url", baseUrl + Uri.encode(q)))
                    }
                })
            }
        } else {
            matches.forEach { item ->
                box.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(U.dp(context, 6), U.dp(context, 6), U.dp(context, 6), U.dp(context, 6))
                    val iv = ImageView(context)
                    bindAppIcon(iv, item, 36)
                    addView(iv, LinearLayout.LayoutParams(U.dp(context, 36), U.dp(context, 36)).apply { rightMargin = U.dp(context, 10) })
                    addView(GlassUi.themedText(context, item.label, 14f, Color.WHITE, bold = true))
                    setOnClickListener { launchAppWithAnim(this, item) }
                })
            }
        }
    }

    // ---------- PAGES 1..N: Home App Grid Page ----------
    private fun buildHomeAppPage(items: List<LauncherAppItem>, cols: Int, includeWidgets: Boolean): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 14), U.dp(context, 4), U.dp(context, 14), U.dp(context, 4))
            setOnLongClickListener {
                AlertDialog.Builder(context)
                    .setTitle("MWCLauncher")
                    .setItems(arrayOf(
                        "Wallpapers & Gallery",
                        "Themes & Fonts",
                        "App Icon Styles",
                        "Launcher Settings",
                        "Screen Grid",
                        "Return to Hallan Home"
                    )) { _, w ->
                        when (w) {
                            0 -> openWallpapersSheet()
                            1 -> openThemePickerDialog()
                            2 -> openIconStylePickerDialog()
                            3 -> openSettingsSheet()
                            4 -> showGridDialog()
                            else -> openHallanHome()
                        }
                    }.show()
                true
            }
        }

        if (includeWidgets) {
            val wRow = LinearLayout(this).apply {
                setPadding(0, 0, 0, U.dp(context, 12))
            }
            val clockCard = FrameLayout(this).apply {
                background = GlassUi.card(context, 0x30, 0x55, 22f)
                addView(LiveAnalogClockView(context), FrameLayout.LayoutParams(-1, -1))
            }
            val calCard = CalendarWidgetFactory.buildMiniMonthCard(this)
            val wH = U.dp(this, 146)
            wRow.addView(clockCard, LinearLayout.LayoutParams(0, wH, 1f).apply { rightMargin = U.dp(context, 10) })
            wRow.addView(calCard, LinearLayout.LayoutParams(0, wH, 1f))
            col.addView(wRow)
        }

        val showLabels = LauncherPrefs.showIconLabels(this)
        val iconDp = LauncherPrefs.iconDp(this)
        val grid = GridLayout(this).apply { columnCount = cols }
        items.forEachIndexed { idx, item ->
            val tile = buildAppTile(item, showLabel = showLabels, iconDp = iconDp)
            grid.addView(tile, GridLayout.LayoutParams(GridLayout.spec(idx / cols), GridLayout.spec(idx % cols, 1f)).apply {
                width = 0
                setMargins(U.dp(context, 3), U.dp(context, 5), U.dp(context, 3), U.dp(context, 5))
            })
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        return col
    }

    private fun buildAppTile(item: LauncherAppItem, showLabel: Boolean, iconDp: Int): LinearLayout {
        val th = LauncherPrefs.currentTheme(this)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(U.dp(context, 2), U.dp(context, 2), U.dp(context, 2), U.dp(context, 2))
            val iconFrame = FrameLayout(context)
            val iv = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            bindAppIcon(iv, item, iconDp)
            val px = U.dp(context, iconDp)
            iconFrame.addView(iv, FrameLayout.LayoutParams(px, px, Gravity.CENTER))
            if (LauncherPrefs.showBadges(context) && item.id in setOf("builtin:contacts", "builtin:vpn")) {
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (item.id == "builtin:vpn") th.accent else 0xFFFF3B30.toInt())
                        setStroke(U.dp(context, 1), Color.WHITE)
                    }
                }
                iconFrame.addView(dot, FrameLayout.LayoutParams(U.dp(context, 10), U.dp(context, 10), Gravity.TOP or Gravity.END))
            }
            addView(iconFrame, LinearLayout.LayoutParams(px + U.dp(context, 4), px + U.dp(context, 2)))
            if (showLabel) {
                addView(GlassUi.themedText(context, item.label, 11f, Color.WHITE).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setShadowLayer(4f, 0f, 1.5f, 0x99000000.toInt())
                    setPadding(0, U.dp(context, 3), 0, 0)
                })
            }
            setOnClickListener { launchAppWithAnim(this, item) }
            setOnLongClickListener { showAppContextMenu(item); true }
        }
    }

    // ---------- LAST PAGE: Categorized App Library ----------
    private fun buildAppLibraryPage(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 14), U.dp(context, 4), U.dp(context, 14), U.dp(context, 4))
        }

        val gridContainer = GridLayout(this).apply { columnCount = 2 }

        fun populateLibraryGrid(q: String) {
            gridContainer.removeAllViews()
            val apps = visibleApps()
            val filtered = if (q.isEmpty()) apps else apps.filter { it.label.lowercase(Locale.US).contains(q.lowercase(Locale.US)) }
            if (q.isNotEmpty()) {
                gridContainer.columnCount = 4
                filtered.forEachIndexed { idx, item ->
                    gridContainer.addView(buildAppTile(item, showLabel = true, iconDp = LauncherPrefs.iconDp(this).coerceAtMost(50)), GridLayout.LayoutParams(GridLayout.spec(idx / 4), GridLayout.spec(idx % 4, 1f)).apply {
                        width = 0; setMargins(U.dp(context, 4), U.dp(context, 6), U.dp(context, 4), U.dp(context, 6))
                    })
                }
                return
            }

            gridContainer.columnCount = 2
            val categories = listOf(
                "Suggestions" to apps.take(8),
                "Recently Added" to apps.sortedByDescending { it.installTime }.take(8),
                "Productivity" to apps.filter { it.category == "Productivity" },
                "Social & Communication" to apps.filter { it.category == "Social & Communication" },
                "Photos & Images" to apps.filter { it.category == "Photos & Images" },
                "Movies & Video" to apps.filter { it.category == "Movies & Video" },
                "Music & Audio" to apps.filter { it.category == "Music & Audio" },
                "Other" to apps.filter { it.category == "Other" || it.category == "Hallan Suite" }
            ).filter { it.second.isNotEmpty() }

            categories.forEachIndexed { idx, (catName, catApps) ->
                val folderWrap = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setOnClickListener { showCategoryPopup(catName, catApps) }
                }
                val glassBox = GridLayout(this).apply {
                    columnCount = 2
                    background = GlassUi.card(context, 0x36, 0x58, 22f)
                    setPadding(U.dp(context, 10), U.dp(context, 10), U.dp(context, 10), U.dp(context, 10))
                }
                for (slot in 0 until 4) {
                    if (slot < 3 || catApps.size <= 4) {
                        val item = catApps.getOrNull(slot)
                        val iconView = FrameLayout(this)
                        if (item != null) {
                            val iv = ImageView(this)
                            bindAppIcon(iv, item, 46)
                            iconView.addView(iv, FrameLayout.LayoutParams(U.dp(context, 46), U.dp(context, 46), Gravity.CENTER))
                            iconView.setOnClickListener { launchAppWithAnim(it, item) }
                        }
                        glassBox.addView(iconView, GridLayout.LayoutParams(GridLayout.spec(slot / 2), GridLayout.spec(slot % 2, 1f)).apply {
                            width = 0; height = U.dp(context, 52)
                            setMargins(U.dp(context, 3), U.dp(context, 3), U.dp(context, 3), U.dp(context, 3))
                        })
                    } else {
                        val miniGrid = GridLayout(this).apply { columnCount = 2 }
                        for (m in 0 until 4) {
                            val subItem = catApps.getOrNull(3 + m)
                            val mv = ImageView(this)
                            if (subItem != null) bindAppIcon(mv, subItem, 20)
                            miniGrid.addView(mv, GridLayout.LayoutParams(GridLayout.spec(m / 2), GridLayout.spec(m % 2, 1f)).apply {
                                width = 0; height = U.dp(context, 22)
                                setMargins(U.dp(context, 1), U.dp(context, 1), U.dp(context, 1), U.dp(context, 1))
                            })
                        }
                        miniGrid.setOnClickListener { showCategoryPopup(catName, catApps) }
                        glassBox.addView(miniGrid, GridLayout.LayoutParams(GridLayout.spec(1), GridLayout.spec(1, 1f)).apply {
                            width = 0; height = U.dp(context, 52)
                            setMargins(U.dp(context, 3), U.dp(context, 3), U.dp(context, 3), U.dp(context, 3))
                        })
                    }
                }
                folderWrap.addView(glassBox, LinearLayout.LayoutParams(-1, -2))
                folderWrap.addView(GlassUi.themedText(this, catName, 11.5f, Color.WHITE).apply {
                    gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    setShadowLayer(4f, 0f, 1.5f, 0x99000000.toInt())
                    setPadding(0, U.dp(context, 5), 0, U.dp(context, 4))
                })
                gridContainer.addView(folderWrap, GridLayout.LayoutParams(GridLayout.spec(idx / 2), GridLayout.spec(idx % 2, 1f)).apply {
                    width = 0; setMargins(U.dp(context, 6), U.dp(context, 4), U.dp(context, 6), U.dp(context, 4))
                })
            }
        }

        val searchPill = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GlassUi.pill(context, 0x36FFFFFF, 0x5CFFFFFF)
            setPadding(U.dp(context, 14), U.dp(context, 2), U.dp(context, 14), U.dp(context, 2))
            addView(Icons.IconView(context, "search", Color.WHITE), LinearLayout.LayoutParams(U.dp(context, 16), U.dp(context, 16)).apply { rightMargin = U.dp(context, 8) })
            addView(EditText(context).apply {
                hint = "App Library"
                setText(libraryQuery)
                setSingleLine(true)
                textSize = 14.5f * LauncherPrefs.fontScale(context)
                typeface = LauncherPrefs.typeface(context, false)
                setTextColor(Color.WHITE)
                setHintTextColor(0xDDFFFFFF.toInt())
                background = null
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        libraryQuery = s?.toString()?.trim().orEmpty()
                        populateLibraryGrid(libraryQuery)
                    }
                })
            }, LinearLayout.LayoutParams(0, U.dp(context, 40), 1f))
        }
        wrap.addView(searchPill, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(context, 12) })

        val sc = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        sc.addView(gridContainer)
        populateLibraryGrid(libraryQuery)
        wrap.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
        return wrap
    }

    private fun showCategoryPopup(title: String, items: List<LauncherAppItem>) {
        val grid = GridLayout(this).apply {
            columnCount = 4
            setPadding(U.dp(context, 14), U.dp(context, 14), U.dp(context, 14), U.dp(context, 14))
            setBackgroundColor(0xFF0F172A.toInt())
        }
        items.forEachIndexed { idx, item ->
            grid.addView(buildAppTile(item, showLabel = true, iconDp = LauncherPrefs.iconDp(this).coerceAtMost(50)), GridLayout.LayoutParams(GridLayout.spec(idx / 4), GridLayout.spec(idx % 4, 1f)).apply {
                width = 0; setMargins(U.dp(context, 4), U.dp(context, 6), U.dp(context, 4), U.dp(context, 6))
            })
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(grid) })
            .setPositiveButton("Close", null)
            .show()
    }

    // ---------- GALLERY WALLPAPER PICKER ----------
    private fun pickGalleryWallpaper() {
        val docIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        val galleryIntent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
            type = "image/*"
        }
        val chooser = Intent.createChooser(galleryIntent, "Select Wallpaper from Gallery").apply {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(docIntent))
        }
        runCatching {
            startActivityForResult(chooser, 601)
        }.onFailure {
            runCatching { startActivityForResult(docIntent, 601) }
                .onFailure { Toast.makeText(this, "No Gallery app found on device", Toast.LENGTH_SHORT).show() }
        }
    }

    // ---------- MODAL: Wallpapers Studio ----------
    private fun openWallpapersSheet() {
        openSheet = 2
        val maxWpIdx = if (LauncherPrefs.hasCustomWallpaper(this)) LauncherPrefs.WALLPAPER_NAMES.lastIndex else LauncherPrefs.WALLPAPER_NAMES.lastIndex - 1
        activeWpPreview = LauncherPrefs.wallpaperIdx(this).coerceIn(0, maxWpIdx)
        modalOverlay.removeAllViews()
        modalOverlay.visibility = View.VISIBLE

        val th = LauncherPrefs.currentTheme(this)
        val bg = FrameLayout(this)
        bg.addView(LiquidWallpaperView(this).apply { refreshFromPrefs() }, FrameLayout.LayoutParams(-1, -1))
        bg.addView(View(this).apply { setBackgroundColor(0x48000000) }, FrameLayout.LayoutParams(-1, -1))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 16), U.dp(context, 12), U.dp(context, 16), U.dp(context, 18))
        }

        val hdr = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(FrameLayout(this).apply {
            background = GlassUi.card(context, 0x3C, 0x5E, 18f)
            addView(Icons.IconView(context, "back", Color.WHITE), FrameLayout.LayoutParams(U.dp(context, 18), U.dp(context, 18), Gravity.CENTER))
            setOnClickListener { closeModalOverlay() }
        }, LinearLayout.LayoutParams(U.dp(this, 36), U.dp(this, 36)).apply { rightMargin = U.dp(this@MwcLauncherActivity, 12) })
        hdr.addView(GlassUi.themedText(this, "Wallpapers & Gallery", 20f, Color.WHITE, bold = true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, -2, 1f))
        hdr.addView(View(this), LinearLayout.LayoutParams(U.dp(this, 36), 1))
        col.addView(hdr, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 14) })

        val previewCardHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = GlassUi.card(context, 0x28, 0x45, 24f)
            setPadding(U.dp(context, 14), U.dp(context, 14), U.dp(context, 14), U.dp(context, 14))
        }
        val pairRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val dotsRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, U.dp(this, 10), 0, U.dp(this, 8))
        }
        val wpTitleTv = GlassUi.themedText(this, "", 13f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, U.dp(context, 6), 0, 0)
        }

        fun renderWpPreview() {
            pairRow.removeAllViews()
            dotsRow.removeAllViews()
            val bmp = LiquidWallpaperRenderer.renderThumbnail(this, activeWpPreview, 240, 420)

            val lockCard = FrameLayout(this).apply {
                background = GradientDrawable().apply { cornerRadius = U.dp(context, 16).toFloat(); setStroke(U.dp(context, 1), 0x55FFFFFF) }
                clipToOutline = true
                addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(bmp) }, FrameLayout.LayoutParams(-1, -1))
                val lCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(U.dp(context, 8), U.dp(context, 22), U.dp(context, 8), U.dp(context, 14))
                }
                lCol.addView(GlassUi.themedText(context, SimpleDateFormat("EEEE, MMM d", Locale.US).format(Date()), 9f, Color.WHITE))
                lCol.addView(GlassUi.themedText(context, SimpleDateFormat("HH:mm", Locale.US).format(Date()), 26f, Color.WHITE, bold = true))
                lCol.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
                lCol.addView(GlassUi.themedText(context, "Gallery", 10.5f, Color.WHITE, bold = true).apply {
                    background = GlassUi.pill(context, 0x55FFFFFF, 0x88FFFFFF.toInt())
                    setPadding(U.dp(context, 14), U.dp(context, 4), U.dp(context, 14), U.dp(context, 4))
                    setOnClickListener { pickGalleryWallpaper() }
                })
                addView(lCol, FrameLayout.LayoutParams(-1, -1))
            }

            val homeCard = FrameLayout(this).apply {
                background = GradientDrawable().apply { cornerRadius = U.dp(context, 16).toFloat(); setStroke(U.dp(context, 1), 0x55FFFFFF) }
                clipToOutline = true
                addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(bmp) }, FrameLayout.LayoutParams(-1, -1))
                val hCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(U.dp(context, 8), U.dp(context, 12), U.dp(context, 8), U.dp(context, 8))
                }
                val miniTop = LinearLayout(this@MwcLauncherActivity)
                miniTop.addView(FrameLayout(context).apply { background = GlassUi.card(context, 0x55, 0x77, 8f) }, LinearLayout.LayoutParams(0, U.dp(context, 42), 1f).apply { rightMargin = U.dp(context, 4) })
                miniTop.addView(FrameLayout(context).apply { background = GlassUi.card(context, 0x55, 0x77, 8f) }, LinearLayout.LayoutParams(0, U.dp(context, 42), 1f))
                hCol.addView(miniTop, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(context, 8) })
                val miniIcons = GridLayout(context).apply { columnCount = 4 }
                val cols = intArrayOf(0xFFFF3B30.toInt(), 0xFF34C759.toInt(), th.accent, 0xFFFF9500.toInt(), 0xFFAF52DE.toInt(), 0xFF5AC8FA.toInt(), 0xFFFF2D55.toInt(), 0xFF64748B.toInt())
                for (k in 0 until 12) {
                    val dot = View(context).apply {
                        background = GradientDrawable().apply { cornerRadius = U.dp(context, 5).toFloat(); setColor(cols[k % cols.size]) }
                    }
                    miniIcons.addView(dot, GridLayout.LayoutParams(GridLayout.spec(k / 4), GridLayout.spec(k % 4, 1f)).apply {
                        width = 0; height = U.dp(context, 22); setMargins(U.dp(context, 3), U.dp(context, 3), U.dp(context, 3), U.dp(context, 3))
                    })
                }
                hCol.addView(miniIcons, LinearLayout.LayoutParams(-1, 0, 1f))
                hCol.addView(FrameLayout(context).apply { background = GlassUi.card(context, 0x55, 0x77, 8f) }, LinearLayout.LayoutParams(-1, U.dp(context, 22)))
                addView(hCol, FrameLayout.LayoutParams(-1, -1))
            }

            val cw = U.dp(this, 126); val ch = U.dp(this, 220)
            pairRow.addView(lockCard, LinearLayout.LayoutParams(cw, ch).apply { rightMargin = U.dp(this@MwcLauncherActivity, 10) })
            pairRow.addView(homeCard, LinearLayout.LayoutParams(cw, ch))

            val total = if (LauncherPrefs.hasCustomWallpaper(this)) LauncherPrefs.WALLPAPER_NAMES.size else LauncherPrefs.WALLPAPER_NAMES.size - 1
            for (i in 0 until total) {
                val d = View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (i == activeWpPreview) th.accent else 0x55FFFFFF)
                    }
                    setOnClickListener { activeWpPreview = i; renderWpPreview() }
                }
                val sz = U.dp(this, if (i == activeWpPreview) 8 else 6)
                dotsRow.addView(d, LinearLayout.LayoutParams(sz, sz).apply { leftMargin = U.dp(context, 4); rightMargin = U.dp(context, 4) })
            }
            wpTitleTv.text = LauncherPrefs.WALLPAPER_NAMES.getOrElse(activeWpPreview) { "Custom Gallery" }
        }

        val wpStrip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val stripRow = LinearLayout(this)
        val count = if (LauncherPrefs.hasCustomWallpaper(this)) LauncherPrefs.WALLPAPER_NAMES.size else LauncherPrefs.WALLPAPER_NAMES.size - 1
        for (i in 0 until count) {
            val thImg = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(LiquidWallpaperRenderer.renderThumbnail(this@MwcLauncherActivity, i, 96, 150))
                background = GradientDrawable().apply { cornerRadius = U.dp(context, 10).toFloat() }
                clipToOutline = true
                setOnClickListener { activeWpPreview = i; renderWpPreview() }
            }
            stripRow.addView(thImg, LinearLayout.LayoutParams(U.dp(this, 48), U.dp(this, 76)).apply { rightMargin = U.dp(this@MwcLauncherActivity, 8) })
        }
        wpStrip.addView(stripRow)

        renderWpPreview()
        previewCardHolder.addView(pairRow)
        previewCardHolder.addView(wpTitleTv)
        previewCardHolder.addView(dotsRow)
        previewCardHolder.addView(wpStrip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = U.dp(this@MwcLauncherActivity, 6) })
        col.addView(previewCardHolder, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 12) })

        val btnRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun pillBtn(label: String, bgCol: Int, txtCol: Int, fn: () -> Unit) = GlassUi.themedText(this, label, 12.5f, txtCol, bold = true).apply {
            gravity = Gravity.CENTER
            background = GlassUi.pill(context, bgCol, 0x66FFFFFF)
            setPadding(U.dp(context, 12), U.dp(context, 10), U.dp(context, 12), U.dp(context, 10))
            setOnClickListener { fn() }
        }
        btnRow.addView(pillBtn("Remove", 0x38FFFFFF, 0xFFFF8A65.toInt()) {
            if (activeWpPreview == 6 && LauncherPrefs.hasCustomWallpaper(this)) {
                LauncherPrefs.customWallpaperFile(this).delete()
                LauncherPrefs.setWallpaperIdx(this, 0)
                wallpaperView.refreshFromPrefs()
                openWallpapersSheet()
            } else {
                Toast.makeText(this, "Built-in liquid wallpaper kept", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, -2, 0.95f).apply { rightMargin = U.dp(this@MwcLauncherActivity, 8) })

        btnRow.addView(pillBtn("Set as Current", th.accent, Color.WHITE) {
            LauncherPrefs.setWallpaperIdx(this, activeWpPreview)
            wallpaperView.refreshFromPrefs()
            AlertDialog.Builder(this)
                .setTitle("Wallpaper Applied")
                .setMessage("${LauncherPrefs.WALLPAPER_NAMES[activeWpPreview]} is active on MWCLauncher. Also set it as your Android system wallpaper?")
                .setPositiveButton("Launcher Only") { _, _ -> closeModalOverlay() }
                .setNeutralButton("Also System Wallpaper") { _, _ ->
                    Thread {
                        val full = LiquidWallpaperRenderer.renderThumbnail(this, activeWpPreview, 1080, 2340)
                        val ok = runCatching { WallpaperManager.getInstance(this).setBitmap(full); true }.getOrDefault(false)
                        full.recycle()
                        runOnUiThread {
                            Toast.makeText(this, if (ok) "System wallpaper updated!" else "Applied to MWCLauncher", Toast.LENGTH_SHORT).show()
                            closeModalOverlay()
                        }
                    }.start()
                }.show()
        }, LinearLayout.LayoutParams(0, -2, 1.35f).apply { rightMargin = U.dp(this@MwcLauncherActivity, 8) })

        btnRow.addView(pillBtn("+ Gallery", 0x38FFFFFF, Color.WHITE) {
            pickGalleryWallpaper()
        }, LinearLayout.LayoutParams(0, -2, 1.0f))
        col.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 12) })

        // Wallpaper Dim Control Card for readable gallery backdrops
        val dimCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.card(context, 0x28, 0x48, 18f)
            setPadding(U.dp(context, 14), U.dp(context, 11), U.dp(context, 14), U.dp(context, 11))
            addView(GlassUi.themedText(context, "Wallpaper Contrast Dim", 12.5f, Color.WHITE, bold = true))
            val row = LinearLayout(context).apply { setPadding(0, U.dp(context, 8), 0, 0) }
            val curDim = LauncherPrefs.wallpaperDimMode(context)
            LauncherPrefs.WALLPAPER_DIMS.forEachIndexed { dIdx, dLbl ->
                val shortLbl = dLbl.substringBefore(" (")
                row.addView(GlassUi.themedText(context, shortLbl, 11f, Color.WHITE, bold = dIdx == curDim).apply {
                    gravity = Gravity.CENTER
                    background = GlassUi.pill(context, if (dIdx == curDim) th.accent else 0x28FFFFFF, 0x55FFFFFF)
                    setPadding(U.dp(context, 6), U.dp(context, 6), U.dp(context, 6), U.dp(context, 6))
                    setOnClickListener {
                        LauncherPrefs.setWallpaperDimMode(this@MwcLauncherActivity, dIdx)
                        wallpaperView.refreshFromPrefs()
                        openWallpapersSheet()
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (dIdx < LauncherPrefs.WALLPAPER_DIMS.lastIndex) rightMargin = U.dp(this@MwcLauncherActivity, 6)
                })
            }
            addView(row)
        }
        col.addView(dimCard)

        bg.addView(ScrollView(this).apply { addView(col) }, FrameLayout.LayoutParams(-1, -1))
        modalOverlay.addView(bg, FrameLayout.LayoutParams(-1, -1))
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK || req != 601) return
        val uri = data?.data ?: return
        Toast.makeText(this, "Preparing gallery wallpaper…", Toast.LENGTH_SHORT).show()
        Thread {
            val bm = runCatching { GlassUi.decodeGalleryBitmap(this, uri, 1440) }.getOrNull()
            var saved = false
            if (bm != null) {
                saved = runCatching {
                    FileOutputStream(LauncherPrefs.customWallpaperFile(this)).use { os ->
                        bm.compress(Bitmap.CompressFormat.JPEG, 92, os)
                    }
                    bm.recycle()
                    LauncherPrefs.setWallpaperIdx(this, 6)
                    true
                }.getOrDefault(false)
            }
            runOnUiThread {
                if (!saved) {
                    Toast.makeText(this, "Could not load selected image", Toast.LENGTH_SHORT).show()
                } else {
                    wallpaperView.refreshFromPrefs()
                    if (openSheet == 2) openWallpapersSheet()
                    else if (openSheet == 1) openSettingsSheet()
                    Toast.makeText(this, "Gallery wallpaper applied!", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    // ---------- MODAL: Graphical Launcher Settings ----------
    private fun openSettingsSheet() {
        openSheet = 1
        modalOverlay.removeAllViews()
        modalOverlay.visibility = View.VISIBLE

        val th = LauncherPrefs.currentTheme(this)
        val bg = FrameLayout(this)
        bg.addView(LiquidWallpaperView(this).apply { refreshFromPrefs() }, FrameLayout.LayoutParams(-1, -1))
        bg.addView(View(this).apply { setBackgroundColor(0x52000000) }, FrameLayout.LayoutParams(-1, -1))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 16), U.dp(context, 12), U.dp(context, 16), U.dp(context, 24))
        }

        val hdr = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(FrameLayout(this).apply {
            background = GlassUi.card(context, 0x3C, 0x5E, 18f)
            addView(Icons.IconView(context, "back", Color.WHITE), FrameLayout.LayoutParams(U.dp(context, 18), U.dp(context, 18), Gravity.CENTER))
            setOnClickListener { closeModalOverlay() }
        }, LinearLayout.LayoutParams(U.dp(this, 36), U.dp(this, 36)).apply { rightMargin = U.dp(this@MwcLauncherActivity, 12) })
        hdr.addView(GlassUi.themedText(this, "MWC Launcher Settings", 21f, Color.WHITE, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        GlassUi.redMwcEmblem(this)?.let { emblem ->
            hdr.addView(ImageView(this).apply {
                setImageBitmap(emblem)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { cornerRadius = U.dp(context, 11).toFloat() }
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            }, LinearLayout.LayoutParams(U.dp(this, 36), U.dp(this, 36)))
        }
        col.addView(hdr, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 14) })

        // Quick Graphical Theme + Font + Icon Preview Banner Card
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.card(context, 0x34, 0x62, 22f)
            setPadding(U.dp(context, 14), U.dp(context, 14), U.dp(context, 14), U.dp(context, 14))
        }
        val heroTop = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val heroSampleIcon = ImageView(this).apply {
            val emblem = GlassUi.redMwcEmblem(this@MwcLauncherActivity)
            val iconStyle = LauncherPrefs.iconShape(this@MwcLauncherActivity)
            val sz = U.dp(this@MwcLauncherActivity, 46)
            if (emblem != null) setImageBitmap(GlassUi.styleIconBitmap(this@MwcLauncherActivity, emblem, sz, iconStyle))
            else setImageBitmap(GlassUi.builtInBadgeBitmap(this@MwcLauncherActivity, "launcher", 0xFFE11D48.toInt(), sz, iconStyle))
        }
        heroTop.addView(heroSampleIcon, LinearLayout.LayoutParams(U.dp(this, 46), U.dp(this, 46)).apply { rightMargin = U.dp(this@MwcLauncherActivity, 12) })
        val heroTxt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroTxt.addView(GlassUi.themedText(this, "${th.name} · ${LauncherPrefs.FONTS[LauncherPrefs.fontIdx(this)].name}", 14.5f, Color.WHITE, bold = true))
        heroTxt.addView(GlassUi.themedText(this, "Icon Style: ${LauncherPrefs.ICON_STYLES[LauncherPrefs.iconShape(this)]}", 11.5f, 0xCCFFFFFF.toInt()))
        heroTop.addView(heroTxt, LinearLayout.LayoutParams(0, -2, 1f))
        heroCard.addView(heroTop)
        col.addView(heroCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 14) })

        fun groupCard(rows: List<Triple<String, Pair<String, Int>, () -> Unit>>) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GlassUi.card(context, 0x32, 0x52, 22f)
                setPadding(U.dp(context, 12), U.dp(context, 6), U.dp(context, 12), U.dp(context, 6))
            }
            rows.forEachIndexed { idx, (icon, labelPair, onTap) ->
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(U.dp(context, 4), U.dp(context, 10), U.dp(context, 4), U.dp(context, 10))
                    addView(U.iconTile(context, icon, labelPair.second, 30, 8), LinearLayout.LayoutParams(U.dp(context, 30), U.dp(context, 30)).apply {
                        rightMargin = U.dp(this@MwcLauncherActivity, 12)
                    })
                    addView(GlassUi.themedText(context, labelPair.first, 14f, Color.WHITE, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(GlassUi.themedText(context, ">", 15f, 0xAAFFFFFF.toInt()))
                    setOnClickListener { onTap() }
                }
                card.addView(row)
                if (idx < rows.lastIndex) {
                    card.addView(View(this).apply { setBackgroundColor(0x22FFFFFF) }, LinearLayout.LayoutParams(-1, 1))
                }
            }
            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 14) })
        }

        // Group 1: Customization Studio (12 Themes, 10 Fonts, 8 Icon Styles, Gallery Wallpaper)
        groupCard(listOf(
            Triple("sparkle", "Launcher Themes (${th.name})" to th.accent) {
                openThemePickerDialog()
            },
            Triple("font", "Launcher Fonts (${LauncherPrefs.FONTS[LauncherPrefs.fontIdx(this)].name})" to 0xFF7C4DFF.toInt()) {
                openFontPickerDialog()
            },
            Triple("fx", "App Icon Styles (${LauncherPrefs.ICON_STYLES[LauncherPrefs.iconShape(this)]})" to 0xFFFF2D55.toInt()) {
                openIconStylePickerDialog()
            },
            Triple("backdrop", "Wallpaper & Gallery (${LauncherPrefs.WALLPAPER_NAMES[LauncherPrefs.wallpaperIdx(this)]})" to 0xFF0A84FF.toInt()) {
                openWallpapersSheet()
            }
        ))

        // Group 2: Layout, Grid, App Library, Search, Badges
        groupCard(listOf(
            Triple("grid", "Screen Grid (${LauncherPrefs.gridCols(this)} x ${LauncherPrefs.gridRows(this)})" to 0xFFFF3B30.toInt()) {
                showGridDialog()
            },
            Triple("box", "App Library (${if (LauncherPrefs.appLibraryEnabled(this)) "On" else "Off"})" to 0xFF34C759.toInt()) {
                LauncherPrefs.setAppLibraryEnabled(this, !LauncherPrefs.appLibraryEnabled(this))
                rebuildPages(jumpHome = false)
                openSettingsSheet()
            },
            Triple("search", "Search Engine (${LauncherPrefs.searchWebEngine(this)})" to 0xFFE91E63.toInt()) {
                val eng = arrayOf("Google (MWCbroWser)", "DuckDuckGo (MWCbroWser)", "Apps Only")
                AlertDialog.Builder(this).setTitle("Search Setting").setItems(eng) { _, w ->
                    LauncherPrefs.setSearchWebEngine(this, eng[w])
                    openSettingsSheet()
                }.show()
            },
            Triple("info", "Badge Notifications (${if (LauncherPrefs.showBadges(this)) "On" else "Off"})" to 0xFF007AFF.toInt()) {
                LauncherPrefs.setShowBadges(this, !LauncherPrefs.showBadges(this))
                rebuildPages(jumpHome = false)
                openSettingsSheet()
            }
        ))

        // Group 3: Motion & Widgets
        groupCard(listOf(
            Triple("move", "Transition Effect (${LauncherPrefs.TRANSITION_NAMES[LauncherPrefs.transitionEffect(this)]})" to 0xFFFF9500.toInt()) {
                AlertDialog.Builder(this).setTitle("Transition Effect")
                    .setItems(LauncherPrefs.TRANSITION_NAMES.toTypedArray()) { _, w ->
                        LauncherPrefs.setTransitionEffect(this, w)
                        pager.transitionEffect = w
                        openSettingsSheet()
                    }.show()
            },
            Triple("sparkle", "App Animations (${if (LauncherPrefs.appAnimations(this)) "On" else "Off"})" to 0xFF34C759.toInt()) {
                LauncherPrefs.setAppAnimations(this, !LauncherPrefs.appAnimations(this))
                openSettingsSheet()
            },
            Triple("clock", "Home Clock & Calendar (${if (LauncherPrefs.showHomeWidgets(this)) "On" else "Off"})" to 0xFF5856D6.toInt()) {
                LauncherPrefs.setShowHomeWidgets(this, !LauncherPrefs.showHomeWidgets(this))
                rebuildPages(jumpHome = false)
                openSettingsSheet()
            }
        ))

        // Group 4: System, Hidden Apps, Contacts, Hallan Return
        groupCard(listOf(
            Triple("eye_off", "Hidden Apps (${LauncherPrefs.hiddenPkgs(this).size})" to 0xFFFF3B30.toInt()) {
                val hidden = LauncherPrefs.hiddenPkgs(this).toMutableList()
                if (hidden.isEmpty()) {
                    Toast.makeText(this, "Long-press any app icon to hide it", Toast.LENGTH_SHORT).show()
                } else {
                    val labels = hidden.map { id -> allApps.firstOrNull { it.id == id }?.label ?: id }.toTypedArray()
                    AlertDialog.Builder(this).setTitle("Tap to Restore Hidden App").setItems(labels) { _, w ->
                        val next = LauncherPrefs.hiddenPkgs(this)
                        next.remove(hidden[w])
                        LauncherPrefs.setHiddenPkgs(this, next)
                        rebuildPages(jumpHome = false)
                        openSettingsSheet()
                    }.setNeutralButton("Restore All") { _, _ ->
                        LauncherPrefs.setHiddenPkgs(this, emptySet())
                        rebuildPages(jumpHome = false)
                        openSettingsSheet()
                    }.show()
                }
            },
            Triple("user", "Liquide Contacts & Dialer" to 0xFF34C759.toInt()) {
                startActivity(Intent(this, MwcLauncherContactsActivity::class.java))
            },
            Triple("settings", "Set as Default Launcher" to 0xFF64748B.toInt()) {
                runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
                    .onFailure { Toast.makeText(this, "Choose Default Home app in Android Settings", Toast.LENGTH_SHORT).show() }
            },
            Triple("home", "Return to Hallan Home" to 0xFFFF5A1F.toInt()) {
                closeModalOverlay()
                openHallanHome()
            }
        ))

        bg.addView(ScrollView(this).apply { addView(col) }, FrameLayout.LayoutParams(-1, -1))
        modalOverlay.addView(bg, FrameLayout.LayoutParams(-1, -1))
    }

    // ---------- GRAPHICAL PICKER 1: 12 Launcher Themes ----------
    private fun openThemePickerDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A0F1D.toInt())
            setPadding(U.dp(context, 14), U.dp(context, 14), U.dp(context, 14), U.dp(context, 10))
        }
        val syncWp = CheckBox(this).apply {
            text = "Also switch to matching liquid wallpaper"
            isChecked = !LauncherPrefs.hasCustomWallpaper(this@MwcLauncherActivity) || LauncherPrefs.wallpaperIdx(this@MwcLauncherActivity) != 6
            setTextColor(0xDDFFFFFF.toInt())
            textSize = 12.5f
        }
        wrap.addView(syncWp, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 10) })

        val curIdx = LauncherPrefs.themeIdx(this)
        val grid = GridLayout(this).apply { columnCount = 2 }
        var dlg: AlertDialog? = null

        LauncherPrefs.THEMES.forEachIndexed { idx, theme ->
            val selected = idx == curIdx
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        (theme.glassFillTint and 0xFFFFFF) or if (selected) 0x55000000 else 0x26000000,
                        (theme.secondary and 0xFFFFFF) or 0x33000000
                    )
                ).apply {
                    cornerRadius = U.dp(context, 16).toFloat()
                    setStroke(U.dp(context, if (selected) 2 else 1), if (selected) theme.accent else 0x44FFFFFF)
                }
                setPadding(U.dp(context, 10), U.dp(context, 10), U.dp(context, 10), U.dp(context, 10))
                val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                val swatch = View(context).apply {
                    background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(theme.accent, theme.secondary)).apply {
                        shape = GradientDrawable.OVAL
                        setStroke(U.dp(context, 1), Color.WHITE)
                    }
                }
                top.addView(swatch, LinearLayout.LayoutParams(U.dp(context, 24), U.dp(context, 24)).apply { rightMargin = U.dp(context, 8) })
                top.addView(GlassUi.themedText(context, theme.name, 12.5f, Color.WHITE, bold = true).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(top)
                addView(GlassUi.themedText(context, if (selected) "Active Theme" else "Tap to Apply", 10f, if (selected) theme.accent else 0xAAFFFFFF.toInt()).apply {
                    setPadding(0, U.dp(context, 6), 0, 0)
                })
                setOnClickListener {
                    LauncherPrefs.setThemeIdx(this@MwcLauncherActivity, idx)
                    if (syncWp.isChecked) LauncherPrefs.setWallpaperIdx(this@MwcLauncherActivity, theme.defaultWallpaperIdx)
                    restyleChrome()
                    reloadLauncher(jumpHome = false)
                    dlg?.dismiss()
                    if (openSheet == 1) openSettingsSheet()
                }
            }
            grid.addView(card, GridLayout.LayoutParams(GridLayout.spec(idx / 2), GridLayout.spec(idx % 2, 1f)).apply {
                width = 0
                setMargins(U.dp(context, 4), U.dp(context, 4), U.dp(context, 4), U.dp(context, 4))
            })
        }

        val sc = ScrollView(this).apply { addView(grid) }
        wrap.addView(sc, LinearLayout.LayoutParams(-1, U.dp(this, 390)))
        dlg = AlertDialog.Builder(this)
            .setTitle("Launcher Themes")
            .setView(wrap)
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
    }

    // ---------- GRAPHICAL PICKER 2: 10 Fonts + Text Scale ----------
    private fun openFontPickerDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A0F1D.toInt())
            setPadding(U.dp(context, 14), U.dp(context, 12), U.dp(context, 14), U.dp(context, 12))
        }
        val accent = LauncherPrefs.currentTheme(this).accent
        var dlg: AlertDialog? = null

        wrap.addView(GlassUi.themedText(this, "Font Scale", 12f, 0xCCFFFFFF.toInt(), bold = true).apply {
            setPadding(0, 0, 0, U.dp(context, 6))
        })
        val sizeRow = LinearLayout(this)
        val curSz = LauncherPrefs.fontSizeMode(this)
        LauncherPrefs.FONT_SIZES.forEachIndexed { idx, lbl ->
            sizeRow.addView(GlassUi.themedText(this, lbl, 12f, Color.WHITE, bold = idx == curSz).apply {
                gravity = Gravity.CENTER
                background = GlassUi.pill(context, if (idx == curSz) accent else 0x26FFFFFF, 0x55FFFFFF)
                setPadding(U.dp(context, 10), U.dp(context, 7), U.dp(context, 10), U.dp(context, 7))
                setOnClickListener {
                    LauncherPrefs.setFontSizeMode(this@MwcLauncherActivity, idx)
                    restyleChrome()
                    reloadLauncher(jumpHome = false)
                    dlg?.dismiss()
                    openFontPickerDialog()
                    if (openSheet == 1) openSettingsSheet()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx < LauncherPrefs.FONT_SIZES.lastIndex) rightMargin = U.dp(this@MwcLauncherActivity, 6)
            })
        }
        wrap.addView(sizeRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 12) })

        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val curFont = LauncherPrefs.fontIdx(this)
        LauncherPrefs.FONTS.forEachIndexed { idx, f ->
            val on = idx == curFont
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = U.dp(context, 14).toFloat()
                    setColor(if (on) 0x33FFFFFF else 0x1AFFFFFF)
                    setStroke(U.dp(context, if (on) 2 else 1), if (on) accent else 0x38FFFFFF)
                }
                setPadding(U.dp(context, 12), U.dp(context, 10), U.dp(context, 12), U.dp(context, 10))
                val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                top.addView(TextView(context).apply {
                    text = f.name
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    typeface = LauncherPrefs.typeface(context, bold = true, overrideIdx = idx)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                top.addView(TextView(context).apply {
                    text = "17:22 · AaBb"
                    textSize = 13f
                    setTextColor(if (on) accent else 0xCCFFFFFF.toInt())
                    typeface = LauncherPrefs.typeface(context, bold = false, overrideIdx = idx)
                })
                addView(top)
                addView(TextView(context).apply {
                    text = "${f.sample} · Hallan Hot Manager"
                    textSize = 11f
                    setTextColor(0x99FFFFFF.toInt())
                    typeface = LauncherPrefs.typeface(context, bold = false, overrideIdx = idx)
                    setPadding(0, U.dp(context, 2), 0, 0)
                })
                setOnClickListener {
                    LauncherPrefs.setFontIdx(this@MwcLauncherActivity, idx)
                    restyleChrome()
                    reloadLauncher(jumpHome = false)
                    dlg?.dismiss()
                    if (openSheet == 1) openSettingsSheet()
                }
            }
            listCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 8) })
        }

        val sc = ScrollView(this).apply { addView(listCol) }
        wrap.addView(sc, LinearLayout.LayoutParams(-1, U.dp(this, 360)))
        dlg = AlertDialog.Builder(this)
            .setTitle("Launcher Fonts (${LauncherPrefs.FONTS.size})")
            .setView(wrap)
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
    }

    // ---------- GRAPHICAL PICKER 3: 8 App Icon Styles + Size + Labels ----------
    private fun openIconStylePickerDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A0F1D.toInt())
            setPadding(U.dp(context, 14), U.dp(context, 12), U.dp(context, 14), U.dp(context, 12))
        }
        val accent = LauncherPrefs.currentTheme(this).accent
        var dlg: AlertDialog? = null

        wrap.addView(GlassUi.themedText(this, "Icon Size", 12f, 0xCCFFFFFF.toInt(), bold = true).apply {
            setPadding(0, 0, 0, U.dp(context, 6))
        })
        val szRow = LinearLayout(this)
        val curSz = LauncherPrefs.iconSizeMode(this)
        LauncherPrefs.ICON_SIZES.forEachIndexed { idx, lbl ->
            val shortLbl = lbl.substringBefore(" (")
            szRow.addView(GlassUi.themedText(this, shortLbl, 12f, Color.WHITE, bold = idx == curSz).apply {
                gravity = Gravity.CENTER
                background = GlassUi.pill(context, if (idx == curSz) accent else 0x26FFFFFF, 0x55FFFFFF)
                setPadding(U.dp(context, 8), U.dp(context, 7), U.dp(context, 8), U.dp(context, 7))
                setOnClickListener {
                    LauncherPrefs.setIconSizeMode(this@MwcLauncherActivity, idx)
                    reloadLauncher(jumpHome = false)
                    dlg?.dismiss()
                    openIconStylePickerDialog()
                    if (openSheet == 1) openSettingsSheet()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx < LauncherPrefs.ICON_SIZES.lastIndex) rightMargin = U.dp(this@MwcLauncherActivity, 6)
            })
        }
        wrap.addView(szRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 8) })

        val labelsToggle = CheckBox(this).apply {
            text = "Show App Names Under Icons"
            isChecked = LauncherPrefs.showIconLabels(this@MwcLauncherActivity)
            setTextColor(0xDDFFFFFF.toInt())
            textSize = 12.5f
            setOnCheckedChangeListener { _, chk ->
                LauncherPrefs.setShowIconLabels(this@MwcLauncherActivity, chk)
                reloadLauncher(jumpHome = false)
                if (openSheet == 1) openSettingsSheet()
            }
        }
        wrap.addView(labelsToggle, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherActivity, 8) })

        val grid = GridLayout(this).apply { columnCount = 2 }
        val curStyle = LauncherPrefs.iconShape(this)
        val samplePx = U.dp(this, 42)
        val redEmblem = GlassUi.redMwcEmblem(this)
        LauncherPrefs.ICON_STYLES.forEachIndexed { idx, styleName ->
            val selected = idx == curStyle
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                background = GradientDrawable().apply {
                    cornerRadius = U.dp(context, 16).toFloat()
                    setColor(if (selected) 0x33FFFFFF else 0x1AFFFFFF)
                    setStroke(U.dp(context, if (selected) 2 else 1), if (selected) accent else 0x38FFFFFF)
                }
                setPadding(U.dp(context, 8), U.dp(context, 10), U.dp(context, 8), U.dp(context, 10))
                val iconsRow = LinearLayout(context).apply { gravity = Gravity.CENTER }
                iconsRow.addView(ImageView(context).apply {
                    setImageBitmap(
                        if (redEmblem != null) GlassUi.styleIconBitmap(this@MwcLauncherActivity, redEmblem, samplePx, idx)
                        else GlassUi.builtInBadgeBitmap(this@MwcLauncherActivity, "launcher", 0xFFE11D48.toInt(), samplePx, idx)
                    )
                }, LinearLayout.LayoutParams(samplePx, samplePx).apply { rightMargin = U.dp(context, 6) })
                iconsRow.addView(ImageView(context).apply {
                    setImageBitmap(GlassUi.builtInBadgeBitmap(this@MwcLauncherActivity, "music", 0xFF0A84FF.toInt(), samplePx, idx))
                }, LinearLayout.LayoutParams(samplePx, samplePx))
                addView(iconsRow)
                addView(GlassUi.themedText(context, styleName, 11.5f, Color.WHITE, bold = selected).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, U.dp(context, 7), 0, 0)
                })
                setOnClickListener {
                    LauncherPrefs.setIconShape(this@MwcLauncherActivity, idx)
                    reloadLauncher(jumpHome = false)
                    dlg?.dismiss()
                    if (openSheet == 1) openSettingsSheet()
                }
            }
            grid.addView(card, GridLayout.LayoutParams(GridLayout.spec(idx / 2), GridLayout.spec(idx % 2, 1f)).apply {
                width = 0
                setMargins(U.dp(context, 4), U.dp(context, 4), U.dp(context, 4), U.dp(context, 4))
            })
        }

        val sc = ScrollView(this).apply { addView(grid) }
        wrap.addView(sc, LinearLayout.LayoutParams(-1, U.dp(this, 360)))
        dlg = AlertDialog.Builder(this)
            .setTitle("App Icon Styles")
            .setView(wrap)
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
    }

    private fun showGridDialog() {
        val opts = arrayOf("4 x 5 (Balanced)", "4 x 6 (Compact)", "5 x 5 (Wide)", "5 x 6 (Dense)")
        AlertDialog.Builder(this).setTitle("Screen Grid")
            .setItems(opts) { _, w ->
                val (c, r) = when (w) {
                    1 -> 4 to 6
                    2 -> 5 to 5
                    3 -> 5 to 6
                    else -> 4 to 5
                }
                LauncherPrefs.setGridCols(this, c)
                LauncherPrefs.setGridRows(this, r)
                rebuildPages(jumpHome = false)
                if (openSheet == 1) openSettingsSheet()
            }.show()
    }

    private fun closeModalOverlay() {
        openSheet = 0
        modalOverlay.visibility = View.GONE
        modalOverlay.removeAllViews()
    }
}
