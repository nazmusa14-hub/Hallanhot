package com.hallan.hotmanager

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MwcLauncherContactsActivity : Activity() {

    private data class ContactItem(val name: String, val phone: String, val initials: String, val color: Int)
    private data class ListRow(val isHeader: Boolean, val header: String = "", val contact: ContactItem? = null)

    private lateinit var rootFrame: FrameLayout
    private lateinit var wallpaper: LiquidWallpaperView
    private lateinit var contentHost: FrameLayout
    private lateinit var tabBar: LinearLayout
    private lateinit var callOverlay: FrameLayout

    private var activeTab = 2 // 0=Favorites, 1=Recents, 2=Contacts, 3=Keypad, 4=Settings
    private val allContacts = ArrayList<ContactItem>()
    private val filteredRows = ArrayList<ListRow>()
    private val alphaPos = HashMap<String, Int>()
    private var searchQuery = ""
    private var dialedNumber = ""
    private var contactsAdapter: ContactsAdapter? = null
    private var contactsLv: ListView? = null
    private var toneGen: ToneGenerator? = null

    private val AVATAR_COLORS = intArrayOf(
        0xFF3949AB.toInt(), 0xFF5E35B1.toInt(), 0xFF00897B.toInt(),
        0xFF1E88E5.toInt(), 0xFFD81B60.toInt(), 0xFFF4511E.toInt()
    )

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

        activeTab = intent?.getIntExtra("tab", 2)?.coerceIn(0, 4) ?: 2

        rootFrame = FrameLayout(this)
        wallpaper = LiquidWallpaperView(this)
        rootFrame.addView(wallpaper, FrameLayout.LayoutParams(-1, -1))
        rootFrame.addView(View(this).apply { setBackgroundColor(0x99060913.toInt()) }, FrameLayout.LayoutParams(-1, -1))

        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contentHost = FrameLayout(this)
        shell.addView(contentHost, LinearLayout.LayoutParams(-1, 0, 1f))

        tabBar = LinearLayout(this).apply {
            background = GlassUi.darkGlass(this@MwcLauncherContactsActivity, 0xCC, 0x35, 24f)
            setPadding(U.dp(this@MwcLauncherContactsActivity, 8), U.dp(this@MwcLauncherContactsActivity, 6), U.dp(this@MwcLauncherContactsActivity, 8), U.dp(this@MwcLauncherContactsActivity, 8))
        }
        val tabs = listOf(
            "star" to "Favorites",
            "clock" to "Recents",
            "user" to "Contacts",
            "grid" to "Keypad",
            "settings" to "Settings"
        )
        tabs.forEachIndexed { idx, (ic, lbl) ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(U.dp(this@MwcLauncherContactsActivity, 4), U.dp(this@MwcLauncherContactsActivity, 6), U.dp(this@MwcLauncherContactsActivity, 4), U.dp(this@MwcLauncherContactsActivity, 6))
                addView(Icons.IconView(context, ic, Color.WHITE), LinearLayout.LayoutParams(U.dp(this@MwcLauncherContactsActivity, 20), U.dp(this@MwcLauncherContactsActivity, 20)))
                addView(GlassUi.themedText(context, lbl, 9.5f, Color.WHITE).apply {
                    gravity = Gravity.CENTER; maxLines = 1
                    setPadding(0, U.dp(this@MwcLauncherContactsActivity, 2), 0, 0)
                })
                setOnClickListener { activeTab = idx; renderTab() }
            }
            tabBar.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val barWrap = FrameLayout(this).apply {
            setPadding(U.dp(this@MwcLauncherContactsActivity, 12), U.dp(this@MwcLauncherContactsActivity, 4), U.dp(this@MwcLauncherContactsActivity, 12), U.dp(this@MwcLauncherContactsActivity, 10))
            addView(tabBar)
        }
        shell.addView(barWrap, LinearLayout.LayoutParams(-1, -2))
        rootFrame.addView(shell, FrameLayout.LayoutParams(-1, -1))

        callOverlay = FrameLayout(this).apply { visibility = View.GONE }
        rootFrame.addView(callOverlay, FrameLayout.LayoutParams(-1, -1))

        ViewCompat.setOnApplyWindowInsetsListener(shell) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(sb.left, sb.top, sb.right, sb.bottom)
            insets
        }

        setContentView(rootFrame)
        toneGen = runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 65) }.getOrNull()
        loadDeviceContacts()
        renderTab()
    }

    override fun onResume() {
        super.onResume()
        wallpaper.refreshFromPrefs()
        tabBar.background = GlassUi.darkGlass(this, 0xCC, 0x35, 24f)
        renderTab()
    }

    override fun onDestroy() {
        toneGen?.release()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(req: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(req, perms, res)
        if (req == 501) loadDeviceContacts()
        renderTab()
    }

    private fun hasReadContacts(): Boolean =
        Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun requestContactsPerm() {
        if (Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 501)
    }

    private fun loadDeviceContacts() {
        if (!hasReadContacts()) return
        Thread {
            val list = ArrayList<ContactItem>()
            val seen = HashSet<String>()
            runCatching {
                contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    null,
                    null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
                )?.use { cur ->
                    val ni = cur.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val pi = cur.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    if (ni < 0 || pi < 0) return@use
                    while (cur.moveToNext()) {
                        val name = cur.getString(ni)?.trim().orEmpty()
                        val phone = cur.getString(pi)?.trim().orEmpty()
                        if (name.isEmpty() || phone.isEmpty()) continue
                        val key = "${name.lowercase(Locale.US)}|${phone.replace(" ", "")}"
                        if (!seen.add(key)) continue
                        val parts = name.split(" ").filter { it.isNotBlank() }
                        val init = when {
                            parts.size >= 2 -> "${parts[0][0]}${parts[1][0]}".uppercase(Locale.US)
                            name.isNotEmpty() -> name.take(2).uppercase(Locale.US)
                            else -> "#"
                        }
                        val col = AVATAR_COLORS[Math.abs(name.hashCode()) % AVATAR_COLORS.size]
                        list.add(ContactItem(name, phone, init, col))
                    }
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allContacts.clear()
                allContacts.addAll(list)
                rebuildContactRows()
                if (activeTab == 2) contactsAdapter?.notifyDataSetChanged()
            }
        }.start()
    }

    private fun rebuildContactRows() {
        filteredRows.clear()
        alphaPos.clear()
        val q = searchQuery.trim().lowercase(Locale.US)
        val matching = if (q.isEmpty()) allContacts else allContacts.filter {
            it.name.lowercase(Locale.US).contains(q) || it.phone.contains(q)
        }
        var lastHdr = ""
        for (c in matching) {
            val ch = c.name.firstOrNull()?.uppercaseChar()?.let { if (it in 'A'..'Z') it.toString() else "#" } ?: "#"
            if (ch != lastHdr) {
                lastHdr = ch
                alphaPos[ch] = filteredRows.size
                filteredRows.add(ListRow(true, header = ch))
            }
            filteredRows.add(ListRow(false, contact = c))
        }
    }

    private fun styleTabs() {
        val accent = LauncherPrefs.currentTheme(this).accent
        val pillFill = (accent and 0xFFFFFF) or 0x2A000000
        val pillStroke = (accent and 0xFFFFFF) or 0x55000000
        for (i in 0 until tabBar.childCount) {
            val col = tabBar.getChildAt(i) as LinearLayout
            val on = i == activeTab
            val tint = if (on) accent else 0xAAFFFFFF.toInt()
            col.background = if (on) GlassUi.pill(this, pillFill, pillStroke) else null
            (col.getChildAt(0) as Icons.IconView).tint = tint
            (col.getChildAt(1) as TextView).apply {
                setTextColor(tint)
                typeface = LauncherPrefs.typeface(this@MwcLauncherContactsActivity, on)
                textSize = 9.5f * LauncherPrefs.fontScale(this@MwcLauncherContactsActivity)
            }
        }
    }

    private fun renderTab() {
        styleTabs()
        contentHost.removeAllViews()
        when (activeTab) {
            0 -> renderFavoritesTab()
            1 -> renderRecentsTab()
            2 -> renderContactsTab()
            3 -> renderKeypadTab()
            else -> renderSettingsTab()
        }
    }

    private fun buildTopHeader(title: String, rightIcon: String? = null, onRight: (() -> Unit)? = null): LinearLayout {
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 10), U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 8))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                background = GlassUi.card(context, 0x36, 0x55, 18f)
                addView(Icons.IconView(context, "back", Color.WHITE), LinearLayout.LayoutParams(U.dp(context, 18), U.dp(context, 18)))
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(U.dp(this@MwcLauncherContactsActivity, 36), U.dp(this@MwcLauncherContactsActivity, 36)).apply {
                rightMargin = U.dp(this@MwcLauncherContactsActivity, 12)
            })
            addView(GlassUi.themedText(context, title, 23f, Color.WHITE, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            if (rightIcon != null && onRight != null) {
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER
                    background = GlassUi.card(context, 0x36, 0x55, 18f)
                    addView(Icons.IconView(context, rightIcon, Color.WHITE), LinearLayout.LayoutParams(U.dp(context, 18), U.dp(context, 18)))
                    setOnClickListener { onRight() }
                }, LinearLayout.LayoutParams(U.dp(this@MwcLauncherContactsActivity, 36), U.dp(this@MwcLauncherContactsActivity, 36)))
            }
        }
    }

    // ---------- TAB 2: Contacts with A-Z Jump Index ----------
    private fun renderContactsTab() {
        val th = LauncherPrefs.currentTheme(this)
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(buildTopHeader("Contacts", "plus") {
            runCatching { startActivity(Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE)) }
                .onFailure { Toast.makeText(this, "No Contacts editor app available", Toast.LENGTH_SHORT).show() }
        })

        val searchBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GlassUi.pill(this@MwcLauncherContactsActivity, 0x26FFFFFF, 0x44FFFFFF)
            setPadding(U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 2), U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 2))
            addView(Icons.IconView(context, "search", 0xBBFFFFFF.toInt()), LinearLayout.LayoutParams(U.dp(context, 16), U.dp(context, 16)).apply { rightMargin = U.dp(context, 8) })
            addView(EditText(context).apply {
                hint = "Search contacts…"
                setText(searchQuery)
                setSingleLine(true)
                textSize = 14f * LauncherPrefs.fontScale(context)
                typeface = LauncherPrefs.typeface(context, false)
                setTextColor(Color.WHITE)
                setHintTextColor(0x99FFFFFF.toInt())
                background = null
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        searchQuery = s?.toString() ?: ""
                        rebuildContactRows()
                        contactsAdapter?.notifyDataSetChanged()
                    }
                })
            }, LinearLayout.LayoutParams(0, U.dp(this@MwcLauncherContactsActivity, 40), 1f))
        }
        wrap.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(U.dp(this@MwcLauncherContactsActivity, 14), 0, U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 8))
        })

        if (!hasReadContacts()) {
            val permCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                background = GlassUi.card(context, 0x30, 0x55, 18f)
                setPadding(U.dp(context, 18), U.dp(context, 18), U.dp(context, 18), U.dp(context, 18))
                addView(GlassUi.themedText(context, "Allow Contacts Access", 16f, Color.WHITE, bold = true))
                addView(GlassUi.themedText(context, "Grant Contacts permission to load your real phone contacts inside Liquide Contacts, or use the Keypad tab anytime.", 12.5f, 0xCCFFFFFF.toInt()).apply {
                    gravity = Gravity.CENTER; setPadding(0, U.dp(context, 6), 0, U.dp(context, 12))
                })
                addView(GlassUi.themedText(context, "Grant Permission", 13.5f, Color.WHITE, bold = true).apply {
                    background = GlassUi.pill(context, th.accent, 0x88FFFFFF.toInt())
                    setPadding(U.dp(context, 20), U.dp(context, 9), U.dp(context, 20), U.dp(context, 9))
                    setOnClickListener { requestContactsPerm() }
                })
            }
            wrap.addView(permCard, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 12), U.dp(this@MwcLauncherContactsActivity, 14), 0)
            })
            contentHost.addView(wrap)
            return
        }

        rebuildContactRows()
        val bodyRow = LinearLayout(this)
        contactsAdapter = ContactsAdapter()
        contactsLv = ListView(this).apply {
            divider = null
            isVerticalScrollBarEnabled = false
            adapter = contactsAdapter
            setOnItemClickListener { _, _, pos, _ ->
                val item = filteredRows.getOrNull(pos)?.contact ?: return@setOnItemClickListener
                showContactActions(item)
            }
        }
        bodyRow.addView(contactsLv, LinearLayout.LayoutParams(0, -1, 1f))

        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(U.dp(this@MwcLauncherContactsActivity, 2), U.dp(this@MwcLauncherContactsActivity, 6), U.dp(this@MwcLauncherContactsActivity, 6), U.dp(this@MwcLauncherContactsActivity, 6))
        }
        ("ABCDEFGHIJKLMNOPQRSTUVWXYZ#").forEach { ch ->
            val key = ch.toString()
            rail.addView(GlassUi.themedText(this, key, 9f, th.accent, bold = true).apply {
                gravity = Gravity.CENTER
                setOnClickListener {
                    val idx = alphaPos[key]
                    if (idx != null) contactsLv?.setSelection(idx)
                }
            }, LinearLayout.LayoutParams(U.dp(this, 18), 0, 1f))
        }
        bodyRow.addView(rail, LinearLayout.LayoutParams(-2, -1))
        wrap.addView(bodyRow, LinearLayout.LayoutParams(-1, 0, 1f))
        contentHost.addView(wrap)
    }

    private inner class ContactsAdapter : BaseAdapter() {
        override fun getCount(): Int = filteredRows.size
        override fun getItem(pos: Int): Any = filteredRows[pos]
        override fun getItemId(pos: Int): Long = pos.toLong()
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
            val row = filteredRows[pos]
            if (row.isHeader) {
                return GlassUi.themedText(this@MwcLauncherContactsActivity, row.header, 12.5f, 0xCCFFFFFF.toInt(), bold = true).apply {
                    setPadding(U.dp(context, 16), U.dp(context, 10), U.dp(context, 16), U.dp(context, 4))
                }
            }
            val item = row.contact!!
            return LinearLayout(this@MwcLauncherContactsActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(U.dp(context, 16), U.dp(context, 7), U.dp(context, 8), U.dp(context, 7))
                val av = FrameLayout(context).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(item.color, (item.color and 0xFFFFFF) or 0xAA000000.toInt())
                    ).apply { shape = GradientDrawable.OVAL }
                    addView(GlassUi.themedText(context, item.initials, 13f, Color.WHITE, bold = true).apply {
                        gravity = Gravity.CENTER
                    }, FrameLayout.LayoutParams(-1, -1))
                }
                addView(av, LinearLayout.LayoutParams(U.dp(context, 38), U.dp(context, 38)).apply { rightMargin = U.dp(context, 12) })
                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                col.addView(GlassUi.themedText(context, item.name, 15f, Color.WHITE, bold = true).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(GlassUi.themedText(context, item.phone, 11.5f, 0x99FFFFFF.toInt()).apply { maxLines = 1 })
                addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
    }

    private fun showContactActions(c: ContactItem) {
        val isFav = LauncherPrefs.customFavorites(this).any { it.second == c.phone }
        val opts = arrayOf(
            "Call (Liquid Call UI)",
            "System Dialer",
            "Send SMS Message",
            if (isFav) "Remove from Favorites" else "Add to Favorites",
            "Copy Number"
        )
        AlertDialog.Builder(this)
            .setTitle("${c.name}\n${c.phone}")
            .setItems(opts) { _, w ->
                when (w) {
                    0 -> startCallFlow(c.name, c.phone)
                    1 -> dialSystem(c.phone, direct = false)
                    2 -> runCatching { startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(c.phone)}"))) }
                        .onFailure { Toast.makeText(this, "No messaging app found", Toast.LENGTH_SHORT).show() }
                    3 -> {
                        val added = LauncherPrefs.toggleFavoriteContact(this, c.name, c.phone)
                        Toast.makeText(this, if (added) "Added to Favorites" else "Removed from Favorites", Toast.LENGTH_SHORT).show()
                    }
                    4 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("phone", c.phone))
                        Toast.makeText(this, "Copied ${c.phone}", Toast.LENGTH_SHORT).show()
                    }
                }
            }.show()
    }

    // ---------- TAB 3: Dark Glass Keypad Dialer ----------
    private fun renderKeypadTab() {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        wrap.addView(buildTopHeader("Keypad", "user") { activeTab = 2; renderTab() })

        val numRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(U.dp(this@MwcLauncherContactsActivity, 20), U.dp(this@MwcLauncherContactsActivity, 10), U.dp(this@MwcLauncherContactsActivity, 20), U.dp(this@MwcLauncherContactsActivity, 14))
        }
        val numTv = GlassUi.themedText(this, if (dialedNumber.isEmpty()) "Enter number" else dialedNumber, 28f, if (dialedNumber.isEmpty()) 0x55FFFFFF else Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.START
        }
        numRow.addView(numTv, LinearLayout.LayoutParams(0, -2, 1f))
        val backBtn = Icons.IconView(this, "close", 0xBBFFFFFF.toInt()).apply {
            setOnClickListener {
                if (dialedNumber.isNotEmpty()) {
                    dialedNumber = dialedNumber.dropLast(1)
                    numTv.text = if (dialedNumber.isEmpty()) "Enter number" else dialedNumber
                    numTv.setTextColor(if (dialedNumber.isEmpty()) 0x55FFFFFF else Color.WHITE)
                }
            }
            setOnLongClickListener {
                dialedNumber = ""
                numTv.text = "Enter number"
                numTv.setTextColor(0x55FFFFFF)
                true
            }
        }
        numRow.addView(backBtn, LinearLayout.LayoutParams(U.dp(this, 24), U.dp(this, 24)))
        wrap.addView(numRow)

        val keys = listOf(
            listOf("1" to "", "2" to "ABC", "3" to "DEF"),
            listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
            listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
            listOf("*" to "", "0" to "+", "#" to "")
        )
        val btnSize = U.dp(this, 72)
        keys.forEach { rowList ->
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER }
            rowList.forEach { (digit, sub) ->
                val padBtn = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    background = GlassUi.card(context, 0x26, 0x35, 36f)
                    addView(GlassUi.themedText(context, digit, 25f, Color.WHITE).apply {
                        gravity = Gravity.CENTER
                    })
                    if (sub.isNotEmpty()) {
                        addView(GlassUi.themedText(context, sub, 9.5f, 0xAAFFFFFF.toInt(), bold = true).apply {
                            gravity = Gravity.CENTER
                        })
                    }
                    setOnClickListener {
                        dialedNumber += digit
                        numTv.text = dialedNumber
                        numTv.setTextColor(Color.WHITE)
                        playKeyTone(digit)
                    }
                    if (digit == "0") {
                        setOnLongClickListener {
                            dialedNumber += "+"
                            numTv.text = dialedNumber
                            numTv.setTextColor(Color.WHITE)
                            true
                        }
                    }
                }
                r.addView(padBtn, LinearLayout.LayoutParams(btnSize, btnSize).apply {
                    setMargins(U.dp(this@MwcLauncherContactsActivity, 10), U.dp(this@MwcLauncherContactsActivity, 6), U.dp(this@MwcLauncherContactsActivity, 10), U.dp(this@MwcLauncherContactsActivity, 6))
                })
            }
            wrap.addView(r)
        }

        val actionRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, U.dp(this@MwcLauncherContactsActivity, 12), 0, U.dp(this@MwcLauncherContactsActivity, 8))
        }
        val callBtn = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF34C759.toInt()) }
            addView(Icons.IconView(context, "phone", Color.WHITE), FrameLayout.LayoutParams(U.dp(context, 28), U.dp(context, 28), Gravity.CENTER))
            setOnClickListener {
                if (dialedNumber.isBlank()) {
                    Toast.makeText(this@MwcLauncherContactsActivity, "Enter a phone number first", Toast.LENGTH_SHORT).show()
                } else {
                    val matched = allContacts.firstOrNull { it.phone.replace(" ", "").contains(dialedNumber.replace(" ", "")) }
                    startCallFlow(matched?.name ?: dialedNumber, dialedNumber)
                }
            }
        }
        actionRow.addView(callBtn, LinearLayout.LayoutParams(btnSize, btnSize))
        wrap.addView(actionRow)
        contentHost.addView(wrap)
    }

    private fun playKeyTone(d: String) {
        val t = when (d) {
            "0" -> ToneGenerator.TONE_DTMF_0; "1" -> ToneGenerator.TONE_DTMF_1; "2" -> ToneGenerator.TONE_DTMF_2
            "3" -> ToneGenerator.TONE_DTMF_3; "4" -> ToneGenerator.TONE_DTMF_4; "5" -> ToneGenerator.TONE_DTMF_5
            "6" -> ToneGenerator.TONE_DTMF_6; "7" -> ToneGenerator.TONE_DTMF_7; "8" -> ToneGenerator.TONE_DTMF_8
            "9" -> ToneGenerator.TONE_DTMF_9; "*" -> ToneGenerator.TONE_DTMF_S; "#" -> ToneGenerator.TONE_DTMF_P
            else -> ToneGenerator.TONE_DTMF_0
        }
        runCatching { toneGen?.startTone(t, 85) }
    }

    // ---------- TAB 0: Favorites ----------
    private fun renderFavoritesTab() {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(buildTopHeader("Favorites", "plus") { activeTab = 2; renderTab() })
        val favs = LauncherPrefs.customFavorites(this)
        val sc = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 8), U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 16))
        }
        if (favs.isEmpty()) {
            col.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = GlassUi.card(context, 0x28, 0x45, 20f)
                setPadding(U.dp(context, 20), U.dp(context, 24), U.dp(context, 20), U.dp(context, 24))
                addView(GlassUi.themedText(context, "No Favorites Yet", 16f, Color.WHITE, bold = true))
                addView(GlassUi.themedText(context, "Tap any contact in the Contacts tab and pick 'Add to Favorites' for one-tap calling.", 12.5f, 0xBBFFFFFF.toInt()).apply {
                    gravity = Gravity.CENTER; setPadding(0, U.dp(context, 6), 0, 0)
                })
            })
        } else {
            favs.forEach { (name, phone) ->
                col.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = GlassUi.card(context, 0x28, 0x45, 16f)
                    setPadding(U.dp(context, 14), U.dp(context, 12), U.dp(context, 14), U.dp(context, 12))
                    val cCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    cCol.addView(GlassUi.themedText(context, name, 15f, Color.WHITE, bold = true))
                    cCol.addView(GlassUi.themedText(context, phone, 12f, 0xAAFFFFFF.toInt()))
                    addView(cCol, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(Icons.IconView(context, "phone", 0xFF34C759.toInt()), LinearLayout.LayoutParams(U.dp(context, 22), U.dp(context, 22)))
                    setOnClickListener { startCallFlow(name, phone) }
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherContactsActivity, 8) })
            }
        }
        sc.addView(col)
        wrap.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
        contentHost.addView(wrap)
    }

    // ---------- TAB 1: Recents ----------
    private fun renderRecentsTab() {
        val th = LauncherPrefs.currentTheme(this)
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(buildTopHeader("Recents", "trash") {
            LauncherPrefs.clearRecents(this)
            renderTab()
        })
        val recents = LauncherPrefs.localRecents(this)
        val sc = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 8), U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 16))
        }
        if (recents.isEmpty()) {
            col.addView(GlassUi.themedText(this, "Calls dialed from Liquide Contacts appear here.", 13f, 0xAAFFFFFF.toInt()).apply {
                gravity = Gravity.CENTER; setPadding(0, U.dp(context, 36), 0, 0)
            })
        } else {
            val sdf = SimpleDateFormat("MMM d · HH:mm", Locale.US)
            recents.forEach { (name, phone, ts) ->
                col.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = GlassUi.card(context, 0x26, 0x40, 16f)
                    setPadding(U.dp(context, 14), U.dp(context, 11), U.dp(context, 14), U.dp(context, 11))
                    val cCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    cCol.addView(GlassUi.themedText(context, name, 14.5f, Color.WHITE, bold = true))
                    cCol.addView(GlassUi.themedText(context, "$phone · ${sdf.format(Date(ts))}", 11.5f, 0x99FFFFFF.toInt()))
                    addView(cCol, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(Icons.IconView(context, "phone", th.accent), LinearLayout.LayoutParams(U.dp(context, 20), U.dp(context, 20)))
                    setOnClickListener { startCallFlow(name, phone) }
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherContactsActivity, 7) })
            }
        }
        sc.addView(col)
        wrap.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
        contentHost.addView(wrap)
    }

    // ---------- TAB 4: Contacts Settings ----------
    private fun renderSettingsTab() {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(buildTopHeader("Contacts Settings"))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 8), U.dp(this@MwcLauncherContactsActivity, 14), U.dp(this@MwcLauncherContactsActivity, 16))
        }
        fun row(title: String, sub: String, fn: () -> Unit) {
            col.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = GlassUi.card(context, 0x2A, 0x48, 18f)
                setPadding(U.dp(context, 14), U.dp(context, 13), U.dp(context, 14), U.dp(context, 13))
                val tc = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                tc.addView(GlassUi.themedText(context, title, 14.5f, Color.WHITE, bold = true))
                tc.addView(GlassUi.themedText(context, sub, 11.5f, 0xAAFFFFFF.toInt()))
                addView(tc, LinearLayout.LayoutParams(0, -2, 1f))
                addView(GlassUi.themedText(context, ">", 15f, 0xAAFFFFFF.toInt()))
                setOnClickListener { fn() }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherContactsActivity, 10) })
        }
        row("Liquid Glass Call Screen", if (LauncherPrefs.inAppCallScreen(this)) "Enabled (Liquid UI + System Dialer)" else "Disabled (System Dialer Only)") {
            LauncherPrefs.setInAppCallScreen(this, !LauncherPrefs.inAppCallScreen(this))
            renderTab()
        }
        row("Preview Liquid Call UI", "See Incoming / Calling glass call screen") {
            startCallFlow("Alena Delarosa", "+1 70468 XXXXX", previewOnly = true)
        }
        row("Return to MWCLauncher", "Back to home screen") { finish() }
        row("Return to Hallan Hot Manager", "Keep launcher ready & open file manager") {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            finish()
        }
        wrap.addView(col, LinearLayout.LayoutParams(-1, 0, 1f))
        contentHost.addView(wrap)
    }

    // ---------- Liquid Glass Call Screen Overlay ----------
    private fun startCallFlow(name: String, phone: String, previewOnly: Boolean = false) {
        LauncherPrefs.pushRecentCall(this, name, phone)
        if (!previewOnly && !LauncherPrefs.inAppCallScreen(this)) {
            dialSystem(phone, direct = false)
            return
        }
        showCallOverlay(name, phone, previewOnly)
    }

    private fun dialSystem(phone: String, direct: Boolean) {
        val uri = Uri.parse("tel:" + Uri.encode(phone))
        val canDirect = direct && (Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED)
        val action = if (canDirect) Intent.ACTION_CALL else Intent.ACTION_DIAL
        runCatching { startActivity(Intent(action, uri)) }
            .onFailure { Toast.makeText(this, "No phone dialer app available", Toast.LENGTH_SHORT).show() }
    }

    private fun showCallOverlay(name: String, phone: String, previewOnly: Boolean) {
        val th = LauncherPrefs.currentTheme(this)
        callOverlay.removeAllViews()
        callOverlay.visibility = View.VISIBLE
        val bg = FrameLayout(this)
        bg.addView(LiquidWallpaperView(this).apply { refreshFromPrefs() }, FrameLayout.LayoutParams(-1, -1))
        bg.addView(View(this).apply { setBackgroundColor(0x88081028.toInt()) }, FrameLayout.LayoutParams(-1, -1))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(U.dp(context, 24), U.dp(context, 62), U.dp(context, 24), U.dp(context, 42))
        }
        val stateTv = GlassUi.themedText(this, if (previewOnly) "Incoming Call" else "Calling…", 15f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.CENTER }
        col.addView(stateTv)

        val avatar = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(th.accent, th.secondary)
            ).apply { shape = GradientDrawable.OVAL }
            addView(Icons.IconView(context, "user", 0xEEFFFFFF.toInt()), FrameLayout.LayoutParams(U.dp(context, 52), U.dp(context, 52), Gravity.CENTER))
        }
        col.addView(avatar, LinearLayout.LayoutParams(U.dp(this, 108), U.dp(this, 108)).apply {
            topMargin = U.dp(this@MwcLauncherContactsActivity, 20)
            bottomMargin = U.dp(this@MwcLauncherContactsActivity, 16)
        })
        col.addView(GlassUi.themedText(this, name, 25f, Color.WHITE, bold = true).apply { gravity = Gravity.CENTER })
        col.addView(GlassUi.themedText(this, phone, 15f, 0xCCFFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, U.dp(context, 4), 0, U.dp(context, 28))
        })
        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        var muted = false; var held = false; var speaker = false
        fun circleBtn(icon: String, label: String, bgCol: Int, fn: (FrameLayout, TextView) -> Unit): LinearLayout {
            val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            val circle = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(bgCol)
                    setStroke(U.dp(context, 1), 0x44FFFFFF)
                }
                addView(Icons.IconView(context, icon, Color.WHITE), FrameLayout.LayoutParams(U.dp(context, 24), U.dp(context, 24), Gravity.CENTER))
            }
            val lbl = GlassUi.themedText(this, label, 11.5f, 0xEEFFFFFF.toInt()).apply {
                gravity = Gravity.CENTER; setPadding(0, U.dp(context, 6), 0, 0)
            }
            circle.setOnClickListener { fn(circle, lbl) }
            wrap.addView(circle, LinearLayout.LayoutParams(U.dp(this, 64), U.dp(this, 64)))
            wrap.addView(lbl)
            return wrap
        }

        val r1 = LinearLayout(this).apply { gravity = Gravity.CENTER }
        r1.addView(circleBtn("volume", "Audio", 0x33FFFFFF) { c, _ ->
            speaker = !speaker
            (c.background as GradientDrawable).setColor(if (speaker) th.accent else 0x33FFFFFF)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        r1.addView(circleBtn("pause", "Hold", 0x33FFFFFF) { c, _ ->
            held = !held
            (c.background as GradientDrawable).setColor(if (held) 0xCCF59E0B.toInt() else 0x33FFFFFF)
            stateTv.text = if (held) "On Hold" else "Calling…"
        }, LinearLayout.LayoutParams(0, -2, 1f))
        r1.addView(circleBtn("mute", "Mute", 0x33FFFFFF) { c, _ ->
            muted = !muted
            (c.background as GradientDrawable).setColor(if (muted) 0xCCEF4444.toInt() else 0x33FFFFFF)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(r1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcLauncherContactsActivity, 20) })

        val r2 = LinearLayout(this).apply { gravity = Gravity.CENTER }
        r2.addView(circleBtn("phone", "Place Call", 0xFF34C759.toInt()) { _, _ ->
            callOverlay.visibility = View.GONE
            dialSystem(phone, direct = false)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        r2.addView(circleBtn("close", "End", 0xFFFF3B30.toInt()) { _, _ ->
            callOverlay.visibility = View.GONE
        }, LinearLayout.LayoutParams(0, -2, 1f))
        r2.addView(circleBtn("grid", "Keypad", 0x33FFFFFF) { _, _ ->
            callOverlay.visibility = View.GONE
            activeTab = 3; renderTab()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(r2, LinearLayout.LayoutParams(-1, -2))

        bg.addView(col, FrameLayout.LayoutParams(-1, -1))
        callOverlay.addView(bg, FrameLayout.LayoutParams(-1, -1))

        if (!previewOnly) {
            Handler(Looper.getMainLooper()).postDelayed({
                if (!isFinishing && !isDestroyed && callOverlay.visibility == View.VISIBLE) {
                    dialSystem(phone, direct = false)
                }
            }, 900L)
        }
    }
}
