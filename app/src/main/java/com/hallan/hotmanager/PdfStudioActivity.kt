package com.hallan.hotmanager

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full Document Scanner & PDF Suite powered purely by Android's native
 * PdfDocument + PdfRenderer APIs (zero native bloat, works 100% offline):
 *  - Document Scanner / Image-to-PDF (auto high-contrast crisp scan mode)
 *  - Merge Multiple PDFs
 *  - Split / Extract Page Range
 *  - Compress PDF (optimized DPI + JPEG re-encode)
 *  - E-Signature Draw & Stamp onto any PDF page
 */
class PdfStudioActivity : BaseActivity() {
    private val REQ_SCAN_IMAGES = 8101
    private val REQ_MERGE_PDFS = 8102
    private val REQ_SPLIT_PDF = 8103
    private val REQ_COMPRESS_PDF = 8104
    private val REQ_SIGN_PDF = 8105

    private lateinit var body: LinearLayout

    private fun outDir(): File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
        "HallanPDF"
    ).apply { mkdirs() }

    private fun stampName(prefix: String): String =
        "${prefix}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.pdf"

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = newRoot("PDF & Document Studio", listOf("refresh" to { render() }))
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
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = U.round(context, 0xFFD32F2F.toInt(), 18)
            setPadding(U.dp(context, 16), U.dp(context, 16), U.dp(context, 16), U.dp(context, 16))
            addView(U.text(context, "Document Scanner & PDF Suite", 17f, Color.WHITE).apply { typeface = Fonts.face(Typeface.BOLD) })
            addView(U.text(context, "Scan, enhance, merge, split, compress & e-sign PDFs offline", 11.5f, 0xEEFFFFFF.toInt()).apply {
                setPadding(0, U.dp(context, 4), 0, 0)
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@PdfStudioActivity, 14) })

        fun toolCard(icon: String, color: Int, title: String, sub: String, fn: () -> Unit) {
            body.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = U.cardBg(context, t.surface, 14)
                setPadding(U.dp(context, 14), U.dp(context, 13), U.dp(context, 14), U.dp(context, 13))
                addView(U.iconTile(context, icon, color, 36, 10), LinearLayout.LayoutParams(U.dp(context, 36), U.dp(context, 36)).apply {
                    rightMargin = U.dp(context, 12)
                })
                val tc = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                tc.addView(U.text(context, title, 14.5f, t.text).apply { typeface = Fonts.face(Typeface.BOLD) })
                tc.addView(U.text(context, sub, 11.5f, t.sub))
                addView(tc, LinearLayout.LayoutParams(0, -2, 1f))
                setOnClickListener { fn() }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@PdfStudioActivity, 9) })
        }

        toolCard("image", 0xFF0A84FF.toInt(), "Scan Images → PDF", "Auto-contrast document scan filter + multi-page PDF") {
            pickMultiple("image/*", REQ_SCAN_IMAGES)
        }
        toolCard("layers", 0xFF7C4DFF.toInt(), "Merge PDFs", "Combine 2 or more PDF files into one document") {
            pickMultiple("application/pdf", REQ_MERGE_PDFS)
        }
        toolCard("scissors", 0xFFFF9500.toInt(), "Split / Extract Pages", "Save a chosen page range (e.g. 1-3) as a new PDF") {
            pickSingle("application/pdf", REQ_SPLIT_PDF)
        }
        toolCard("archive", 0xFF00897B.toInt(), "Compress PDF", "Reduce PDF file size while keeping text crisp") {
            pickSingle("application/pdf", REQ_COMPRESS_PDF)
        }
        toolCard("edit", 0xFFE91E63.toInt(), "E-Sign PDF", "Draw your signature & stamp it onto any page") {
            pickSingle("application/pdf", REQ_SIGN_PDF)
        }

        val files = outDir().listFiles()?.filter { it.extension.equals("pdf", true) }?.sortedByDescending { it.lastModified() } ?: emptyList()
        body.addView(U.eyebrow(this, "RECENT OUTPUT PDFs (${files.size})", t.accent).apply { setPadding(U.dp(context, 4), U.dp(context, 10), 0, U.dp(context, 6)) })
        if (files.isEmpty()) {
            body.addView(U.text(this, "Saved PDFs appear in Documents/HallanPDF/", 12f, t.sub).apply { setPadding(U.dp(context, 4), 0, 0, 0) })
        } else {
            files.take(15).forEach { f ->
                toolCard("doc", 0xFFD32F2F.toInt(), f.name, U.size(f.length())) {
                    AlertDialog.Builder(this).setTitle(f.name)
                        .setItems(arrayOf("Open in PDF Viewer", "Share PDF", "Delete")) { _, w ->
                            when (w) {
                                0 -> startActivity(Intent(this, PdfViewerActivity::class.java).putExtra("path", f.absolutePath))
                                1 -> runCatching {
                                    val u = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
                                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share PDF"))
                                }
                                2 -> { if (f.delete()) render() }
                            }
                        }.show()
                }
            }
        }
    }

    private fun pickSingle(mime: String, req: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
        runCatching { startActivityForResult(i, req) }.onFailure { toast("No file picker found") }
    }

    private fun pickMultiple(mime: String, req: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        runCatching { startActivityForResult(i, req) }.onFailure { toast("No file picker found") }
    }

    private fun urisFromIntent(data: Intent?): List<Uri> {
        val out = ArrayList<Uri>()
        val clip = data?.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { out.add(it) }
        } else {
            data?.data?.let { out.add(it) }
        }
        return out
    }

    private fun copyUriToTemp(uri: Uri, name: String): File? = runCatching {
        val f = File(cacheDir, name)
        contentResolver.openInputStream(uri)?.use { inp -> f.outputStream().use { out -> inp.copyTo(out) } } ?: return null
        f
    }.getOrNull()

    private fun applyScanEnhance(src: Bitmap, mode: Int): Bitmap {
        if (mode == 0) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val cm = ColorMatrix()
        if (mode == 1) {
            // Crisp Document B&W High Contrast
            cm.setSaturation(0f)
            val c = 1.65f
            val t = -68f
            cm.postConcat(ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f)))
        } else {
            // Magic Color Document Enhance
            cm.setSaturation(1.15f)
            val c = 1.32f
            val t = -24f
            cm.postConcat(ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f)))
        }
        cv.drawBitmap(src, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) })
        return out
    }

    private fun buildPdfFromImages(uris: List<Uri>, mode: Int) {
        toast("Generating scanned PDF…")
        Thread {
            val out = File(outDir(), stampName("Scan"))
            val ok = runCatching {
                val doc = PdfDocument()
                uris.forEachIndexed { idx, uri ->
                    val tmp = copyUriToTemp(uri, "scan_tmp_$idx.jpg") ?: return@forEachIndexed
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(tmp.path, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
                    val raw = BitmapFactory.decodeFile(tmp.path, BitmapFactory.Options().apply { inSampleSize = sample })
                    tmp.delete()
                    if (raw == null) return@forEachIndexed
                    val proc = applyScanEnhance(raw, mode)
                    val pw = 595; val ph = 842 // A4 points
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, idx + 1).create())
                    page.canvas.drawColor(Color.WHITE)
                    val scale = minOf((pw - 24f) / proc.width, (ph - 24f) / proc.height)
                    val dw = proc.width * scale; val dh = proc.height * scale
                    page.canvas.drawBitmap(proc, null, RectF((pw - dw) / 2f, (ph - dh) / 2f, (pw + dw) / 2f, (ph + dh) / 2f), Paint(Paint.FILTER_BITMAP_FLAG))
                    doc.finishPage(page)
                    if (proc !== raw) proc.recycle()
                    raw.recycle()
                }
                FileOutputStream(out).use { doc.writeTo(it) }
                doc.close()
                true
            }.getOrDefault(false)
            runOnUiThread {
                if (ok) { toast("Saved ${out.name}"); render() }
                else toast("Could not create PDF")
            }
        }.start()
    }

    private fun mergePdfs(uris: List<Uri>) {
        if (uris.size < 2) { toast("Select at least 2 PDFs to merge"); return }
        toast("Merging ${uris.size} PDFs…")
        Thread {
            val out = File(outDir(), stampName("Merged"))
            var pageNo = 1
            val ok = runCatching {
                val doc = PdfDocument()
                uris.forEachIndexed { idx, uri ->
                    val tmp = copyUriToTemp(uri, "merge_tmp_$idx.pdf") ?: return@forEachIndexed
                    ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            for (p in 0 until renderer.pageCount) {
                                val rp = renderer.openPage(p)
                                val bmp = Bitmap.createBitmap(rp.width * 2, rp.height * 2, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                rp.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val page = doc.startPage(PdfDocument.PageInfo.Builder(rp.width, rp.height, pageNo++).create())
                                page.canvas.drawBitmap(bmp, null, RectF(0f, 0f, rp.width.toFloat(), rp.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                                doc.finishPage(page)
                                bmp.recycle()
                                rp.close()
                            }
                        }
                    }
                    tmp.delete()
                }
                FileOutputStream(out).use { doc.writeTo(it) }
                doc.close()
                true
            }.getOrDefault(false)
            runOnUiThread {
                if (ok) { toast("Merged into ${out.name}"); render() }
                else toast("Merge failed")
            }
        }.start()
    }

    private fun splitPdfRange(uri: Uri) {
        val tmp = copyUriToTemp(uri, "split_src.pdf") ?: run { toast("Could not open PDF"); return }
        val total = runCatching {
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { it.pageCount }
            }
        }.getOrDefault(0)
        if (total <= 0) { tmp.delete(); toast("Invalid PDF"); return }
        val et = EditText(this).apply { hint = "Example: 1-${minOf(3, total)} or 1,3,5"; setText("1-$total") }
        AlertDialog.Builder(this).setTitle("Extract Pages ($total total)").setView(et)
            .setPositiveButton("Extract") { _, _ ->
                val indices = parsePageSpec(et.text.toString(), total)
                if (indices.isEmpty()) { tmp.delete(); toast("Invalid page range"); return@setPositiveButton }
                Thread {
                    val out = File(outDir(), stampName("Split"))
                    val ok = renderPagesToPdf(tmp, out, indices, 1.8f, 88)
                    tmp.delete()
                    runOnUiThread { if (ok) { toast("Saved ${out.name}"); render() } else toast("Split failed") }
                }.start()
            }.setNegativeButton("Cancel") { _, _ -> tmp.delete() }.show()
    }

    private fun compressPdf(uri: Uri) {
        val tmp = copyUriToTemp(uri, "comp_src.pdf") ?: run { toast("Could not open PDF"); return }
        val opts = arrayOf("High Quality (1.4x, JPEG 75)", "Balanced (1.1x, JPEG 55)", "Max Compression (0.85x, JPEG 38)")
        AlertDialog.Builder(this).setTitle("Compress PDF").setItems(opts) { _, w ->
            val (scale, q) = when (w) { 0 -> 1.4f to 75; 2 -> 0.85f to 38; else -> 1.1f to 55 }
            val orig = tmp.length()
            toast("Compressing PDF…")
            Thread {
                val out = File(outDir(), stampName("Compressed"))
                val total = runCatching {
                    ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { it.pageCount }
                    }
                }.getOrDefault(0)
                val ok = total > 0 && renderPagesToPdf(tmp, out, (0 until total).toList(), scale, q)
                tmp.delete()
                runOnUiThread {
                    if (ok) { toast("${U.size(orig)} → ${U.size(out.length())}"); render() }
                    else toast("Compression failed")
                }
            }.start()
        }.setOnCancelListener { tmp.delete() }.show()
    }

    private fun renderPagesToPdf(src: File, out: File, pages: List<Int>, scale: Float, jpegQuality: Int): Boolean = runCatching {
        val doc = PdfDocument()
        ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                pages.forEachIndexed { i, pIdx ->
                    if (pIdx !in 0 until renderer.pageCount) return@forEachIndexed
                    val rp = renderer.openPage(pIdx)
                    val bw = (rp.width * scale).toInt().coerceAtLeast(100)
                    val bh = (rp.height * scale).toInt().coerceAtLeast(100)
                    val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    rp.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val baos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
                    bmp.recycle()
                    val reBmp = BitmapFactory.decodeByteArray(baos.toByteArray(), 0, baos.size())
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(rp.width, rp.height, i + 1).create())
                    page.canvas.drawBitmap(reBmp, null, RectF(0f, 0f, rp.width.toFloat(), rp.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                    doc.finishPage(page)
                    reBmp.recycle()
                    rp.close()
                }
            }
        }
        FileOutputStream(out).use { doc.writeTo(it) }
        doc.close()
        true
    }.getOrDefault(false)

    private class SignaturePadView(c: Context) : View(c) {
        private val path = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; strokeWidth = 7f; style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        var hasStroke = false
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { path.moveTo(ev.x, ev.y); hasStroke = true; invalidate(); return true }
                MotionEvent.ACTION_MOVE -> { path.lineTo(ev.x, ev.y); invalidate(); return true }
            }
            return super.onTouchEvent(ev)
        }
        override fun onDraw(cv: Canvas) {
            cv.drawColor(0xFFF8FAFC.toInt())
            cv.drawPath(path, paint)
        }
        fun exportBitmap(): Bitmap {
            val bmp = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawPath(path, paint)
            return bmp
        }
        fun clear() { path.reset(); hasStroke = false; invalidate() }
    }

    private fun signPdf(uri: Uri) {
        val tmp = copyUriToTemp(uri, "sign_src.pdf") ?: run { toast("Could not open PDF"); return }
        val pad = SignaturePadView(this)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(U.dp(context, 12), U.dp(context, 10), U.dp(context, 12), 0)
            addView(U.text(context, "Sign below (stamped bottom-right of last page)", 12f, Th.cur.sub))
            addView(pad, LinearLayout.LayoutParams(-1, U.dp(context, 180)).apply { topMargin = U.dp(context, 8) })
        }
        AlertDialog.Builder(this).setTitle("Draw E-Signature").setView(wrap)
            .setNeutralButton("Clear") { _, _ -> tmp.delete(); signPdf(uri) }
            .setPositiveButton("Stamp & Save") { _, _ ->
                if (!pad.hasStroke) { tmp.delete(); toast("Draw a signature first"); return@setPositiveButton }
                val sigBmp = pad.exportBitmap()
                Thread {
                    val out = File(outDir(), stampName("Signed"))
                    val ok = runCatching {
                        val doc = PdfDocument()
                        ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                            PdfRenderer(pfd).use { renderer ->
                                for (pIdx in 0 until renderer.pageCount) {
                                    val rp = renderer.openPage(pIdx)
                                    val bmp = Bitmap.createBitmap(rp.width * 2, rp.height * 2, Bitmap.Config.ARGB_8888)
                                    bmp.eraseColor(Color.WHITE)
                                    rp.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                    val page = doc.startPage(PdfDocument.PageInfo.Builder(rp.width, rp.height, pIdx + 1).create())
                                    page.canvas.drawBitmap(bmp, null, RectF(0f, 0f, rp.width.toFloat(), rp.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                                    if (pIdx == renderer.pageCount - 1) {
                                        val sw = rp.width * 0.28f
                                        val sh = sw * (sigBmp.height.toFloat() / sigBmp.width.coerceAtLeast(1))
                                        page.canvas.drawBitmap(sigBmp, null, RectF(rp.width - sw - 28f, rp.height - sh - 28f, rp.width - 28f, rp.height - 28f), Paint(Paint.ANTI_ALIAS_FLAG))
                                    }
                                    doc.finishPage(page)
                                    bmp.recycle()
                                    rp.close()
                                }
                            }
                        }
                        FileOutputStream(out).use { doc.writeTo(it) }
                        doc.close()
                        sigBmp.recycle()
                        true
                    }.getOrDefault(false)
                    tmp.delete()
                    runOnUiThread { if (ok) { toast("Signed PDF saved: ${out.name}"); render() } else toast("Signing failed") }
                }.start()
            }.setNegativeButton("Cancel") { _, _ -> tmp.delete() }.show()
    }

    private fun parsePageSpec(spec: String, maxPage: Int): List<Int> {
        val out = ArrayList<Int>()
        spec.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { part ->
            if ("-" in part) {
                val p = part.split("-").mapNotNull { it.trim().toIntOrNull() }
                if (p.size == 2) {
                    for (k in p[0].coerceAtLeast(1)..p[1].coerceAtMost(maxPage)) out.add(k - 1)
                }
            } else {
                part.toIntOrNull()?.let { if (it in 1..maxPage) out.add(it - 1) }
            }
        }
        return out.distinct().sorted()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK) return
        val uris = urisFromIntent(data)
        if (uris.isEmpty()) return
        when (req) {
            REQ_SCAN_IMAGES -> AlertDialog.Builder(this)
                .setTitle("Scan Enhancement Mode")
                .setItems(arrayOf("Original Color", "Crisp B&W Document Scan", "Magic Enhanced Color")) { _, mode ->
                    buildPdfFromImages(uris, mode)
                }.show()
            REQ_MERGE_PDFS -> mergePdfs(uris)
            REQ_SPLIT_PDF -> splitPdfRange(uris.first())
            REQ_COMPRESS_PDF -> compressPdf(uris.first())
            REQ_SIGN_PDF -> signPdf(uris.first())
        }
    }
}
