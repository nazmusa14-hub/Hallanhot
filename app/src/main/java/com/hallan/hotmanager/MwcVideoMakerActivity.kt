package com.hallan.hotmanager

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * MWCeditor — Create Videos Studio (Photos & Videos Movie Maker).
 * Supports multi-photo slideshows, multi-video merging, mixed photo+video timelines,
 * 14 transitions, 10 Ken Burns motions, 18 color looks, 6 atmosphere FX, animated
 * intro/outro cards, captions, stickers, watermark, soundtrack mixing & MP4 export.
 */
class MwcVideoMakerActivity : BaseActivity() {

    private companion object {
        const val REQ_PICK_PHOTOS = 301
        const val REQ_PICK_VIDEOS = 302
        const val REQ_PICK_AUDIO = 303
    }

    private val project = MwcVideoMakerEngine.MovieProject()
    private val nextClipId = AtomicLong(1L)
    private var selectedIdx = -1
    private var activeTab = 0 // 0=Clips, 1=Trans, 2=FX, 3=Text, 4=Audio, 5=Canvas

    private val uiHandler = Handler(Looper.getMainLooper())
    private var playing = false
    private var playheadMs = 0L
    private var lastTickNs = 0L
    private var layoutCache = MwcVideoMakerEngine.computeTimeline(project)
    private var previewPlayer: MediaPlayer? = null

    private val previewBitmaps = mutableMapOf<String, Bitmap>()
    private val previewBlurs = mutableMapOf<String, Bitmap>()
    private val loadingPaths = mutableSetOf<String>()
    private var thumbBitmaps = mutableMapOf<String, Bitmap>()

    private lateinit var previewView: MoviePreviewView
    private lateinit var playBtn: Icons.IconView
    private lateinit var timeLabel: TextView
    private lateinit var scrubber: SeekBar
    private lateinit var storyboardRow: LinearLayout
    private lateinit var tabBar: LinearLayout
    private lateinit var panelBody: FrameLayout
    private val tabButtons = mutableListOf<LinearLayout>()

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!playing) return
            val now = System.nanoTime()
            val dtMs = ((now - lastTickNs) / 1_000_000L).coerceIn(0L, 120L)
            lastTickNs = now
            val total = layoutCache.totalMs
            if (total <= 0L) {
                setPlaying(false)
                return
            }
            playheadMs += dtMs
            if (playheadMs >= total) {
                playheadMs = 0L
                syncAudioPlayer(0L, forceSeek = true)
            }
            updatePlaybackUi()
            previewView.invalidate()
            uiHandler.postDelayed(this, 33L)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = newRoot(
            "Create Videos",
            listOf(
                "plus" to { showAddMediaChooser() },
                "save" to { startExportDialog() }
            )
        )
        val t = Th.cur

        // Live Preview Stage
        val stage = FrameLayout(this).apply {
            setBackgroundColor(0xFF0A0C12.toInt())
            setPadding(U.dp(context, 10), U.dp(context, 8), U.dp(context, 10), U.dp(context, 8))
        }
        previewView = MoviePreviewView().apply {
            setOnClickListener { togglePlay() }
        }
        stage.addView(previewView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1.05f))

        // Playback Controls Strip
        val ctrl = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(t.surface)
            setPadding(U.dp(context, 12), U.dp(context, 6), U.dp(context, 12), U.dp(context, 6))
        }
        playBtn = Icons.IconView(this, "play", Color.WHITE).apply {
            background = U.ripple(context, U.round(context, t.accent, 18), 0x44FFFFFF)
            setPadding(U.dp(context, 9), U.dp(context, 9), U.dp(context, 9), U.dp(context, 9))
            setOnClickListener { togglePlay() }
        }
        ctrl.addView(playBtn, LinearLayout.LayoutParams(U.dp(this, 36), U.dp(this, 36)).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 10) })

        timeLabel = U.text(this, "00:00 / 00:00", 11.5f, t.text).apply { typeface = Fonts.face(Typeface.BOLD) }
        scrubber = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val total = layoutCache.totalMs.coerceAtLeast(1L)
                    playheadMs = (total * p) / 1000L
                    updatePlaybackUi()
                    previewView.invalidate()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    if (playing) syncAudioPlayer(playheadMs, forceSeek = true)
                }
            })
        }
        ctrl.addView(scrubber, LinearLayout.LayoutParams(0, -2, 1f))
        ctrl.addView(timeLabel, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = U.dp(this@MwcVideoMakerActivity, 8); rightMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        val exportPill = U.text(this, "EXPORT MP4", 11f, Color.WHITE).apply {
            typeface = Fonts.face(Typeface.BOLD)
            background = U.ripple(context, GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFFE53935.toInt(), 0xFF8E24AA.toInt())).apply {
                cornerRadius = U.dp(context, 10).toFloat()
            }, 0x44FFFFFF)
            setPadding(U.dp(context, 11), U.dp(context, 7), U.dp(context, 11), U.dp(context, 7))
            setOnClickListener { startExportDialog() }
        }
        ctrl.addView(exportPill)
        root.addView(ctrl)

        // Storyboard Horizontal Strip
        val storyWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(t.bg)
            setPadding(U.dp(context, 10), U.dp(context, 6), U.dp(context, 10), U.dp(context, 6))
        }
        storyboardRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        storyWrap.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(storyboardRow)
        })
        root.addView(storyWrap)

        // Tool Panel Tab Bar (6 Studio Tabs)
        tabBar = LinearLayout(this).apply {
            setBackgroundColor(t.surface)
            setPadding(U.dp(context, 6), U.dp(context, 6), U.dp(context, 6), U.dp(context, 6))
        }
        val tabs = listOf(
            "layers" to "Clips",
            "transition" to "Trans",
            "fx" to "FX",
            "text" to "Text",
            "music" to "Audio",
            "crop" to "Canvas"
        )
        tabs.forEachIndexed { idx, (ic, lbl) ->
            val btn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(U.dp(context, 4), U.dp(context, 6), U.dp(context, 4), U.dp(context, 6))
                addView(Icons.IconView(context, ic, Color.WHITE), LinearLayout.LayoutParams(U.dp(context, 17), U.dp(context, 17)))
                addView(U.text(context, lbl, 10f, Color.WHITE).apply {
                    typeface = Fonts.face(Typeface.BOLD)
                    setPadding(0, U.dp(context, 2), 0, 0)
                })
                setOnClickListener { activeTab = idx; styleTabs(); renderPanel() }
            }
            tabButtons.add(btn)
            tabBar.addView(btn, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx < tabs.lastIndex) rightMargin = U.dp(this@MwcVideoMakerActivity, 3)
            })
        }
        root.addView(tabBar)

        // Active Tool Panel
        panelBody = FrameLayout(this).apply { setBackgroundColor(t.bg) }
        root.addView(panelBody, LinearLayout.LayoutParams(-1, 0, 0.92f))

        setContentView(root)

        // Check launch extras
        intent.getStringArrayListExtra("paths")?.let { list ->
            list.forEach { p ->
                val f = File(p)
                if (f.exists() && f.isFile) {
                    val isVid = U.ext(f.name) in U.VIDEO
                    addClipInternal(f.path, isVid)
                }
            }
        }
        rebuildTimeline()
        rebuildStoryboard()
        styleTabs()
        renderPanel()

        when (intent.getStringExtra("mode")) {
            "photos" -> if (project.clips.isEmpty()) pickPhotos()
            "video" -> if (project.clips.isEmpty()) pickVideos()
            "mix" -> if (project.clips.isEmpty()) showAddMediaChooser()
        }
    }

    override fun onPause() {
        super.onPause()
        setPlaying(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        setPlaying(false)
        releaseAudioPlayer()
        previewBitmaps.values.forEach { runCatching { it.recycle() } }
        previewBlurs.values.forEach { runCatching { it.recycle() } }
        thumbBitmaps.values.forEach { runCatching { it.recycle() } }
        previewBitmaps.clear()
        previewBlurs.clear()
        thumbBitmaps.clear()
    }

    // ---------- Live Preview Surface View ----------

    private inner class MoviePreviewView : View(this) {
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0x33FFFFFF
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val vw = width.toFloat()
            val vh = height.toFloat()
            if (vw <= 10f || vh <= 10f) return

            val (ow, oh) = MwcVideoMakerEngine.resolveOutputSize(project.aspectIdx, 1)
            val scale = min(vw / ow, vh / oh)
            val fw = (ow * scale).roundToInt().coerceAtLeast(1)
            val fh = (oh * scale).roundToInt().coerceAtLeast(1)
            val left = ((vw - fw) / 2f)
            val top = ((vh - fh) / 2f)

            canvas.save()
            canvas.translate(left, top)
            canvas.clipRect(0f, 0f, fw.toFloat(), fh.toFloat())
            MwcVideoMakerEngine.renderTimelineFrame(
                canvas, fw, fh, project, layoutCache, playheadMs,
                getClipBitmap = { clip, localMs -> requestPreviewBitmap(clip, localMs) },
                getClipBlur = { clip, _ -> previewBlurs[cacheKey(clip)] }
            )
            canvas.drawRect(0f, 0f, fw.toFloat(), fh.toFloat(), framePaint)
            canvas.restore()
        }
    }

    private fun cacheKey(clip: MwcVideoMakerEngine.MovieClip): String =
        if (clip.isVideo) "${clip.id}_v_${clip.rotationDeg}" else "${clip.id}_p_${clip.rotationDeg}"

    private fun requestPreviewBitmap(clip: MwcVideoMakerEngine.MovieClip, localMs: Long): Bitmap? {
        val key = cacheKey(clip)
        previewBitmaps[key]?.let { return it }
        if (loadingPaths.contains(key)) return null
        loadingPaths.add(key)
        Thread {
            val bmp = runCatching {
                if (!clip.isVideo) {
                    MwcVideoMakerEngine.loadRotatedPhoto(clip.path, 720, clip.rotationDeg)
                } else {
                    val mmr = android.media.MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(clip.path)
                        val tUs = (clip.trimStartMs + localMs).coerceAtLeast(0L) * 1000L
                        val raw = mmr.getFrameAtTime(tUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (raw != null && clip.rotationDeg % 360 != 0) {
                            val m = android.graphics.Matrix().apply { postRotate(clip.rotationDeg.toFloat()) }
                            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
                        } else raw
                    } finally { runCatching { mmr.release() } }
                }
            }.getOrNull()
            val blur = if (bmp != null) runCatching { MwcVideoMakerEngine.makeBlurBackdrop(bmp) }.getOrNull() else null
            runOnUiThread {
                loadingPaths.remove(key)
                if (isDestroyed || isFinishing) { bmp?.recycle(); blur?.recycle(); return@runOnUiThread }
                if (bmp != null) {
                    previewBitmaps[key] = bmp
                    if (blur != null) previewBlurs[key] = blur
                    previewView.invalidate()
                }
            }
        }.start()
        return null
    }

    // ---------- Playback & Audio Preview Sync ----------

    private fun togglePlay() {
        if (layoutCache.totalMs <= 0L) {
            showAddMediaChooser()
            return
        }
        setPlaying(!playing)
    }

    private fun setPlaying(on: Boolean) {
        if (playing == on) return
        playing = on
        playBtn.iconName = if (on) "pause" else "play"
        playBtn.invalidate()
        if (on) {
            lastTickNs = System.nanoTime()
            syncAudioPlayer(playheadMs, forceSeek = true)
            uiHandler.post(tickRunnable)
        } else {
            uiHandler.removeCallbacks(tickRunnable)
            runCatching { previewPlayer?.pause() }
        }
    }

    private fun syncAudioPlayer(posMs: Long, forceSeek: Boolean) {
        val ap = project.audioPath ?: return
        if (!File(ap).exists()) return
        runCatching {
            if (previewPlayer == null) {
                previewPlayer = MediaPlayer().apply {
                    setDataSource(ap)
                    isLooping = project.audioLoop
                    prepare()
                }
            }
            val mp = previewPlayer!!
            mp.isLooping = project.audioLoop
            val v = (project.audioVolume / 100f).coerceIn(0f, 1f)
            mp.setVolume(v, v)
            val dur = mp.duration.coerceAtLeast(1)
            val target = ((project.audioStartMs + posMs) % dur).toInt().coerceIn(0, dur - 1)
            if (forceSeek || kotlin.math.abs(mp.currentPosition - target) > 450) {
                mp.seekTo(target)
            }
            if (playing && !mp.isPlaying) mp.start()
        }
    }

    private fun releaseAudioPlayer() {
        runCatching { previewPlayer?.stop() }
        runCatching { previewPlayer?.release() }
        previewPlayer = null
    }

    private fun rebuildTimeline() {
        layoutCache = MwcVideoMakerEngine.computeTimeline(project)
        if (playheadMs > layoutCache.totalMs) playheadMs = 0L
        if (selectedIdx >= project.clips.size) selectedIdx = project.clips.lastIndex
        if (selectedIdx < 0 && project.clips.isNotEmpty()) selectedIdx = 0
        updatePlaybackUi()
        previewView.invalidate()
    }

    private fun updatePlaybackUi() {
        val total = layoutCache.totalMs
        timeLabel.text = "${MwcVideoMakerEngine.formatTime(playheadMs)} / ${MwcVideoMakerEngine.formatTime(total)}"
        scrubber.progress = if (total > 0L) ((playheadMs * 1000L) / total).toInt().coerceIn(0, 1000) else 0
    }

    // ---------- Media Picking & Clip Management ----------

    private fun showAddMediaChooser() {
        val opts = arrayOf(
            "Add Photos (Multi-Select)",
            "Add Video Clips",
            "Pick From Recent Device Photos",
            "Pick From Recent Device Videos"
        )
        AlertDialog.Builder(this).setTitle("Add Media to Movie")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> pickPhotos()
                    1 -> pickVideos()
                    2 -> pickFromRecent(isVideo = false)
                    3 -> pickFromRecent(isVideo = true)
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun pickPhotos() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(i, REQ_PICK_PHOTOS)
    }

    private fun pickVideos() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("video/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(i, REQ_PICK_VIDEOS)
    }

    private fun pickAudioTrack() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("audio/*")
        startActivityForResult(i, REQ_PICK_AUDIO)
    }

    private fun pickFromRecent(isVideo: Boolean) {
        val sd = Environment.getExternalStorageDirectory().path
        val cat = if (isVideo) 3 else 1
        Thread {
            val files = Scan.get(sd, cat).filter { it.isFile }.sortedByDescending { it.lastModified() }.take(40)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (files.isEmpty()) { toast("No recent ${if (isVideo) "videos" else "photos"} found"); return@runOnUiThread }
                val checked = BooleanArray(files.size)
                AlertDialog.Builder(this)
                    .setTitle("Select ${if (isVideo) "Videos" else "Photos"}")
                    .setMultiChoiceItems(files.map { "${it.name} (${U.size(it.length())})" }.toTypedArray(), checked) { _, idx, on -> checked[idx] = on }
                    .setPositiveButton("Add Selected") { _, _ ->
                        val picked = files.filterIndexed { idx, _ -> checked[idx] }
                        if (picked.isNotEmpty()) {
                            picked.forEach { addClipInternal(it.path, isVideo) }
                            rebuildTimeline()
                            rebuildStoryboard()
                            renderPanel()
                            toast("Added ${picked.size} clip(s)")
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }.start()
    }

    private fun addClipInternal(path: String, isVideo: Boolean) {
        val srcDur = if (isVideo) MwcVideoMakerEngine.probeVideoDurationMs(path) else 0L
        val dur = if (isVideo) srcDur.coerceIn(1000L, 12_000L) else 3000L
        val clip = MwcVideoMakerEngine.MovieClip(
            id = nextClipId.getAndIncrement(),
            path = path,
            isVideo = isVideo,
            durationMs = dur,
            sourceDurationMs = srcDur,
            trimStartMs = 0L,
            trimEndMs = if (isVideo) dur else 0L
        )
        project.clips.add(clip)
        selectedIdx = project.clips.lastIndex
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { cd ->
            for (i in 0 until cd.itemCount) cd.getItemAt(i)?.uri?.let { uris.add(it) }
        } ?: data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return

        when (req) {
            REQ_PICK_PHOTOS, REQ_PICK_VIDEOS -> {
                val isVid = req == REQ_PICK_VIDEOS
                toast("Importing ${uris.size} item(s)…")
                Thread {
                    val tmpDir = File(cacheDir, "mwc_movie_in").apply { mkdirs() }
                    val imported = mutableListOf<String>()
                    uris.forEachIndexed { idx, uri ->
                        val name = queryDisplayName(uri) ?: "${if (isVid) "clip" else "photo"}_${System.currentTimeMillis()}_$idx.${if (isVid) "mp4" else "jpg"}"
                        val safe = name.replace(Regex("[^A-Za-z0-9._-]+"), "_")
                        val dest = FileOps.unique(tmpDir, safe)
                        val ok = runCatching {
                            contentResolver.openInputStream(uri)?.use { inp -> FileOutputStream(dest).use { out -> inp.copyTo(out, 64 * 1024) } }
                            dest.exists() && dest.length() > 0L
                        }.getOrDefault(false)
                        if (ok) imported.add(dest.path)
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        imported.forEach { addClipInternal(it, isVid) }
                        rebuildTimeline()
                        rebuildStoryboard()
                        renderPanel()
                        toast("Added ${imported.size} ${if (isVid) "video(s)" else "photo(s)"}")
                    }
                }.start()
            }
            REQ_PICK_AUDIO -> {
                val uri = uris.first()
                toast("Loading soundtrack…")
                Thread {
                    val tmpDir = File(cacheDir, "mwc_movie_audio").apply { mkdirs() }
                    val name = (queryDisplayName(uri) ?: "soundtrack.mp3").replace(Regex("[^A-Za-z0-9._-]+"), "_")
                    val dest = FileOps.unique(tmpDir, name)
                    val ok = runCatching {
                        contentResolver.openInputStream(uri)?.use { inp -> FileOutputStream(dest).use { out -> inp.copyTo(out, 64 * 1024) } }
                        dest.exists() && dest.length() > 0L
                    }.getOrDefault(false)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (ok) {
                            releaseAudioPlayer()
                            project.audioPath = dest.path
                            project.audioStartMs = 0L
                            toast("Soundtrack added: ${dest.name}")
                            renderPanel()
                        } else toast("Could not read audio file")
                    }
                }.start()
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull()

    // ---------- Storyboard Strip ----------

    private fun rebuildStoryboard() {
        val t = Th.cur
        storyboardRow.removeAllViews()

        fun addPill(icon: String, label: String, color: Int, fn: () -> Unit) {
            val v = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = U.ripple(context, U.round(context, color, 10), 0x44FFFFFF)
                setPadding(U.dp(context, 8), U.dp(context, 6), U.dp(context, 8), U.dp(context, 6))
                addView(Icons.IconView(context, icon, Color.WHITE), LinearLayout.LayoutParams(U.dp(context, 18), U.dp(context, 18)))
                addView(U.text(context, label, 9f, Color.WHITE).apply { typeface = Fonts.face(Typeface.BOLD) })
                setOnClickListener { fn() }
            }
            storyboardRow.addView(v, LinearLayout.LayoutParams(U.dp(this, 52), U.dp(this, 54)).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 6) })
        }

        addPill("image", "+Photo", 0xFFD84315.toInt()) { pickPhotos() }
        addPill("film", "+Video", 0xFF5E35B1.toInt()) { pickVideos() }

        if (project.clips.isEmpty()) {
            storyboardRow.addView(U.text(this, "Tap +Photo or +Video to build your movie timeline", 11.5f, t.sub).apply {
                setPadding(U.dp(context, 8), 0, U.dp(context, 8), 0)
            })
            return
        }

        project.clips.forEachIndexed { idx, clip ->
            val on = idx == selectedIdx
            val card = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    setColor(t.surface)
                    cornerRadius = U.dp(context, 10).toFloat()
                    setStroke(U.dp(context, if (on) 2 else 1), if (on) t.accent else 0x33FFFFFF)
                }
                clipToOutline = true
                setOnClickListener {
                    selectedIdx = idx
                    val span = layoutCache.spans.getOrNull(idx)
                    if (span != null) {
                        playheadMs = span.startMs + (span.overlapMs / 2L)
                        updatePlaybackUi()
                        previewView.invalidate()
                    }
                    rebuildStoryboard()
                    renderPanel()
                }
            }
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val tb = thumbBitmaps[clip.path]
            if (tb != null) iv.setImageBitmap(tb)
            else {
                Thumbs.load(clip.path, 128, { !isDestroyed }, { bmp ->
                    thumbBitmaps[clip.path] = bmp
                    iv.setImageBitmap(bmp)
                })
            }
            card.addView(iv, FrameLayout.LayoutParams(-1, -1))
            card.addView(U.text(this, if (clip.isVideo) "VID" else "#${idx + 1}", 8.5f, Color.WHITE).apply {
                typeface = Fonts.face(Typeface.BOLD)
                background = U.round(context, if (clip.isVideo) 0xCC6A1B9A.toInt() else 0xAA000000.toInt(), 4)
                setPadding(U.dp(context, 4), U.dp(context, 1), U.dp(context, 4), U.dp(context, 1))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(U.dp(this@MwcVideoMakerActivity, 3), U.dp(this@MwcVideoMakerActivity, 3), 0, 0) })

            val durS = String.format("%.1fs", MwcVideoMakerEngine.effectiveClipDuration(clip) / 1000f)
            card.addView(U.text(this, durS, 8.5f, Color.WHITE).apply {
                typeface = Fonts.face(Typeface.BOLD)
                background = U.round(context, 0xB8000000.toInt(), 4)
                setPadding(U.dp(context, 4), U.dp(context, 1), U.dp(context, 4), U.dp(context, 1))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, U.dp(this@MwcVideoMakerActivity, 3), U.dp(this@MwcVideoMakerActivity, 3)) })

            storyboardRow.addView(card, LinearLayout.LayoutParams(U.dp(this, 60), U.dp(this, 54)).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 4) })

            // Small transition dot between clips
            if (idx < project.clips.lastIndex) {
                val transIdx = if (project.clips[idx + 1].transitionInIdx >= 0) project.clips[idx + 1].transitionInIdx else project.globalTransitionIdx
                storyboardRow.addView(U.text(this, if (transIdx == 0) "·" else "⇄", 11f, if (transIdx == 0) t.sub else t.accent).apply {
                    gravity = Gravity.CENTER
                    setOnClickListener { activeTab = 1; selectedIdx = idx + 1; styleTabs(); renderPanel() }
                }, LinearLayout.LayoutParams(U.dp(this, 16), U.dp(this, 54)).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 4) })
            }
        }
    }

    // ---------- Tab Routing & Panels ----------

    private fun styleTabs() {
        val t = Th.cur
        tabButtons.forEachIndexed { idx, btn ->
            val on = idx == activeTab
            btn.background = U.round(this, if (on) t.accent else t.bg, 10)
            (btn.getChildAt(0) as Icons.IconView).tint = if (on) Color.WHITE else t.sub
            (btn.getChildAt(1) as TextView).setTextColor(if (on) Color.WHITE else t.text)
        }
    }

    private fun renderPanel() {
        panelBody.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 12), U.dp(context, 10), U.dp(context, 12), U.dp(context, 18))
        }
        when (activeTab) {
            0 -> renderClipsPanel(col)
            1 -> renderTransitionsPanel(col)
            2 -> renderFxPanel(col)
            3 -> renderTextPanel(col)
            4 -> renderAudioPanel(col)
            else -> renderCanvasPanel(col)
        }
        panelBody.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(col) }, FrameLayout.LayoutParams(-1, -1))
    }

    private fun chip(label: String, on: Boolean, fn: () -> Unit): TextView {
        val t = Th.cur
        return TextView(this).apply {
            text = label; textSize = 11.5f; typeface = Fonts.face(Typeface.BOLD)
            setTextColor(if (on) Color.WHITE else t.text)
            background = U.ripple(context, U.round(context, if (on) t.accent else t.surface, 10), 0x33FFFFFF)
            setPadding(U.dp(context, 11), U.dp(context, 8), U.dp(context, 11), U.dp(context, 8))
            setOnClickListener { fn() }
        }
    }

    private fun chipRow(items: List<Pair<String, Boolean>>, onClick: (Int) -> Unit): View {
        val row = LinearLayout(this)
        items.forEachIndexed { idx, (lbl, on) ->
            row.addView(chip(lbl, on) { onClick(idx) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 6) })
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun sliderRow(label: String, minVal: Int, maxVal: Int, cur: Int, fmt: (Int) -> String, onChange: (Int) -> Unit): View {
        val t = Th.cur
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, U.dp(context, 4), 0, U.dp(context, 4))
        }
        val hdr = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val valTv = U.text(this, fmt(cur), 11.5f, t.accent).apply { typeface = Fonts.face(Typeface.BOLD) }
        hdr.addView(U.text(this, label, 12f, t.text).apply { typeface = Fonts.face(Typeface.BOLD) }, LinearLayout.LayoutParams(0, -2, 1f))
        hdr.addView(valTv)
        box.addView(hdr)
        box.addView(SeekBar(this).apply {
            max = (maxVal - minVal).coerceAtLeast(1)
            progress = (cur - minVal).coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = minVal + p
                    valTv.text = fmt(v)
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        return box
    }

    private fun actionTile(icon: String, label: String, color: Int, fn: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = U.ripple(context, U.cardBg(context, color, 10), 0x33FFFFFF)
        setPadding(U.dp(context, 6), U.dp(context, 8), U.dp(context, 6), U.dp(context, 8))
        addView(Icons.IconView(context, icon, Color.WHITE), LinearLayout.LayoutParams(U.dp(context, 18), U.dp(context, 18)))
        addView(U.text(context, label, 10f, Color.WHITE).apply {
            typeface = Fonts.face(Typeface.BOLD)
            setPadding(0, U.dp(context, 3), 0, 0)
            maxLines = 1
        })
        setOnClickListener { fn() }
    }

    private fun renderClipsPanel(col: LinearLayout) {
        val t = Th.cur
        // One-Tap Templates Row
        col.addView(U.eyebrow(this, "ONE-TAP TEMPLATES", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        val tmplRow = LinearLayout(this)
        MwcVideoMakerEngine.TEMPLATES.forEach { tpl ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = U.ripple(context, U.cardBg(context, t.surface, 12), 0x33FFFFFF)
                setPadding(U.dp(context, 10), U.dp(context, 8), U.dp(context, 10), U.dp(context, 8))
                addView(U.text(context, "${tpl.name} · ${tpl.badge}", 11.5f, t.accent).apply { typeface = Fonts.face(Typeface.BOLD) })
                addView(U.text(this@MwcVideoMakerActivity, tpl.desc, 10f, t.sub).apply { maxLines = 2 })
                setOnClickListener {
                    project.globalTransitionIdx = tpl.transitionIdx
                    project.transitionDurationMs = tpl.transitionMs
                    project.globalMotionIdx = tpl.motionIdx
                    project.globalFilterIdx = tpl.filterIdx
                    project.atmosphereIdx = tpl.atmosphereIdx
                    project.textStyleIdx = tpl.textStyleIdx
                    project.aspectIdx = tpl.aspectIdx
                    project.clips.forEach { if (!it.isVideo) { it.durationMs = tpl.clipDurationMs; it.transitionInIdx = -1; it.filterIdx = -1; it.motionIdx = -1 } }
                    rebuildTimeline()
                    rebuildStoryboard()
                    toast("Applied '${tpl.name}' template")
                }
            }
            tmplRow.addView(card, LinearLayout.LayoutParams(U.dp(this, 148), -2).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 6) })
        }
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tmplRow) },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 10) })

        // Selected Clip Controls
        val clip = project.clips.getOrNull(selectedIdx)
        if (clip == null) {
            col.addView(U.button(this, "Add Photos or Videos") { showAddMediaChooser() })
            return
        }
        col.addView(U.eyebrow(this, "SELECTED CLIP #${selectedIdx + 1} (${if (clip.isVideo) "VIDEO" else "PHOTO"})", t.accent).apply {
            setPadding(0, 0, 0, U.dp(context, 6))
        })
        val row1 = LinearLayout(this)
        row1.addView(actionTile("prev", "Move L", 0xFF455A64.toInt()) {
            if (selectedIdx > 0) {
                val tmp = project.clips[selectedIdx - 1]; project.clips[selectedIdx - 1] = clip; project.clips[selectedIdx] = tmp
                selectedIdx--; rebuildTimeline(); rebuildStoryboard(); renderPanel()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 5) })
        row1.addView(actionTile("next", "Move R", 0xFF455A64.toInt()) {
            if (selectedIdx < project.clips.lastIndex) {
                val tmp = project.clips[selectedIdx + 1]; project.clips[selectedIdx + 1] = clip; project.clips[selectedIdx] = tmp
                selectedIdx++; rebuildTimeline(); rebuildStoryboard(); renderPanel()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 5) })
        row1.addView(actionTile("rotate", "Rotate", 0xFF00838F.toInt()) {
            clip.rotationDeg = (clip.rotationDeg + 90) % 360
            previewBitmaps.keys.filter { it.startsWith("${clip.id}_") }.toList().forEach { previewBitmaps.remove(it)?.recycle(); previewBlurs.remove(it)?.recycle() }
            previewView.invalidate(); toast("Rotated ${clip.rotationDeg}°")
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 5) })
        row1.addView(actionTile("copy", "Duplicate", 0xFF5E35B1.toInt()) {
            project.clips.add(selectedIdx + 1, clip.copy(id = nextClipId.getAndIncrement()))
            selectedIdx++; rebuildTimeline(); rebuildStoryboard(); renderPanel()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 5) })
        row1.addView(actionTile("trash", "Remove", 0xFFC62828.toInt()) {
            project.clips.removeAt(selectedIdx)
            rebuildTimeline(); rebuildStoryboard(); renderPanel()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        if (!clip.isVideo) {
            col.addView(sliderRow("Slide Duration", 10, 100, (clip.durationMs / 100L).toInt(), { String.format("%.1fs", it / 10f) }) { v ->
                clip.durationMs = v * 100L
                rebuildTimeline(); rebuildStoryboard()
            })
            col.addView(LinearLayout(this).apply {
                addView(U.button(context, "Apply Duration to All Photos") {
                    val d = clip.durationMs
                    project.clips.forEach { if (!it.isVideo) it.durationMs = d }
                    rebuildTimeline(); rebuildStoryboard()
                    toast("All photos set to ${String.format("%.1fs", d / 1000f)}")
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 6) })
                addView(U.button(context, "Shuffle Order") {
                    project.clips.shuffle(Random(System.currentTimeMillis()))
                    rebuildTimeline(); rebuildStoryboard(); renderPanel()
                    toast("Shuffled clips")
                }, LinearLayout.LayoutParams(0, -2, 1f))
            })
        } else {
            val maxSec = max(1, (clip.sourceDurationMs / 1000L).toInt())
            col.addView(sliderRow("Video Trim Start", 0, max(1, maxSec - 1), (clip.trimStartMs / 1000L).toInt(), { "${it}s" }) { v ->
                clip.trimStartMs = v * 1000L
                if (clip.trimEndMs <= clip.trimStartMs + 500L) clip.trimEndMs = min(clip.sourceDurationMs, clip.trimStartMs + 3000L)
                clip.durationMs = (clip.trimEndMs - clip.trimStartMs).coerceAtLeast(500L)
                rebuildTimeline(); rebuildStoryboard()
            })
            col.addView(sliderRow("Video Trim End", 1, max(1, maxSec), (clip.trimEndMs / 1000L).toInt(), { "${it}s" }) { v ->
                val endMs = v * 1000L
                if (endMs > clip.trimStartMs + 500L) {
                    clip.trimEndMs = endMs
                    clip.durationMs = endMs - clip.trimStartMs
                    rebuildTimeline(); rebuildStoryboard()
                }
            })
        }
    }

    private fun renderTransitionsPanel(col: LinearLayout) {
        val t = Th.cur
        val selected = project.clips.getOrNull(selectedIdx)
        col.addView(U.eyebrow(this, "TRANSITION STYLE (GLOBAL)", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        col.addView(chipRow(MwcVideoMakerEngine.TRANSITIONS.mapIndexed { i, n -> n to (project.globalTransitionIdx == i) }) { idx ->
            project.globalTransitionIdx = idx
            project.clips.forEach { it.transitionInIdx = -1 }
            rebuildTimeline(); rebuildStoryboard(); renderPanel()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        col.addView(sliderRow("Transition Speed", 2, 20, (project.transitionDurationMs / 100L).toInt(), { String.format("%.1fs", it / 10f) }) { v ->
            project.transitionDurationMs = v * 100L
            rebuildTimeline()
        })

        if (selected != null && selectedIdx > 0) {
            col.addView(U.eyebrow(this, "OVERRIDE FOR CLIP #${selectedIdx + 1}", t.accent).apply { setPadding(0, U.dp(context, 6), 0, U.dp(context, 6)) })
            col.addView(chipRow(listOf("Inherit" to (selected.transitionInIdx < 0)) + MwcVideoMakerEngine.TRANSITIONS.mapIndexed { i, n -> n to (selected.transitionInIdx == i) }) { idx ->
                selected.transitionInIdx = if (idx == 0) -1 else idx - 1
                rebuildTimeline(); rebuildStoryboard(); renderPanel()
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })
        }

        col.addView(U.button(this, "Auto-Randomize All Transitions") {
            val rng = Random(System.currentTimeMillis())
            project.clips.forEachIndexed { idx, c -> if (idx > 0) c.transitionInIdx = rng.nextInt(1, MwcVideoMakerEngine.TRANSITIONS.size) }
            rebuildTimeline(); rebuildStoryboard(); renderPanel()
            toast("Randomized transitions!")
        })
    }

    private fun renderFxPanel(col: LinearLayout) {
        val t = Th.cur
        val selected = project.clips.getOrNull(selectedIdx)
        col.addView(U.eyebrow(this, "COLOR LOOK / FILTER (18)", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        col.addView(chipRow(MwcVideoMakerEngine.FILTERS.mapIndexed { i, n -> n to (project.globalFilterIdx == i) }) { idx ->
            project.globalFilterIdx = idx
            selected?.filterIdx = -1
            previewView.invalidate(); renderPanel()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        col.addView(U.eyebrow(this, "KEN BURNS MOTION", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        col.addView(chipRow(MwcVideoMakerEngine.MOTIONS.mapIndexed { i, n -> n to (project.globalMotionIdx == i) }) { idx ->
            project.globalMotionIdx = idx
            selected?.motionIdx = -1
            previewView.invalidate(); renderPanel()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        col.addView(U.eyebrow(this, "ATMOSPHERE OVERLAY FX", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        col.addView(chipRow(MwcVideoMakerEngine.ATMOSPHERES.mapIndexed { i, n -> n to (project.atmosphereIdx == i) }) { idx ->
            project.atmosphereIdx = idx
            previewView.invalidate(); renderPanel()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        col.addView(sliderRow("Brightness", -40, 40, project.brightness, { if (it > 0) "+$it" else "$it" }) { v -> project.brightness = v; previewView.invalidate() })
        col.addView(sliderRow("Contrast", -40, 40, project.contrast, { if (it > 0) "+$it" else "$it" }) { v -> project.contrast = v; previewView.invalidate() })
        col.addView(sliderRow("Saturation", -40, 40, project.saturation, { if (it > 0) "+$it" else "$it" }) { v -> project.saturation = v; previewView.invalidate() })
    }

    private fun renderTextPanel(col: LinearLayout) {
        val t = Th.cur
        val clip = project.clips.getOrNull(selectedIdx)
        val row = LinearLayout(this)
        row.addView(U.button(this, if (project.introEnabled) "Edit Intro Card (ON)" else "Add Intro Title Card") {
            editTitleCardDialog(isIntro = true)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 6) })
        row.addView(U.button(this, if (project.outroEnabled) "Edit Outro Card (ON)" else "Add Outro Card") {
            editTitleCardDialog(isIntro = false)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        val row2 = LinearLayout(this)
        row2.addView(U.button(this, "Clip #${(selectedIdx + 1).coerceAtLeast(1)} Caption") {
            if (clip == null) return@button toast("Select a clip first")
            val et = EditText(this).apply { hint = "Caption shown on this clip"; setText(clip.caption) }
            AlertDialog.Builder(this).setTitle("Clip Caption").setView(et)
                .setPositiveButton("Save") { _, _ -> clip.caption = et.text.toString().trim(); previewView.invalidate() }
                .setNeutralButton("Clear") { _, _ -> clip.caption = ""; previewView.invalidate() }
                .setNegativeButton("Cancel", null).show()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 6) })
        row2.addView(U.button(this, if (project.watermarkText.isBlank()) "Add Watermark" else "Watermark: ${project.watermarkText.take(8)}") {
            val et = EditText(this).apply { hint = "e.g. @mychannel"; setText(project.watermarkText) }
            AlertDialog.Builder(this).setTitle("Corner Watermark").setView(et)
                .setPositiveButton("Save") { _, _ -> project.watermarkText = et.text.toString().trim(); previewView.invalidate(); renderPanel() }
                .setNeutralButton("Corner") { _, _ ->
                    AlertDialog.Builder(this).setTitle("Watermark Corner")
                        .setItems(MwcVideoMakerEngine.CORNER_LABELS) { _, w -> project.watermarkCorner = w; previewView.invalidate() }.show()
                }
                .setNegativeButton("Clear") { _, _ -> project.watermarkText = ""; previewView.invalidate(); renderPanel() }.show()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(row2, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        col.addView(U.eyebrow(this, "TEXT STYLE", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        col.addView(chipRow(MwcVideoMakerEngine.TEXT_STYLE_LABELS.mapIndexed { i, n -> n to (project.textStyleIdx == i) }) { idx ->
            project.textStyleIdx = idx; previewView.invalidate(); renderPanel()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        col.addView(U.eyebrow(this, "TEXT COLOR", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        val cRow = LinearLayout(this)
        MwcVideoMakerEngine.TEXT_COLORS.forEach { colInt ->
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colInt)
                    setStroke(U.dp(context, if (project.textColor == colInt) 3 else 1), if (project.textColor == colInt) t.accent else 0x55FFFFFF)
                }
                setOnClickListener { project.textColor = colInt; previewView.invalidate(); renderPanel() }
            }
            cRow.addView(dot, LinearLayout.LayoutParams(U.dp(this, 30), U.dp(this, 30)).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 8) })
        }
        col.addView(cRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        if (clip != null) {
            col.addView(U.eyebrow(this, "STICKER / BADGE (CLIP #${selectedIdx + 1})", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
            col.addView(chipRow(MwcVideoMakerEngine.STICKERS.map { s -> (if (s.isEmpty()) "None" else s) to (clip.sticker == s) }) { idx ->
                clip.sticker = MwcVideoMakerEngine.STICKERS[idx]; previewView.invalidate(); renderPanel()
            })
        }
    }

    private fun editTitleCardDialog(isIntro: Boolean) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 18), U.dp(context, 10), U.dp(context, 18), 0)
        }
        val titleEt = EditText(this).apply {
            hint = if (isIntro) "Opening title (e.g. Summer Trip 2026)" else "Ending title (e.g. Thanks for Watching!)"
            setText(if (isIntro) project.introTitle else project.outroTitle)
        }
        val subEt = EditText(this).apply {
            hint = "Subtitle (optional)"
            setText(if (isIntro) project.introSubtitle else project.outroSubtitle)
        }
        val enabledCb = CheckBox(this).apply {
            text = "Enable ${if (isIntro) "Intro" else "Outro"} card"
            isChecked = if (isIntro) project.introEnabled else project.outroEnabled
        }
        box.addView(enabledCb); box.addView(titleEt); box.addView(subEt)
        AlertDialog.Builder(this).setTitle(if (isIntro) "Opening Title Card" else "Ending Credits Card")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                if (isIntro) {
                    project.introEnabled = enabledCb.isChecked && titleEt.text.toString().isNotBlank()
                    project.introTitle = titleEt.text.toString().trim()
                    project.introSubtitle = subEt.text.toString().trim()
                    if (project.introEnabled) playheadMs = 0L
                } else {
                    project.outroEnabled = enabledCb.isChecked && titleEt.text.toString().isNotBlank()
                    project.outroTitle = titleEt.text.toString().trim()
                    project.outroSubtitle = subEt.text.toString().trim()
                }
                rebuildTimeline(); renderPanel()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun renderAudioPanel(col: LinearLayout) {
        val t = Th.cur
        val ap = project.audioPath
        val desc = if (ap.isNullOrBlank()) "No soundtrack added" else File(ap).name
        col.addView(U.text(this, "Soundtrack: $desc", 13f, if (ap.isNullOrBlank()) t.sub else t.accent).apply {
            typeface = Fonts.face(Typeface.BOLD)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, U.dp(context, 8))
        })
        val bRow = LinearLayout(this)
        bRow.addView(U.button(this, if (ap.isNullOrBlank()) "Pick Music Track" else "Change Music") { pickAudioTrack() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 6) })
        if (!ap.isNullOrBlank()) {
            bRow.addView(U.button(this, "Remove") {
                releaseAudioPlayer()
                project.audioPath = null
                renderPanel()
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        col.addView(bRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        col.addView(sliderRow("Music Volume", 0, 100, project.audioVolume, { "$it%" }) { v ->
            project.audioVolume = v
            val vol = v / 100f
            runCatching { previewPlayer?.setVolume(vol, vol) }
        })
        col.addView(sliderRow("Audio Start Offset", 0, 120, (project.audioStartMs / 1000L).toInt(), { "${it}s" }) { v ->
            project.audioStartMs = v * 1000L
        })
        val optsRow = LinearLayout(this)
        optsRow.addView(CheckBox(this).apply { text = "Loop to fit"; isChecked = project.audioLoop; setOnCheckedChangeListener { _, on -> project.audioLoop = on } }, LinearLayout.LayoutParams(0, -2, 1f))
        optsRow.addView(CheckBox(this).apply { text = "Fade In"; isChecked = project.audioFadeIn; setOnCheckedChangeListener { _, on -> project.audioFadeIn = on } }, LinearLayout.LayoutParams(0, -2, 1f))
        optsRow.addView(CheckBox(this).apply { text = "Fade Out"; isChecked = project.audioFadeOut; setOnCheckedChangeListener { _, on -> project.audioFadeOut = on } }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(optsRow)
    }

    private fun renderCanvasPanel(col: LinearLayout) {
        val t = Th.cur
        col.addView(U.eyebrow(this, "ASPECT RATIO", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        col.addView(chipRow(MwcVideoMakerEngine.ASPECT_LABELS.mapIndexed { i, n -> n to (project.aspectIdx == i) }) { idx ->
            project.aspectIdx = idx; previewView.invalidate(); renderPanel()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        col.addView(U.eyebrow(this, "RESOLUTION & FRAME RATE", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        col.addView(chipRow(MwcVideoMakerEngine.QUALITY_LABELS.mapIndexed { i, n -> n to (project.qualityIdx == i) }) { idx ->
            project.qualityIdx = idx; renderPanel()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 6) })
        col.addView(chipRow(MwcVideoMakerEngine.FPS_OPTIONS.map { f -> "${f} FPS" to (project.fps == f) }) { idx ->
            project.fps = MwcVideoMakerEngine.FPS_OPTIONS[idx]; renderPanel()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        col.addView(U.eyebrow(this, "BACKGROUND FIT MODE", t.sub).apply { setPadding(0, 0, 0, U.dp(context, 6)) })
        col.addView(chipRow(MwcVideoMakerEngine.BG_MODE_LABELS.mapIndexed { i, n -> n to (project.bgMode == i) }) { idx ->
            project.bgMode = idx; previewView.invalidate(); renderPanel()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.dp(this@MwcVideoMakerActivity, 8) })

        if (project.bgMode == 3) {
            val cRow = LinearLayout(this)
            MwcVideoMakerEngine.BG_COLORS.forEach { colInt ->
                val dot = View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(colInt)
                        setStroke(U.dp(context, if (project.bgColor == colInt) 3 else 1), if (project.bgColor == colInt) t.accent else 0x55FFFFFF)
                    }
                    setOnClickListener { project.bgColor = colInt; previewView.invalidate(); renderPanel() }
                }
                cRow.addView(dot, LinearLayout.LayoutParams(U.dp(this, 30), U.dp(this, 30)).apply { rightMargin = U.dp(this@MwcVideoMakerActivity, 8) })
            }
            col.addView(cRow)
        }
    }

    // ---------- Export MP4 Pipeline ----------

    private fun startExportDialog() {
        setPlaying(false)
        if (project.clips.isEmpty() && !project.introEnabled && !project.outroEnabled) {
            toast("Add at least one photo or video first")
            return
        }
        val (ow, oh) = MwcVideoMakerEngine.resolveOutputSize(project.aspectIdx, project.qualityIdx)
        val dur = MwcVideoMakerEngine.formatTime(layoutCache.totalMs)
        val audioInfo = if (project.audioPath.isNullOrBlank()) "Silent (no soundtrack)" else File(project.audioPath!!).name

        AlertDialog.Builder(this)
            .setTitle("Export Movie to MP4")
            .setMessage("Output: ${ow}×${oh} @ ${project.fps} FPS\nDuration: $dur (${project.clips.size} clip(s))\nAudio: $audioInfo\nLocation: Movies/MWeditor/")
            .setPositiveButton("Render MP4") { _, _ -> runExport() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runExport() {
        val outDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "MWeditor").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = FileOps.unique(outDir, "MWC_Movie_$stamp.mp4")

        val cancelFlag = AtomicBoolean(false)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(U.dp(context, 20), U.dp(context, 14), U.dp(context, 20), U.dp(context, 8))
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = 0 }
        val stageTv = U.text(this, "Initializing H.264 encoder…", 12.5f, Th.cur.text).apply { setPadding(0, U.dp(context, 8), 0, 0) }
        box.addView(bar); box.addView(stageTv)

        val dlg = AlertDialog.Builder(this)
            .setTitle("Creating Video…")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> cancelFlag.set(true) }
            .show()

        MwcVideoMakerEngine.exportProjectToMp4(
            this, project, outFile, cancelFlag,
            onProgress = { pct, stage ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    bar.progress = pct
                    stageTv.text = "$stage ($pct%)"
                }
            },
            onDone = { res ->
                runOnUiThread {
                    dlg.dismiss()
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val file = res.getOrNull()
                    if (file == null || !file.exists()) {
                        runCatching { outFile.delete() }
                        AlertDialog.Builder(this).setTitle("Export Failed")
                            .setMessage(res.exceptionOrNull()?.message ?: "Could not render video")
                            .setPositiveButton("OK", null).show()
                        return@runOnUiThread
                    }
                    MediaScannerConnection.scanFile(this, arrayOf(file.path), arrayOf("video/mp4"), null)
                    Scan.invalidate()
                    AlertDialog.Builder(this)
                        .setTitle("Video Ready!")
                        .setMessage("Saved to:\n${file.path}\nSize: ${U.size(file.length())}")
                        .setPositiveButton("Play") { _, _ -> Opener.open(this, file.path, listOf(file.path)) }
                        .setNeutralButton("Open in Video Editor") { _, _ ->
                            startActivity(Intent(this, VideoEditorActivity::class.java).putExtra("path", file.path))
                        }
                        .setNegativeButton("Share") { _, _ ->
                            runCatching {
                                val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
                                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share Video"))
                            }.onFailure { toast("Cannot share video") }
                        }.show()
                }
            }
        )
    }
}
