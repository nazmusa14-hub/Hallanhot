package com.hallan.hotmanager

import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.io.File

class SearchActivity : BaseActivity() {
    private val items = mutableListOf<FileItem>()
    private lateinit var adapter: FileAdapter
    private lateinit var status: TextView
    private val h = Handler(Looper.getMainLooper())
    private var token = 0
    private val run = Runnable { search() }
    private lateinit var et: EditText

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val t = Th.cur
        val root = newRoot("Smart Search", listOf("sparkle" to {
            if (SmartIndexDb.isIndexing()) {
                toast("Smart OCR index running…")
            } else {
                toast("Building SQLite + Offline OCR index…")
                SmartIndexDb.rebuildIndex(this, runOcr = true, maxOcrImages = 45, onDone = { idx, ocr ->
                    runOnUiThread {
                        status.text = "Indexed $idx files ($ocr OCR tagged)"
                        if (et.text.toString().trim().length >= 2) search()
                    }
                })
            }
        }))
        et = EditText(this).apply {
            hint = "Search name, extension, or OCR text in photos…"; setHintTextColor(t.sub); setTextColor(t.text); isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(U.dp(context, 16), U.dp(context, 12), U.dp(context, 16), U.dp(context, 12))
            background = U.round(context, t.surface, 16)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { h.removeCallbacks(run); h.postDelayed(run, 350) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        root.addView(et, LinearLayout.LayoutParams(-1, -2).apply { setMargins(U.dp(this@SearchActivity, 12), U.dp(this@SearchActivity, 12), U.dp(this@SearchActivity, 12), U.dp(this@SearchActivity, 4)) })
        status = U.text(this, "Type at least 2 letters", 12f, t.sub).apply { setPadding(U.dp(context, 18), 0, 0, U.dp(context, 4)) }
        root.addView(status)
        adapter = FileAdapter(this, items, emptySet())
        root.addView(ListView(this).apply {
            divider = null; adapter = this@SearchActivity.adapter
            setOnItemClickListener { _, _, i, _ -> Opener.open(this@SearchActivity, items[i].path, items.filter { !it.dir }.map { it.path }) { search() } }
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        addMini(root)
        setContentView(root)
    }

    private fun search() {
        val q = et.text.toString().trim()
        val my = ++token
        if (q.length < 2) { items.clear(); adapter.notifyDataSetChanged(); status.text = "Type at least 2 letters"; return }
        status.text = "Searching\u2026"
        Thread {
            val indexed = SmartIndexDb.search(this, q, 250).map {
                FileItem(it.name, it.path, false, it.size, it.mtime)
            }
            val nativeHits = NativeBridge.searchFiles(Environment.getExternalStorageDirectory().path, q, 300).map {
                val f = File(it); FileItem(f.name, it, f.isDirectory, f.length(), f.lastModified())
            }
            val merged = (indexed + nativeHits).distinctBy { it.path }
                .sortedWith(compareBy({ !it.dir }, { it.name.lowercase() }))
            val srcNote = if (indexed.isNotEmpty()) " (${indexed.size} from Smart OCR Index)" else ""
            runOnUiThread {
                if (my != token) return@runOnUiThread
                items.clear(); items.addAll(merged); adapter.notifyDataSetChanged()
                status.text = if (merged.isEmpty()) "No results" else "${merged.size} result(s)$srcNote"
            }
        }.start()
    }
}
