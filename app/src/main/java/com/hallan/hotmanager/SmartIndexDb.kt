package com.hallan.hotmanager

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.BitmapFactory
import android.os.Environment
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persistent WAL-enabled SQLite file & offline OCR/AI tag index.
 * Enables instant global search across filenames, extensions, smart tags,
 * and on-device ML Kit OCR text extracted from photos, screenshots, and receipts.
 */
object SmartIndexDb {
    private const val DB_NAME = "hallan_smart_index.db"
    private const val DB_VER = 1
    private const val TABLE = "files"

    data class IndexedRow(
        val path: String,
        val name: String,
        val ext: String,
        val size: Long,
        val mtime: Long,
        val category: String,
        val ocrText: String,
        val aiTags: String
    )

    private val runningScan = AtomicBoolean(false)
    @Volatile var lastIndexedCount: Int = 0
    @Volatile var lastOcrCount: Int = 0

    private class Helper(c: Context) : SQLiteOpenHelper(c.applicationContext, DB_NAME, null, DB_VER) {
        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            runCatching { db.enableWriteAheadLogging() }
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE (
                    path TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    name_low TEXT NOT NULL,
                    ext TEXT NOT NULL,
                    size INTEGER NOT NULL,
                    mtime INTEGER NOT NULL,
                    category TEXT NOT NULL,
                    ocr_text TEXT NOT NULL DEFAULT '',
                    ai_tags TEXT NOT NULL DEFAULT '',
                    ocr_done INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_name_low ON $TABLE(name_low)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_ext ON $TABLE(ext)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_cat ON $TABLE(category)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            db.execSQL("DROP TABLE IF EXISTS $TABLE")
            onCreate(db)
        }
    }

    @Volatile private var helper: Helper? = null

    private fun db(c: Context): Helper =
        helper ?: synchronized(this) {
            helper ?: Helper(c).also { helper = it }
        }

    fun classifyTag(name: String, ext: String, path: String): String {
        val low = name.lowercase(Locale.US)
        val pLow = path.lowercase(Locale.US)
        return when {
            "screenshot" in low || "screenshots" in pLow -> "Screenshot"
            "receipt" in low || "invoice" in low || "bill" in low -> "Receipt"
            "passport" in low || "id_card" in low || "license" in low || "certificate" in low -> "ID & Docs"
            ext in U.IMAGE -> "Image"
            ext in U.VIDEO -> "Video"
            ext in U.AUDIO -> "Audio"
            ext == "pdf" -> "PDF"
            ext in U.TEXT || ext in setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub") -> "Document"
            ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz") -> "Archive"
            ext in setOf("apk", "apks", "xapk") -> "APK"
            else -> "File"
        }
    }

    fun stats(c: Context): Pair<Int, Int> {
        return runCatching {
            val d = db(c).readableDatabase
            val total = d.rawQuery("SELECT COUNT(*) FROM $TABLE", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val ocr = d.rawQuery("SELECT COUNT(*) FROM $TABLE WHERE ocr_done = 1", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            total to ocr
        }.getOrDefault(0 to 0)
    }

    fun search(c: Context, query: String, limit: Int = 250): List<IndexedRow> {
        val q = query.trim().lowercase(Locale.US)
        if (q.length < 2) return emptyList()
        val like = "%$q%"
        val out = ArrayList<IndexedRow>()
        runCatching {
            db(c).readableDatabase.rawQuery(
                """
                SELECT path, name, ext, size, mtime, category, ocr_text, ai_tags
                FROM $TABLE
                WHERE name_low LIKE ? OR ext = ? OR LOWER(ocr_text) LIKE ? OR LOWER(ai_tags) LIKE ? OR LOWER(category) LIKE ?
                ORDER BY CASE WHEN name_low LIKE ? THEN 0 ELSE 1 END, mtime DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(like, q.removePrefix("."), like, like, like, "$q%", limit.toString())
            ).use { cur ->
                while (cur.moveToNext()) {
                    val path = cur.getString(0)
                    if (!File(path).exists()) continue
                    out.add(
                        IndexedRow(
                            path = path,
                            name = cur.getString(1),
                            ext = cur.getString(2),
                            size = cur.getLong(3),
                            mtime = cur.getLong(4),
                            category = cur.getString(5),
                            ocrText = cur.getString(6),
                            aiTags = cur.getString(7)
                        )
                    )
                }
            }
        }
        return out
    }

    fun clearIndex(c: Context) {
        runCatching { db(c).writableDatabase.delete(TABLE, null, null) }
    }

    fun isIndexing(): Boolean = runningScan.get()

    /**
     * Indexes files on primary storage into SQLite and optionally runs offline ML Kit
     * OCR + Image Labeling on up to [maxOcrImages] unindexed images (receipts, screenshots, docs).
     */
    fun rebuildIndex(
        c: Context,
        runOcr: Boolean = true,
        maxOcrImages: Int = 45,
        onProgress: ((String) -> Unit)? = null,
        onDone: ((Int, Int) -> Unit)? = null
    ) {
        if (!runningScan.compareAndSet(false, true)) {
            onDone?.invoke(lastIndexedCount, lastOcrCount)
            return
        }
        Thread {
            var indexed = 0
            var ocrDone = 0
            try {
                val root = Environment.getExternalStorageDirectory()
                val wdb = db(c).writableDatabase
                val existingOcr = HashSet<String>()
                wdb.rawQuery("SELECT path FROM $TABLE WHERE ocr_done = 1", null).use { cur ->
                    while (cur.moveToNext()) existingOcr.add(cur.getString(0))
                }
                val ocrCandidates = ArrayList<File>()
                val skipDirs = setOf(".thumbnails", "cache", "code_cache", ".trash")

                wdb.beginTransaction()
                try {
                    val stack = ArrayDeque<File>()
                    stack.add(root)
                    while (stack.isNotEmpty() && indexed < 35_000) {
                        val dir = stack.removeLast()
                        val list = dir.listFiles() ?: continue
                        for (f in list) {
                            val nm = f.name
                            if (nm.startsWith(".hallan") || nm.lowercase(Locale.US) in skipDirs) continue
                            if (f.isDirectory) {
                                if (f.absolutePath.contains("/Android/data", ignoreCase = true) ||
                                    f.absolutePath.contains("/Android/obb", ignoreCase = true)
                                ) continue
                                stack.add(f)
                            } else {
                                val ext = U.ext(nm)
                                val cat = classifyTag(nm, ext, f.absolutePath)
                                val cv = ContentValues().apply {
                                    put("path", f.absolutePath)
                                    put("name", nm)
                                    put("name_low", nm.lowercase(Locale.US))
                                    put("ext", ext)
                                    put("size", f.length())
                                    put("mtime", f.lastModified())
                                    put("category", cat)
                                    put("ai_tags", cat)
                                    if (f.absolutePath !in existingOcr) put("ocr_done", 0)
                                }
                                wdb.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                                val updateCv = ContentValues().apply {
                                    put("size", f.length())
                                    put("mtime", f.lastModified())
                                    put("category", cat)
                                }
                                wdb.update(TABLE, updateCv, "path = ?", arrayOf(f.absolutePath))
                                indexed++
                                if (runOcr && ext in U.IMAGE && f.absolutePath !in existingOcr && f.length() in 10_000L..(18L shl 20)) {
                                    if (cat == "Screenshot" || cat == "Receipt" || cat == "ID & Docs" || ocrCandidates.size < maxOcrImages) {
                                        ocrCandidates.add(f)
                                    }
                                }
                                if (indexed % 1500 == 0) onProgress?.invoke("Indexed $indexed files…")
                            }
                        }
                    }
                    wdb.setTransactionSuccessful()
                } finally {
                    wdb.endTransaction()
                }

                // Run offline ML Kit OCR + smart tags on top candidate images
                if (runOcr && ocrCandidates.isNotEmpty()) {
                    val targets = ocrCandidates.sortedByDescending { it.lastModified() }.take(maxOcrImages)
                    for ((i, f) in targets.withIndex()) {
                        onProgress?.invoke("Smart OCR ${i + 1}/${targets.size}: ${f.name}")
                        val bmp = decodeSmallBitmap(f, 960) ?: continue
                        val ocrTxt = extractTextBlocking(bmp)
                        val labels = extractLabelsBlocking(bmp)
                        bmp.recycle()
                        val mergedTags = (listOf(classifyTag(f.name, U.ext(f.name), f.absolutePath)) + labels)
                            .distinct().joinToString(", ")
                        val cv = ContentValues().apply {
                            put("ocr_text", ocrTxt.take(2500))
                            put("ai_tags", mergedTags.take(400))
                            put("ocr_done", 1)
                        }
                        wdb.update(TABLE, cv, "path = ?", arrayOf(f.absolutePath))
                        ocrDone++
                    }
                }
                lastIndexedCount = indexed
                lastOcrCount = ocrDone
                U.prefs(c).edit()
                    .putLong("smart_index_last_ms", System.currentTimeMillis())
                    .putInt("smart_index_count", indexed)
                    .apply()
            } finally {
                runningScan.set(false)
                onDone?.invoke(indexed, ocrDone)
            }
        }.start()
    }

    private fun decodeSmallBitmap(file: File, maxDim: Int) = runCatching {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, b)
        var s = 1
        while (b.outWidth / s > maxDim || b.outHeight / s > maxDim) s *= 2
        BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
    }.getOrNull()

    private fun extractTextBlocking(bmp: android.graphics.Bitmap): String {
        val latch = CountDownLatch(1)
        var out = ""
        OfflineAi.recognizeText(bmp) { txt ->
            out = txt.replace('\n', ' ').trim()
            latch.countDown()
        }
        latch.await(6, TimeUnit.SECONDS)
        return out
    }

    private fun extractLabelsBlocking(bmp: android.graphics.Bitmap): List<String> {
        val latch = CountDownLatch(1)
        var out: List<String> = emptyList()
        OfflineAi.labelImage(bmp) { pairs ->
            out = pairs.filter { it.second >= 0.55f }.take(5).map { it.first }
            latch.countDown()
        }
        latch.await(5, TimeUnit.SECONDS)
        return out
    }
}
