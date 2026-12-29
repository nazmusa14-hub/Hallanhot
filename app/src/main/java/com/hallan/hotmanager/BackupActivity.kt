package com.hallan.hotmanager

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Encrypted Backup & Sync Center (.hmbak PBKDF2 + AES-256-GCM),
 * Smart SQLite/OCR Index Manager, and Scheduled Maintenance Jobs UI.
 */
class BackupActivity : BaseActivity() {
    private lateinit var body: LinearLayout
    private val REQ_PICK_BAK = 7801

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = newRoot("Backup & Smart Jobs", listOf("refresh" to { render() }))
        val sc = ScrollView(this)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 14), U.dp(context, 10), U.dp(context, 14), U.dp(context, 24))
        }
        sc.addView(body)
        root.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        render()
    }

    private fun render() {
        body.removeAllViews()
        val t = Th.cur
        val sdf = SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.US)

        // Hero Banner
        val lastBak = U.prefs(this).getLong("last_backup_ms", 0L)
        val (idxCount, ocrCount) = SmartIndexDb.stats(this)
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = U.round(context, t.accent, 18)
            setPadding(U.dp(context, 16), U.dp(context, 16), U.dp(context, 16), U.dp(context, 16))
            addView(U.text(context, "Encrypted Backup & Index", 17f, Color.WHITE).apply { typeface = Fonts.face(Typeface.BOLD) })
            addView(U.text(context, "AES-256-GCM (.hmbak) · SQLite OCR Index: $idxCount files ($ocrCount OCR)", 11.5f, 0xEEFFFFFF.toInt()).apply {
                setPadding(0, U.dp(context, 4), 0, 0)
            })
            addView(U.text(context, if (lastBak > 0L) "Last backup: ${sdf.format(Date(lastBak))}" else "No backup created yet", 11f, 0xCCFFFFFF.toInt()).apply {
                setPadding(0, U.dp(context, 2), 0, 0)
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@BackupActivity, 14) })

        fun cardRow(icon: String, color: Int, title: String, sub: String, fn: () -> Unit) {
            body.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = U.cardBg(context, t.surface, 14)
                setPadding(U.dp(context, 14), U.dp(context, 13), U.dp(context, 14), U.dp(context, 13))
                addView(U.iconTile(context, icon, color, 34, 9), LinearLayout.LayoutParams(U.dp(context, 34), U.dp(context, 34)).apply {
                    rightMargin = U.dp(context, 12)
                })
                val tc = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                tc.addView(U.text(context, title, 14f, t.text).apply { typeface = Fonts.face(Typeface.BOLD) })
                tc.addView(U.text(context, sub, 11.5f, t.sub))
                addView(tc, LinearLayout.LayoutParams(0, -2, 1f))
                setOnClickListener { fn() }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@BackupActivity, 8) })
        }

        // Section 1: Encrypted Backup
        body.addView(U.eyebrow(this, "ENCRYPTED BACKUP (.HMBAK)", t.accent).apply { setPadding(U.dp(context, 4), U.dp(context, 4), 0, U.dp(context, 6)) })
        cardRow("lock", 0xFF0A84FF.toInt(), "Create Encrypted Backup", "Save themes, launcher, VPN nodes, rules & bookmarks") { promptExport() }
        cardRow("download", 0xFF34C759.toInt(), "Restore from .hmbak File", "Pick any encrypted backup archive to import") {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            runCatching { startActivityForResult(i, REQ_PICK_BAK) }.onFailure { toast("No file picker available") }
        }

        // Section 2: Smart Index & Scheduled Maintenance
        body.addView(U.eyebrow(this, "SMART INDEX & MAINTENANCE JOBS", t.accent).apply { setPadding(U.dp(context, 4), U.dp(context, 10), 0, U.dp(context, 6)) })
        cardRow("search", 0xFF7C4DFF.toInt(), "Rebuild Smart Index & OCR", "Index files into SQLite + offline ML Kit OCR/tags") {
            if (SmartIndexDb.isIndexing()) {
                toast("Indexing already in progress…")
                return@cardRow
            }
            toast("Indexing & running smart OCR in background…")
            SmartIndexDb.rebuildIndex(this, runOcr = true, maxOcrImages = 45, onDone = { idx, ocr ->
                runOnUiThread {
                    toast("Indexed $idx files ($ocr images OCR tagged)")
                    render()
                }
            })
        }
        cardRow("clean", 0xFFFF9500.toInt(), "Clean Residual Cache Now", "Remove temporary files & stale thumbnails safely") {
            Thread {
                val freed = HallanMaintenanceJob.cleanResidualCache(this)
                runOnUiThread { toast("Cleaned ${U.size(freed)} safely"); render() }
            }.start()
        }

        val autoRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = U.cardBg(context, t.surface, 14)
            setPadding(U.dp(context, 14), U.dp(context, 12), U.dp(context, 14), U.dp(context, 12))
            val tc = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            tc.addView(U.text(context, "Daily Auto-Maintenance Job", 14f, t.text).apply { typeface = Fonts.face(Typeface.BOLD) })
            tc.addView(U.text(context, "JobScheduler: refreshes SQLite index & cleans cache on charge", 11f, t.sub))
            addView(tc, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Switch(context).apply {
                isChecked = HallanMaintenanceJob.isEnabled(this@BackupActivity)
                setOnCheckedChangeListener { _, chk ->
                    val ok = HallanMaintenanceJob.setEnabled(this@BackupActivity, chk)
                    toast(if (!chk) "Auto-maintenance paused" else if (ok) "Daily job scheduled" else "Could not schedule job")
                }
            })
        }
        body.addView(autoRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@BackupActivity, 14) })

        // Section 3: Saved Backups
        val list = BackupManager.listBackups()
        body.addView(U.eyebrow(this, "SAVED BACKUPS (${list.size})", t.accent).apply { setPadding(U.dp(context, 4), U.dp(context, 4), 0, U.dp(context, 6)) })
        if (list.isEmpty()) {
            body.addView(U.text(this, "Backups are saved in Documents/HallanBackups/", 12f, t.sub).apply {
                setPadding(U.dp(context, 4), U.dp(context, 4), 0, 0)
            })
        } else {
            list.forEach { f ->
                cardRow("archive", 0xFF00897B.toInt(), f.name, "${U.size(f.length())} · ${sdf.format(Date(f.lastModified()))}") {
                    showBackupActions(f)
                }
            }
        }
    }

    private fun promptExport() {
        val et = EditText(this).apply {
            hint = "Backup password (min 4 chars)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Encrypt Backup (.hmbak)")
            .setMessage("This password encrypts your settings, MWCLauncher layout, MWCvpn nodes, rules & bookmarks with AES-256-GCM.")
            .setView(et)
            .setPositiveButton("Export") { _, _ ->
                val pw = et.text.toString()
                if (pw.length < 4) { toast("Password must be at least 4 characters"); return@setPositiveButton }
                Thread {
                    val res = BackupManager.exportBackup(this, pw)
                    runOnUiThread {
                        res.onSuccess { f ->
                            toast("Saved ${f.name}")
                            render()
                        }.onFailure { toast("Backup failed: ${it.message}") }
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showBackupActions(file: File) {
        AlertDialog.Builder(this)
            .setTitle(file.name)
            .setItems(arrayOf("Restore Backup", "Share Encrypted File", "Delete Backup")) { _, w ->
                when (w) {
                    0 -> promptRestore(file.readBytes(), file.name)
                    1 -> runCatching {
                        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share Backup"))
                    }.onFailure { toast("Unable to share file") }
                    2 -> {
                        if (file.delete()) { toast("Deleted backup"); render() }
                    }
                }
            }.show()
    }

    private fun promptRestore(blob: ByteArray, label: String) {
        val et = EditText(this).apply {
            hint = "Enter backup password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Restore $label")
            .setView(et)
            .setPositiveButton("Decrypt & Restore") { _, _ ->
                val pw = et.text.toString()
                Thread {
                    val res = BackupManager.inspectAndRestore(this, blob, pw)
                    runOnUiThread {
                        res.onSuccess { msg ->
                            toast(msg)
                            render()
                        }.onFailure {
                            toast("Restore failed: wrong password or corrupted backup")
                        }
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK || req != REQ_PICK_BAK) return
        val uri = data?.data ?: return
        val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            toast("Could not read backup file")
            return
        }
        promptRestore(bytes, "selected .hmbak")
    }
}
