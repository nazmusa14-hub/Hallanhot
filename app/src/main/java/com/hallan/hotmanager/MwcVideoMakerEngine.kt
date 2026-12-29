package com.hallan.hotmanager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Build
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Offline Photo & Video Movie Maker Engine (MWCeditor):
 * - Combines Photos and Video clips in any order into a single H.264/AAC MP4
 * - 14 smooth transitions, 10 Ken Burns motions, 18 color looks, 6 atmosphere FX
 * - Animated intro/outro cards, per-clip captions, corner watermark, emoji stickers
 * - Custom soundtrack mixing (MP3 / M4A / AAC / WAV / OGG -> AAC inside MP4)
 * - Shared Canvas renderer powers BOTH the live preview and final MP4 export
 */
object MwcVideoMakerEngine {

    // ---------- Data Models ----------

    data class MovieClip(
        val id: Long,
        val path: String,
        val isVideo: Boolean,
        var durationMs: Long = if (isVideo) 5000L else 3000L,
        var sourceDurationMs: Long = 0L,
        var trimStartMs: Long = 0L,
        var trimEndMs: Long = 0L,
        var caption: String = "",
        var motionIdx: Int = -1,       // -1 = inherit global
        var filterIdx: Int = -1,       // -1 = inherit global
        var transitionInIdx: Int = -1, // -1 = inherit global
        var rotationDeg: Int = 0,      // 0, 90, 180, 270
        var sticker: String = ""       // optional emoji/badge text
    )

    data class MovieProject(
        val clips: MutableList<MovieClip> = mutableListOf(),
        var aspectIdx: Int = 0,         // 0=9:16, 1=16:9, 2=1:1, 3=4:5
        var qualityIdx: Int = 1,        // 0=540p, 1=720p, 2=1080p
        var fps: Int = 30,              // 24, 30, 60
        var bgMode: Int = 0,            // 0=Blur BG, 1=Cover/Fill, 2=Black Bars, 3=Color BG
        var bgColor: Int = 0xFF10131C.toInt(),
        var globalTransitionIdx: Int = 1, // Cross Fade
        var transitionDurationMs: Long = 650L,
        var globalMotionIdx: Int = 9,   // Dynamic Auto
        var globalFilterIdx: Int = 0,   // Original
        var atmosphereIdx: Int = 0,     // None
        var brightness: Int = 0,        // -50..50
        var contrast: Int = 0,          // -50..50
        var saturation: Int = 0,        // -50..50
        var introEnabled: Boolean = false,
        var introTitle: String = "",
        var introSubtitle: String = "",
        var introDurationMs: Long = 2400L,
        var outroEnabled: Boolean = false,
        var outroTitle: String = "",
        var outroSubtitle: String = "",
        var outroDurationMs: Long = 2200L,
        var textStyleIdx: Int = 0,      // 0=Modern, 1=Serif, 2=Neon, 3=Shadow Box, 4=Minimal
        var textColor: Int = Color.WHITE,
        var watermarkText: String = "",
        var watermarkCorner: Int = 3,   // 0=TL, 1=TR, 2=BL, 3=BR
        var stickerPos: Int = 1,        // 0=Top, 1=Center-Top, 2=Bottom
        var audioPath: String? = null,
        var audioStartMs: Long = 0L,
        var audioVolume: Int = 90,      // 0..100
        var audioLoop: Boolean = true,
        var audioFadeIn: Boolean = true,
        var audioFadeOut: Boolean = true
    )

    data class ClipSpan(
        val index: Int,
        val startMs: Long,
        val endMs: Long,
        val transitionInIdx: Int,
        val overlapMs: Long
    )

    data class TimelineLayout(
        val totalMs: Long,
        val introStartMs: Long,
        val introEndMs: Long,
        val outroStartMs: Long,
        val outroEndMs: Long,
        val spans: List<ClipSpan>
    )

    data class TimelineSample(
        val phase: String, // "intro", "clip", "transition", "outro", "empty"
        val primaryIdx: Int = -1,
        val primaryProgress: Float = 0f,
        val primaryLocalMs: Long = 0L,
        val secondaryIdx: Int = -1,
        val secondaryProgress: Float = 0f,
        val secondaryLocalMs: Long = 0L,
        val transitionIdx: Int = 0,
        val transitionProgress: Float = 0f,
        val phaseProgress: Float = 0f
    )

    data class TemplatePreset(
        val name: String,
        val badge: String,
        val desc: String,
        val clipDurationMs: Long,
        val transitionIdx: Int,
        val transitionMs: Long,
        val motionIdx: Int,
        val filterIdx: Int,
        val atmosphereIdx: Int,
        val textStyleIdx: Int,
        val aspectIdx: Int
    )

    // ---------- Preset Catalogs ----------

    val ASPECT_LABELS = arrayOf("9:16 Reels", "16:9 Wide", "1:1 Square", "4:5 Post")
    val QUALITY_LABELS = arrayOf("540p Fast", "720p HD", "1080p Full HD")
    val FPS_OPTIONS = intArrayOf(24, 30, 60)
    val BG_MODE_LABELS = arrayOf("Blur BG", "Cover Fill", "Black Bars", "Color BG")
    val CORNER_LABELS = arrayOf("Top Left", "Top Right", "Bottom Left", "Bottom Right")
    val TEXT_STYLE_LABELS = arrayOf("Modern Bold", "Cinema Serif", "Neon Glow", "Shadow Box", "Minimal Caps")

    val TRANSITIONS = arrayOf(
        "None", "Cross Fade", "Dissolve", "Slide Left", "Slide Right",
        "Slide Up", "Slide Down", "Zoom In", "Zoom Out", "Wipe Left",
        "Wipe Right", "Iris Circle", "Flash White", "Dip Black", "Spin Zoom"
    )

    val MOTIONS = arrayOf(
        "Static", "Zoom In", "Zoom Out", "Pan Left", "Pan Right",
        "Pan Up", "Pan Down", "Diag Zoom", "Slow Drift", "Dynamic Auto"
    )

    val FILTERS = arrayOf(
        "Original", "Vivid", "Warm Sunset", "Cool Ocean", "Teal & Orange",
        "Noir B&W", "Sepia", "Retro Film", "Pastel", "Cyber Neon",
        "Moody Dark", "Golden Hour", "Matte Fade", "High Contrast", "Emerald",
        "Rose Gold", "Arctic", "Dramatic"
    )

    val ATMOSPHERES = arrayOf(
        "None", "Soft Vignette", "Film Grain", "Light Leak", "Bokeh Glow", "Letterbox"
    )

    val STICKERS = arrayOf(
        "", "✨", "🔥", "❤️", "🎉", "⭐", "🎬", "🌴", "🎶", "💯", "📸", "🚀", "NEW", "VLOG", "HD"
    )

    val BG_COLORS = intArrayOf(
        0xFF10131C.toInt(), 0xFF000000.toInt(), 0xFF1B1F3A.toInt(),
        0xFF2B1325.toInt(), 0xFF0E2925.toInt(), 0xFF3E2723.toInt(),
        0xFFFFFFFF.toInt(), 0xFFECEFF1.toInt()
    )

    val TEXT_COLORS = intArrayOf(
        Color.WHITE, 0xFFFFEB3B.toInt(), 0xFF00E5FF.toInt(),
        0xFFFF4081.toInt(), 0xFF69F0AE.toInt(), 0xFFFFAB40.toInt(),
        0xFF111111.toInt()
    )

    val TEMPLATES = listOf(
        TemplatePreset("Reels Beat", "9:16", "Fast upbeat cuts, Vivid look, Flash/Zoom FX", 1800L, 12, 380L, 9, 1, 0, 0, 0),
        TemplatePreset("Travel Story", "16:9", "Smooth pans, Teal & Orange, soft vignette", 3600L, 1, 800L, 9, 4, 1, 1, 1),
        TemplatePreset("Photo Memories", "1:1", "Warm Sunset, gentle zoom, light leak", 3200L, 2, 750L, 1, 2, 3, 3, 2),
        TemplatePreset("Cinema Trailer", "16:9", "Dramatic mood, Dip Black, letterbox bars", 3000L, 13, 600L, 2, 17, 5, 4, 1),
        TemplatePreset("Product Promo", "4:5", "Crisp Slide Left, High Contrast, Modern bold", 2400L, 3, 450L, 7, 13, 0, 0, 3)
    )

    // ---------- Pure Unit-Testable Math & Timeline Helpers ----------

    fun clampDurationMs(ms: Long): Long = ms.coerceIn(500L, 60_000L)

    fun easeInOut(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f) * (-2f * x + 2f) * (-2f * x + 2f) / 2f
    }

    fun formatTime(ms: Long): String {
        val sec = (ms.coerceAtLeast(0L) / 1000L)
        val m = sec / 60L
        val s = sec % 60L
        return String.format("%02d:%02d", m, s)
    }

    /** Guarantees dimensions divisible by 16 for wide H.264 encoder compatibility. */
    fun resolveOutputSize(aspectIdx: Int, qualityIdx: Int): Pair<Int, Int> {
        val shortSide = when (qualityIdx.coerceIn(0, 2)) {
            0 -> 544
            2 -> 1088
            else -> 720
        }
        val (rw, rh) = when (aspectIdx.coerceIn(0, 3)) {
            0 -> 9 to 16
            1 -> 16 to 9
            2 -> 1 to 1
            else -> 4 to 5
        }
        val w: Int
        val h: Int
        if (rw <= rh) {
            w = shortSide
            h = (shortSide.toFloat() * rh / rw).roundToInt()
        } else {
            h = shortSide
            w = (shortSide.toFloat() * rw / rh).roundToInt()
        }
        val alignW = ((w + 8) / 16) * 16
        val alignH = ((h + 8) / 16) * 16
        return max(320, alignW) to max(320, alignH)
    }

    fun effectiveClipDuration(c: MovieClip): Long {
        if (c.isVideo && c.trimEndMs > c.trimStartMs) {
            return clampDurationMs(c.trimEndMs - c.trimStartMs)
        }
        return clampDurationMs(c.durationMs)
    }

    fun computeTimeline(project: MovieProject): TimelineLayout {
        val introMs = if (project.introEnabled && project.introTitle.isNotBlank()) clampDurationMs(project.introDurationMs) else 0L
        val outroMs = if (project.outroEnabled && project.outroTitle.isNotBlank()) clampDurationMs(project.outroDurationMs) else 0L
        if (project.clips.isEmpty()) {
            val tot = introMs + outroMs
            return TimelineLayout(tot, 0L, introMs, introMs, tot, emptyList())
        }
        val spans = mutableListOf<ClipSpan>()
        var cursor = introMs
        project.clips.forEachIndexed { idx, clip ->
            val dur = effectiveClipDuration(clip)
            val transIdx = if (clip.transitionInIdx >= 0) clip.transitionInIdx else project.globalTransitionIdx
            val maxOverlap = if (idx == 0 || transIdx == 0) 0L else {
                val prevDur = effectiveClipDuration(project.clips[idx - 1])
                min(project.transitionDurationMs.coerceIn(200L, 2000L), min(dur, prevDur) / 2L)
            }
            val start = (cursor - maxOverlap).coerceAtLeast(introMs)
            val end = start + dur
            spans.add(ClipSpan(idx, start, end, if (idx == 0) 0 else transIdx, maxOverlap))
            cursor = end
        }
        val total = cursor + outroMs
        return TimelineLayout(total, 0L, introMs, cursor, total, spans)
    }

    fun sampleAt(layout: TimelineLayout, timeMs: Long): TimelineSample {
        if (layout.totalMs <= 0L) return TimelineSample("empty")
        val t = timeMs.coerceIn(0L, layout.totalMs)
        if (layout.introEndMs > layout.introStartMs && t < layout.introEndMs) {
            val p = ((t - layout.introStartMs).toFloat() / max(1L, layout.introEndMs - layout.introStartMs)).coerceIn(0f, 1f)
            return TimelineSample("intro", phaseProgress = p)
        }
        if (layout.outroEndMs > layout.outroStartMs && t >= layout.outroStartMs) {
            val p = ((t - layout.outroStartMs).toFloat() / max(1L, layout.outroEndMs - layout.outroStartMs)).coerceIn(0f, 1f)
            return TimelineSample("outro", phaseProgress = p)
        }
        if (layout.spans.isEmpty()) return TimelineSample("empty")

        // Check active transition window first
        for (i in 1 until layout.spans.size) {
            val cur = layout.spans[i]
            if (cur.overlapMs > 0L && t >= cur.startMs && t < cur.startMs + cur.overlapMs) {
                val prev = layout.spans[i - 1]
                val tp = ((t - cur.startMs).toFloat() / max(1L, cur.overlapMs)).coerceIn(0f, 1f)
                val p1 = ((t - prev.startMs).toFloat() / max(1L, prev.endMs - prev.startMs)).coerceIn(0f, 1f)
                val p2 = ((t - cur.startMs).toFloat() / max(1L, cur.endMs - cur.startMs)).coerceIn(0f, 1f)
                return TimelineSample(
                    phase = "transition",
                    primaryIdx = prev.index,
                    primaryProgress = p1,
                    primaryLocalMs = (t - prev.startMs).coerceAtLeast(0L),
                    secondaryIdx = cur.index,
                    secondaryProgress = p2,
                    secondaryLocalMs = (t - cur.startMs).coerceAtLeast(0L),
                    transitionIdx = cur.transitionInIdx,
                    transitionProgress = tp
                )
            }
        }
        val active = layout.spans.lastOrNull { t >= it.startMs && t <= it.endMs } ?: layout.spans.last()
        val p = ((t - active.startMs).toFloat() / max(1L, active.endMs - active.startMs)).coerceIn(0f, 1f)
        return TimelineSample(
            phase = "clip",
            primaryIdx = active.index,
            primaryProgress = p,
            primaryLocalMs = (t - active.startMs).coerceAtLeast(0L)
        )
    }

    /** Pure geometry helper for Ken Burns motion zoom/pan on source -> destination frame. */
    fun computeKenBurnsRect(
        motionIdx: Int,
        clipIndex: Int,
        progress: Float,
        srcW: Float,
        srcH: Float,
        dstW: Float,
        dstH: Float,
        coverMode: Boolean
    ): RectF {
        val m = if (motionIdx == 9) {
            val cycle = intArrayOf(1, 3, 2, 4, 7, 5, 6, 8)
            cycle[abs(clipIndex) % cycle.size]
        } else motionIdx.coerceIn(0, 8)

        val p = easeInOut(progress)
        var zoom = 1f
        var shiftX = 0f
        var shiftY = 0f
        when (m) {
            1 -> zoom = 1f + 0.16f * p                        // Zoom In
            2 -> zoom = 1.16f - 0.16f * p                     // Zoom Out
            3 -> { zoom = 1.14f; shiftX = 0.055f - 0.11f * p } // Pan Left
            4 -> { zoom = 1.14f; shiftX = -0.055f + 0.11f * p } // Pan Right
            5 -> { zoom = 1.14f; shiftY = 0.055f - 0.11f * p } // Pan Up
            6 -> { zoom = 1.14f; shiftY = -0.055f + 0.11f * p } // Pan Down
            7 -> { zoom = 1f + 0.18f * p; shiftX = -0.04f + 0.08f * p; shiftY = -0.03f + 0.06f * p }
            8 -> { zoom = 1.06f + 0.04f * sin(p * Math.PI).toFloat(); shiftX = 0.03f * sin(p * Math.PI).toFloat() }
        }

        val scale = if (coverMode) max(dstW / max(1f, srcW), dstH / max(1f, srcH))
        else min(dstW / max(1f, srcW), dstH / max(1f, srcH))
        val drawW = srcW * scale * zoom
        val drawH = srcH * scale * zoom
        val cx = dstW * 0.5f + shiftX * dstW
        val cy = dstH * 0.5f + shiftY * dstH
        return RectF(cx - drawW * 0.5f, cy - drawH * 0.5f, cx + drawW * 0.5f, cy + drawH * 0.5f)
    }

    // ---------- Color Filter Matrices ----------

    fun buildColorMatrix(filterIdx: Int, brightness: Int, contrast: Int, saturation: Int): ColorMatrix {
        val cm = ColorMatrix()
        when (filterIdx.coerceIn(0, FILTERS.lastIndex)) {
            1 -> { cm.setSaturation(1.38f); cm.postConcat(contrastMat(1.08f, 4f)) } // Vivid
            2 -> { cm.setSaturation(1.22f); cm.postConcat(rgbScale(1.12f, 1.02f, 0.86f, 8f, 2f, -6f)) } // Warm Sunset
            3 -> { cm.setSaturation(1.1f); cm.postConcat(rgbScale(0.90f, 1.02f, 1.16f, -6f, 2f, 10f)) } // Cool Ocean
            4 -> { cm.setSaturation(1.25f); cm.postConcat(rgbScale(1.08f, 0.99f, 1.08f, 10f, -2f, -4f)); cm.postConcat(contrastMat(1.12f, -6f)) } // Teal & Orange
            5 -> { cm.setSaturation(0f); cm.postConcat(contrastMat(1.26f, -12f)) } // Noir B&W
            6 -> cm.set(floatArrayOf(
                0.393f, 0.769f, 0.189f, 0f, 0f,
                0.349f, 0.686f, 0.168f, 0f, 0f,
                0.272f, 0.534f, 0.131f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )) // Sepia
            7 -> { cm.setSaturation(0.78f); cm.postConcat(rgbScale(1.08f, 1.03f, 0.90f, 10f, 8f, 14f)); cm.postConcat(contrastMat(0.92f, 10f)) } // Retro Film
            8 -> { cm.setSaturation(0.86f); cm.postConcat(rgbScale(1.06f, 1.03f, 1.06f, 16f, 14f, 18f)) } // Pastel
            9 -> { cm.setSaturation(1.48f); cm.postConcat(rgbScale(1.10f, 0.92f, 1.24f, 6f, -8f, 14f)); cm.postConcat(contrastMat(1.16f, -8f)) } // Cyber Neon
            10 -> { cm.setSaturation(0.72f); cm.postConcat(contrastMat(1.18f, -22f)) } // Moody Dark
            11 -> { cm.setSaturation(1.28f); cm.postConcat(rgbScale(1.16f, 1.06f, 0.80f, 12f, 6f, -8f)) } // Golden Hour
            12 -> { cm.setSaturation(0.82f); cm.postConcat(contrastMat(0.84f, 24f)) } // Matte Fade
            13 -> { cm.setSaturation(1.15f); cm.postConcat(contrastMat(1.32f, -14f)) } // High Contrast
            14 -> { cm.setSaturation(1.22f); cm.postConcat(rgbScale(0.92f, 1.12f, 0.96f, -4f, 8f, -2f)) } // Emerald
            15 -> { cm.setSaturation(1.12f); cm.postConcat(rgbScale(1.12f, 0.96f, 1.04f, 10f, -2f, 6f)) } // Rose Gold
            16 -> { cm.setSaturation(0.88f); cm.postConcat(rgbScale(0.88f, 1.02f, 1.18f, -2f, 4f, 14f)) } // Arctic
            17 -> { cm.setSaturation(0.90f); cm.postConcat(contrastMat(1.42f, -20f)) } // Dramatic
        }
        if (saturation != 0) {
            val s = ColorMatrix().apply { setSaturation((1f + saturation / 50f).coerceIn(0f, 2.2f)) }
            cm.postConcat(s)
        }
        if (contrast != 0 || brightness != 0) {
            val c = (1f + contrast / 100f).coerceIn(0.45f, 1.75f)
            val b = brightness * 1.8f
            cm.postConcat(contrastMat(c, b))
        }
        return cm
    }

    private fun contrastMat(c: Float, offset: Float): ColorMatrix {
        val shift = (-0.5f * c + 0.5f) * 255f + offset
        return ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, shift,
            0f, c, 0f, 0f, shift,
            0f, 0f, c, 0f, shift,
            0f, 0f, 0f, 1f, 0f
        ))
    }

    private fun rgbScale(r: Float, g: Float, b: Float, ro: Float, go: Float, bo: Float) =
        ColorMatrix(floatArrayOf(
            r, 0f, 0f, 0f, ro,
            0f, g, 0f, 0f, go,
            0f, 0f, b, 0f, bo,
            0f, 0f, 0f, 1f, 0f
        ))

    // ---------- Bitmap Loading Helpers ----------

    fun loadRotatedPhoto(path: String, maxSide: Int, extraRotationDeg: Int = 0): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (max(bounds.outWidth / sample, bounds.outHeight / sample) > maxSide * 1.5f) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            var bmp = BitmapFactory.decodeFile(path, opts) ?: return@runCatching null
            val exifDeg = runCatching {
                when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }.getOrDefault(0)
            val totalDeg = (exifDeg + extraRotationDeg) % 360
            if (totalDeg != 0) {
                val m = Matrix().apply { postRotate(totalDeg.toFloat()) }
                val rot = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (rot !== bmp) bmp.recycle()
                bmp = rot
            }
            if (max(bmp.width, bmp.height) > maxSide) {
                val sc = maxSide.toFloat() / max(bmp.width, bmp.height)
                val scaled = Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * sc).roundToInt()), max(1, (bmp.height * sc).roundToInt()), true)
                if (scaled !== bmp) bmp.recycle()
                bmp = scaled
            }
            bmp
        }.getOrNull()
    }

    fun probeVideoDurationMs(path: String): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(path)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(500L) ?: 5000L
        } catch (_: Throwable) {
            5000L
        } finally {
            runCatching { mmr.release() }
        }
    }

    fun makeBlurBackdrop(src: Bitmap): Bitmap {
        val w = 24
        val h = max(16, (24f * src.height / max(1, src.width)).roundToInt())
        val tiny = Bitmap.createScaledBitmap(src, w, h, true)
        return Bitmap.createScaledBitmap(tiny, 96, max(64, (96f * src.height / max(1, src.width)).roundToInt()), true).also {
            if (tiny !== it) tiny.recycle()
        }
    }

    // ---------- Shared Frame Renderer (Live Preview + MP4 Export) ----------

    fun renderTimelineFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        project: MovieProject,
        layout: TimelineLayout,
        timeMs: Long,
        getClipBitmap: (clip: MovieClip, localMs: Long) -> Bitmap?,
        getClipBlur: (clip: MovieClip, bmp: Bitmap) -> Bitmap?
    ) {
        val w = width.toFloat()
        val h = height.toFloat()
        val sample = sampleAt(layout, timeMs)
        canvas.drawColor(project.bgColor)

        when (sample.phase) {
            "empty" -> {
                drawTitleCard(canvas, w, h, "MWCeditor Movie Maker", "Add photos or videos below", 0.5f, project.textStyleIdx, project.textColor)
                return
            }
            "intro" -> {
                drawTitleCard(canvas, w, h, project.introTitle, project.introSubtitle, sample.phaseProgress, project.textStyleIdx, project.textColor)
            }
            "outro" -> {
                drawTitleCard(canvas, w, h, project.outroTitle, project.outroSubtitle, sample.phaseProgress, project.textStyleIdx, project.textColor)
            }
            "clip" -> {
                val clip = project.clips.getOrNull(sample.primaryIdx) ?: return
                val bmp = getClipBitmap(clip, sample.primaryLocalMs) ?: return
                drawClipFrame(canvas, w, h, project, clip, sample.primaryIdx, bmp, getClipBlur(clip, bmp), sample.primaryProgress)
                drawClipCaptionAndSticker(canvas, w, h, project, clip, sample.primaryProgress)
            }
            "transition" -> {
                val c1 = project.clips.getOrNull(sample.primaryIdx) ?: return
                val c2 = project.clips.getOrNull(sample.secondaryIdx) ?: return
                val b1 = getClipBitmap(c1, sample.primaryLocalMs)
                val b2 = getClipBitmap(c2, sample.secondaryLocalMs)
                val tp = easeInOut(sample.transitionProgress)
                drawTransitionPair(
                    canvas, width, height, project, c1, sample.primaryIdx, b1,
                    c2, sample.secondaryIdx, b2, sample.primaryProgress, sample.secondaryProgress,
                    sample.transitionIdx, tp, getClipBlur
                )
                if (tp < 0.5f) drawClipCaptionAndSticker(canvas, w, h, project, c1, sample.primaryProgress)
                else drawClipCaptionAndSticker(canvas, w, h, project, c2, sample.secondaryProgress)
            }
        }

        drawAtmosphere(canvas, w, h, project.atmosphereIdx, timeMs)
        if (project.watermarkText.isNotBlank() && sample.phase != "intro" && sample.phase != "outro") {
            drawWatermark(canvas, w, h, project.watermarkText, project.watermarkCorner)
        }
    }

    private fun drawClipFrame(
        canvas: Canvas,
        w: Float,
        h: Float,
        project: MovieProject,
        clip: MovieClip,
        clipIdx: Int,
        bmp: Bitmap,
        blurBmp: Bitmap?,
        progress: Float,
        alpha: Int = 255
    ) {
        val filterIdx = if (clip.filterIdx >= 0) clip.filterIdx else project.globalFilterIdx
        val motionIdx = if (clip.motionIdx >= 0) clip.motionIdx else project.globalMotionIdx
        val cm = buildColorMatrix(filterIdx, project.brightness, project.contrast, project.saturation)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.alpha = alpha
            colorFilter = ColorMatrixColorFilter(cm)
        }

        when (project.bgMode) {
            0 -> { // Blurred Backdrop + fit foreground with Ken Burns
                val bg = blurBmp ?: bmp
                val bgScale = max(w / max(1, bg.width), h / max(1, bg.height))
                val bw = bg.width * bgScale
                val bh = bg.height * bgScale
                val bgPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    this.alpha = alpha
                    colorFilter = ColorMatrixColorFilter(cm)
                }
                canvas.drawBitmap(bg, null, RectF((w - bw) / 2f, (h - bh) / 2f, (w + bw) / 2f, (h + bh) / 2f), bgPaint)
                canvas.drawColor((0x55000000L.toInt() and 0x00FFFFFF) or (((alpha * 0x55) / 255) shl 24))
                val dst = computeKenBurnsRect(motionIdx, clipIdx, progress, bmp.width.toFloat(), bmp.height.toFloat(), w, h, coverMode = false)
                canvas.drawBitmap(bmp, null, dst, paint)
            }
            1 -> { // Cover / Fill
                val dst = computeKenBurnsRect(motionIdx, clipIdx, progress, bmp.width.toFloat(), bmp.height.toFloat(), w, h, coverMode = true)
                canvas.drawBitmap(bmp, null, dst, paint)
            }
            2 -> { // Black Bars
                canvas.drawColor(Color.argb(alpha, 0, 0, 0))
                val dst = computeKenBurnsRect(motionIdx, clipIdx, progress, bmp.width.toFloat(), bmp.height.toFloat(), w, h, coverMode = false)
                canvas.drawBitmap(bmp, null, dst, paint)
            }
            else -> { // Custom Color BG
                canvas.drawColor(Color.argb(alpha, Color.red(project.bgColor), Color.green(project.bgColor), Color.blue(project.bgColor)))
                val dst = computeKenBurnsRect(motionIdx, clipIdx, progress, bmp.width.toFloat(), bmp.height.toFloat(), w, h, coverMode = false)
                canvas.drawBitmap(bmp, null, dst, paint)
            }
        }
    }

    private fun drawTransitionPair(
        canvas: Canvas,
        width: Int,
        height: Int,
        project: MovieProject,
        c1: MovieClip,
        idx1: Int,
        b1: Bitmap?,
        c2: MovieClip,
        idx2: Int,
        b2: Bitmap?,
        p1: Float,
        p2: Float,
        transIdx: Int,
        tp: Float,
        getClipBlur: (MovieClip, Bitmap) -> Bitmap?
    ) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (b1 == null && b2 == null) return
        if (b1 == null) { drawClipFrame(canvas, w, h, project, c2, idx2, b2!!, getClipBlur(c2, b2), p2); return }
        if (b2 == null) { drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1); return }

        when (transIdx) {
            0 -> drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2)
            1, 2 -> { // Cross Fade / Dissolve
                drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1, 255)
                drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2, (tp * 255f).toInt().coerceIn(0, 255))
            }
            3 -> { // Slide Left
                canvas.save(); canvas.translate(-w * tp, 0f); drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1); canvas.restore()
                canvas.save(); canvas.translate(w * (1f - tp), 0f); drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2); canvas.restore()
            }
            4 -> { // Slide Right
                canvas.save(); canvas.translate(w * tp, 0f); drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1); canvas.restore()
                canvas.save(); canvas.translate(-w * (1f - tp), 0f); drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2); canvas.restore()
            }
            5 -> { // Slide Up
                canvas.save(); canvas.translate(0f, -h * tp); drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1); canvas.restore()
                canvas.save(); canvas.translate(0f, h * (1f - tp)); drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2); canvas.restore()
            }
            6 -> { // Slide Down
                canvas.save(); canvas.translate(0f, h * tp); drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1); canvas.restore()
                canvas.save(); canvas.translate(0f, -h * (1f - tp)); drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2); canvas.restore()
            }
            7 -> { // Zoom In
                canvas.save()
                val s1 = 1f + 0.45f * tp
                canvas.scale(s1, s1, w / 2f, h / 2f)
                drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1, ((1f - tp) * 255f).toInt())
                canvas.restore()
                canvas.save()
                val s2 = 0.72f + 0.28f * tp
                canvas.scale(s2, s2, w / 2f, h / 2f)
                drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2, (tp * 255f).toInt())
                canvas.restore()
            }
            8 -> { // Zoom Out
                canvas.save()
                val s1 = 1f - 0.30f * tp
                canvas.scale(s1, s1, w / 2f, h / 2f)
                drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1, ((1f - tp) * 255f).toInt())
                canvas.restore()
                canvas.save()
                val s2 = 1.35f - 0.35f * tp
                canvas.scale(s2, s2, w / 2f, h / 2f)
                drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2, (tp * 255f).toInt())
                canvas.restore()
            }
            9 -> { // Wipe Left
                drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1)
                canvas.save(); canvas.clipRect(w * (1f - tp), 0f, w, h)
                drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2)
                canvas.restore()
            }
            10 -> { // Wipe Right
                drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1)
                canvas.save(); canvas.clipRect(0f, 0f, w * tp, h)
                drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2)
                canvas.restore()
            }
            11 -> { // Iris Circle
                drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1)
                val maxR = kotlin.math.hypot(w / 2f, h / 2f)
                val path = Path().apply { addCircle(w / 2f, h / 2f, maxR * tp, Path.Direction.CW) }
                canvas.save(); canvas.clipPath(path)
                drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2)
                canvas.restore()
            }
            12 -> { // Flash White
                if (tp < 0.5f) {
                    drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1)
                    canvas.drawColor(Color.argb((tp * 2f * 255f).toInt().coerceIn(0, 255), 255, 255, 255))
                } else {
                    drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2)
                    canvas.drawColor(Color.argb(((1f - tp) * 2f * 255f).toInt().coerceIn(0, 255), 255, 255, 255))
                }
            }
            13 -> { // Dip Black
                if (tp < 0.5f) {
                    drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1)
                    canvas.drawColor(Color.argb((tp * 2f * 255f).toInt().coerceIn(0, 255), 0, 0, 0))
                } else {
                    drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2)
                    canvas.drawColor(Color.argb(((1f - tp) * 2f * 255f).toInt().coerceIn(0, 255), 0, 0, 0))
                }
            }
            else -> { // Spin Zoom
                canvas.save()
                val s1 = 1f + 0.3f * tp
                canvas.rotate(18f * tp, w / 2f, h / 2f)
                canvas.scale(s1, s1, w / 2f, h / 2f)
                drawClipFrame(canvas, w, h, project, c1, idx1, b1, getClipBlur(c1, b1), p1, ((1f - tp) * 255f).toInt())
                canvas.restore()
                canvas.save()
                val s2 = 0.78f + 0.22f * tp
                canvas.rotate(-18f * (1f - tp), w / 2f, h / 2f)
                canvas.scale(s2, s2, w / 2f, h / 2f)
                drawClipFrame(canvas, w, h, project, c2, idx2, b2, getClipBlur(c2, b2), p2, (tp * 255f).toInt())
                canvas.restore()
            }
        }
    }

    private fun drawTitleCard(
        canvas: Canvas,
        w: Float,
        h: Float,
        title: String,
        subtitle: String,
        progress: Float,
        styleIdx: Int,
        textColor: Int
    ) {
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(0xFF14182B.toInt(), 0xFF2B133D.toInt(), 0xFF0D2537.toInt()),
                null, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        val fadeIn = (progress / 0.25f).coerceIn(0f, 1f)
        val fadeOut = ((1f - progress) / 0.22f).coerceIn(0f, 1f)
        val alpha = (min(fadeIn, fadeOut) * 255f).toInt().coerceIn(0, 255)
        val rise = (1f - easeInOut(fadeIn)) * h * 0.04f

        val tp = buildTextPaint(styleIdx, textColor, max(24f, min(w, h) * 0.078f), alpha)
        val titleText = if (styleIdx == 4) title.uppercase() else title
        canvas.drawText(titleText, w / 2f, h * 0.48f + rise, tp)
        if (subtitle.isNotBlank()) {
            val sp = buildTextPaint(styleIdx, Color.argb((alpha * 0.85f).toInt(), Color.red(textColor), Color.green(textColor), Color.blue(textColor)), max(16f, min(w, h) * 0.04f), (alpha * 0.85f).toInt())
            sp.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            canvas.drawText(subtitle, w / 2f, h * 0.56f + rise, sp)
        }
    }

    private fun buildTextPaint(styleIdx: Int, color: Int, size: Float, alpha: Int = 255): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = size
        this.color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
        typeface = when (styleIdx) {
            1 -> Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
            4 -> Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            else -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        when (styleIdx) {
            2 -> setShadowLayer(size * 0.35f, 0f, 0f, Color.argb(alpha, 0, 229, 255)) // Neon Glow
            else -> setShadowLayer(size * 0.14f, 0f, size * 0.05f, Color.argb((alpha * 0.78f).toInt(), 0, 0, 0))
        }
    }

    private fun drawClipCaptionAndSticker(canvas: Canvas, w: Float, h: Float, project: MovieProject, clip: MovieClip, progress: Float) {
        val fadeIn = (progress / 0.15f).coerceIn(0f, 1f)
        val fadeOut = ((1f - progress) / 0.15f).coerceIn(0f, 1f)
        val alpha = (min(fadeIn, fadeOut) * 255f).toInt().coerceIn(0, 255)
        if (clip.caption.isNotBlank()) {
            val size = max(18f, min(w, h) * 0.05f)
            val txt = if (project.textStyleIdx == 4) clip.caption.uppercase() else clip.caption
            val tp = buildTextPaint(project.textStyleIdx, project.textColor, size, alpha)
            val y = h * 0.86f
            if (project.textStyleIdx == 3) {
                val tw = tp.measureText(txt)
                val pad = size * 0.45f
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((alpha * 0.65f).toInt(), 0, 0, 0) }
                canvas.drawRoundRect(RectF(w / 2f - tw / 2f - pad, y - size, w / 2f + tw / 2f + pad, y + pad * 0.7f), size * 0.25f, size * 0.25f, bg)
            }
            canvas.drawText(txt, w / 2f, y, tp)
        }
        if (clip.sticker.isNotBlank()) {
            val size = max(28f, min(w, h) * 0.095f)
            val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = size
                color = Color.argb(alpha, 255, 255, 255)
                setShadowLayer(8f, 0f, 3f, Color.argb((alpha * 0.6f).toInt(), 0, 0, 0))
            }
            val sy = when (project.stickerPos) {
                0 -> h * 0.16f
                2 -> h * 0.74f
                else -> h * 0.24f
            }
            canvas.drawText(clip.sticker, w * 0.82f, sy, sp)
        }
    }

    private fun drawAtmosphere(canvas: Canvas, w: Float, h: Float, atmosphereIdx: Int, timeMs: Long) {
        when (atmosphereIdx) {
            1 -> { // Soft Vignette
                val p = Paint().apply {
                    shader = RadialGradient(
                        w / 2f, h / 2f, max(w, h) * 0.68f,
                        intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, 0xA8000000.toInt()),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, w, h, p)
            }
            2 -> { // Film Grain
                val rng = Random((timeMs / 65L).toInt())
                val p = Paint().apply { strokeWidth = 2f }
                repeat(90) {
                    val alpha = rng.nextInt(12, 34)
                    p.color = if (rng.nextBoolean()) Color.argb(alpha, 255, 255, 255) else Color.argb(alpha, 0, 0, 0)
                    canvas.drawPoint(rng.nextFloat() * w, rng.nextFloat() * h, p)
                }
            }
            3 -> { // Warm Light Leak
                val sway = 0.5f + 0.35f * sin(timeMs / 1300.0).toFloat()
                val p = Paint().apply {
                    shader = RadialGradient(
                        w * (0.15f + 0.12f * sway), h * 0.22f, max(w, h) * 0.55f,
                        intArrayOf(0x55FF8A00, 0x22FF4081, Color.TRANSPARENT),
                        floatArrayOf(0f, 0.45f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, w, h, p)
            }
            4 -> { // Bokeh Glow Particles
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                val sec = timeMs / 1000f
                for (i in 0 until 14) {
                    val bx = ((i * 97f + sec * (18f + (i % 4) * 7f)) % w)
                    val by = ((i * 151f + sec * (24f + (i % 3) * 9f)) % h)
                    val br = max(4f, min(w, h) * (0.008f + (i % 4) * 0.007f))
                    p.color = Color.argb(55 + (i % 3) * 28, 255, 248, 220)
                    canvas.drawCircle(bx, by, br, p)
                }
            }
            5 -> { // Cinema Letterbox Bars
                val barH = h * 0.11f
                val p = Paint().apply { color = Color.BLACK }
                canvas.drawRect(0f, 0f, w, barH, p)
                canvas.drawRect(0f, h - barH, w, h, p)
            }
        }
    }

    private fun drawWatermark(canvas: Canvas, w: Float, h: Float, text: String, corner: Int) {
        val size = max(14f, min(w, h) * 0.032f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            textSize = size
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(4f, 1f, 1f, 0xAA000000.toInt())
        }
        val padX = w * 0.04f
        val padY = h * 0.055f
        val tw = p.measureText(text)
        val x = if (corner == 1 || corner == 3) w - padX - tw else padX
        val y = if (corner == 0 || corner == 1) padY + size * 0.8f else h - padY
        canvas.drawText(text, x, y, p)
    }

    // ---------- MP4 Export Pipeline (MediaCodec H.264 + AAC Audio Muxing) ----------

    fun exportProjectToMp4(
        ctx: Context,
        project: MovieProject,
        outFile: File,
        cancelFlag: AtomicBoolean,
        onProgress: (percent: Int, stage: String) -> Unit,
        onDone: (Result<File>) -> Unit
    ) {
        Thread {
            val result = runCatching {
                val layout = computeTimeline(project)
                if (layout.totalMs < 500L) error("Add at least one photo or video clip first")

                val (width, height) = resolveOutputSize(project.aspectIdx, project.qualityIdx)
                val fps = project.fps.coerceIn(24, 60)
                val totalFrames = max(1, ((layout.totalMs * fps) / 1000L).toInt())
                val bitRate = when (project.qualityIdx) {
                    0 -> 3_500_000
                    2 -> 10_000_000
                    else -> 6_000_000
                }

                // Preload photos & blur backdrops cleanly for smooth rendering
                onProgress(2, "Preparing media…")
                val photoCache = mutableMapOf<Long, Bitmap>()
                val blurCache = mutableMapOf<Long, Bitmap>()
                val mmrMap = mutableMapOf<Long, MediaMetadataRetriever>()

                try {
                    val maxSide = max(width, height)
                    for (c in project.clips) {
                        if (cancelFlag.get()) error("Export cancelled")
                        if (!c.isVideo) {
                            loadRotatedPhoto(c.path, maxSide, c.rotationDeg)?.let { bmp ->
                                photoCache[c.id] = bmp
                                if (project.bgMode == 0) blurCache[c.id] = makeBlurBackdrop(bmp)
                            }
                        } else {
                            runCatching {
                                val mmr = MediaMetadataRetriever().apply { setDataSource(c.path) }
                                mmrMap[c.id] = mmr
                            }
                        }
                    }

                    // If no soundtrack provided, mux directly into outFile; else render silent video temp first then mux audio.
                    val hasAudio = !project.audioPath.isNullOrBlank() && File(project.audioPath!!).exists()
                    val videoOnlyFile = if (hasAudio) File(ctx.cacheDir, "mwc_vid_${System.currentTimeMillis()}.mp4") else outFile

                    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    }
                    val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    val inputSurface = encoder.createInputSurface()
                    encoder.start()

                    val muxer = MediaMuxer(videoOnlyFile.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    var videoTrack = -1
                    var muxerStarted = false
                    val bufferInfo = MediaCodec.BufferInfo()
                    val frameDurationUs = 1_000_000L / fps
                    var encodedFrameIndex = 0L

                    fun drainEncoder(endOfStream: Boolean) {
                        if (endOfStream) encoder.signalEndOfInputStream()
                        var tries = 0
                        while (true) {
                            val idx = encoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                            when {
                                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                    if (!endOfStream) break
                                    if (++tries > 80) break
                                }
                                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    if (!muxerStarted) {
                                        videoTrack = muxer.addTrack(encoder.outputFormat)
                                        muxer.start()
                                        muxerStarted = true
                                    }
                                }
                                idx >= 0 -> {
                                    val encoded = encoder.getOutputBuffer(idx)
                                    if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
                                        encoded.position(bufferInfo.offset)
                                        encoded.limit(bufferInfo.offset + bufferInfo.size)
                                        val writeInfo = MediaCodec.BufferInfo().apply {
                                            set(bufferInfo.offset, bufferInfo.size, encodedFrameIndex * frameDurationUs, bufferInfo.flags)
                                        }
                                        encodedFrameIndex++
                                        muxer.writeSampleData(videoTrack, encoded, writeInfo)
                                    }
                                    encoder.releaseOutputBuffer(idx, false)
                                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                                }
                            }
                        }
                    }

                    // Video frame cache keyed by quantized 50ms bucket to keep export snappy
                    val videoFrameCache = mutableMapOf<Long, Bitmap>()
                    val videoFrameBucket = mutableMapOf<Long, Long>()

                    try {
                        for (f in 0 until totalFrames) {
                            if (cancelFlag.get()) error("Export cancelled")
                            val timeMs = (f.toLong() * 1000L) / fps
                            val canvas = inputSurface.lockCanvas(null)
                            try {
                                renderTimelineFrame(
                                    canvas, width, height, project, layout, timeMs,
                                    getClipBitmap = { clip, localMs ->
                                        if (!clip.isVideo) photoCache[clip.id]
                                        else {
                                            val absMs = (clip.trimStartMs + localMs).coerceAtLeast(0L)
                                            val bucket = absMs / 66L
                                            if (videoFrameBucket[clip.id] == bucket && videoFrameCache[clip.id] != null) {
                                                videoFrameCache[clip.id]
                                            } else {
                                                val mmr = mmrMap[clip.id]
                                                val raw = runCatching {
                                                    if (Build.VERSION.SDK_INT >= 27) {
                                                        mmr?.getScaledFrameAtTime(absMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST, width, height)
                                                    } else {
                                                        mmr?.getFrameAtTime(absMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                                                    }
                                                }.getOrNull()
                                                if (raw != null) {
                                                    val finalBmp = if (clip.rotationDeg % 360 != 0) {
                                                        val m = Matrix().apply { postRotate(clip.rotationDeg.toFloat()) }
                                                        Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
                                                    } else raw
                                                    videoFrameCache.put(clip.id, finalBmp)?.let { if (it !== finalBmp) it.recycle() }
                                                    videoFrameBucket[clip.id] = bucket
                                                    if (project.bgMode == 0) blurCache.put(clip.id, makeBlurBackdrop(finalBmp))?.recycle()
                                                    finalBmp
                                                } else videoFrameCache[clip.id]
                                            }
                                        }
                                    },
                                    getClipBlur = { clip, bmp ->
                                        blurCache[clip.id] ?: if (project.bgMode == 0) makeBlurBackdrop(bmp).also { blurCache[clip.id] = it } else null
                                    }
                                )
                            } finally {
                                inputSurface.unlockCanvasAndPost(canvas)
                            }
                            drainEncoder(false)
                            if (f % 3 == 0 || f == totalFrames - 1) {
                                val pct = if (hasAudio) ((f + 1) * 78 / totalFrames) else ((f + 1) * 98 / totalFrames)
                                onProgress(pct.coerceIn(2, 98), "Rendering frame ${f + 1} / $totalFrames…")
                            }
                        }
                        drainEncoder(true)
                    } finally {
                        runCatching { encoder.stop() }
                        runCatching { encoder.release() }
                        runCatching { inputSurface.release() }
                        if (muxerStarted) runCatching { muxer.stop() }
                        runCatching { muxer.release() }
                        videoFrameCache.values.forEach { runCatching { it.recycle() } }
                    }

                    if (hasAudio) {
                        if (cancelFlag.get()) error("Export cancelled")
                        onProgress(82, "Mixing soundtrack audio…")
                        val audioFile = File(project.audioPath!!)
                        val muxed = runCatching {
                            muxAudioWithVideo(videoOnlyFile, audioFile, outFile, layout.totalMs, project)
                        }
                        if (muxed.isFailure) {
                            // Fallback cleanly to video-only if audio format is unsupported
                            videoOnlyFile.copyTo(outFile, overwrite = true)
                        }
                        runCatching { videoOnlyFile.delete() }
                    }
                    onProgress(100, "Finalized MP4!")
                    outFile
                } finally {
                    photoCache.values.forEach { runCatching { it.recycle() } }
                    blurCache.values.forEach { runCatching { it.recycle() } }
                    mmrMap.values.forEach { runCatching { it.release() } }
                }
            }
            onDone(result)
        }.start()
    }

    /**
     * Decodes any Android-supported audio file (MP3, M4A, AAC, WAV, OGG), applies volume/fade/loop,
     * encodes to AAC-LC (audio/mp4a-latm), and muxes cleanly with the rendered video-only MP4.
     */
    private fun muxAudioWithVideo(
        videoMp4: File,
        audioFile: File,
        outMp4: File,
        totalDurationMs: Long,
        project: MovieProject
    ) {
        val vExt = MediaExtractor().apply { setDataSource(videoMp4.path) }
        val aExt = MediaExtractor().apply { setDataSource(audioFile.path) }
        var muxer: MediaMuxer? = null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        try {
            val vTrackIdx = (0 until vExt.trackCount).firstOrNull {
                vExt.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: error("Video track missing")
            vExt.selectTrack(vTrackIdx)
            val vFormat = vExt.getTrackFormat(vTrackIdx)

            val aTrackIdx = (0 until aExt.trackCount).firstOrNull {
                aExt.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("Audio track missing")
            aExt.selectTrack(aTrackIdx)
            val aInFormat = aExt.getTrackFormat(aTrackIdx)
            val aMime = aInFormat.getString(MediaFormat.KEY_MIME) ?: error("No audio mime")
            val sampleRate = if (aInFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) aInFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val channels = if (aInFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) aInFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2

            // Fast zero-loss copy path for AAC input with full volume & no fades
            val canCopyDirect = aMime == MediaFormat.MIMETYPE_AUDIO_AAC &&
                project.audioVolume >= 98 && !project.audioFadeIn && !project.audioFadeOut

            muxer = MediaMuxer(outMp4.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVTrack = muxer.addTrack(vFormat)

            if (canCopyDirect) {
                val outATrack = muxer.addTrack(aInFormat)
                muxer.start()
                copyTrackSamples(vExt, muxer, outVTrack, totalDurationMs * 1000L)
                if (project.audioStartMs > 0L) aExt.seekTo(project.audioStartMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                copyAudioSamplesWithLoop(aExt, muxer, outATrack, project.audioStartMs * 1000L, totalDurationMs * 1000L, project.audioLoop)
                return
            }

            // Full decode -> gain/fade -> AAC encode path for MP3 / WAV / OGG / volume / fade
            decoder = MediaCodec.createDecoderByType(aMime).apply {
                configure(aInFormat, null, null, 0)
                start()
            }
            val aOutFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(aOutFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            if (project.audioStartMs > 0L) aExt.seekTo(project.audioStartMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            val targetUs = totalDurationMs * 1000L
            val vol = (project.audioVolume / 100f).coerceIn(0f, 1f)
            val fadeInUs = if (project.audioFadeIn) min(1_200_000L, targetUs / 4L) else 0L
            val fadeOutUs = if (project.audioFadeOut) min(1_800_000L, targetUs / 3L) else 0L

            var muxStarted = false
            var outATrack = -1
            var inDone = false
            var decDone = false
            var encDone = false
            var writtenUs = 0L
            var ptsOffsetUs = 0L
            var lastDecPtsUs = 0L
            var loopCount = 0
            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()

            while (!encDone) {
                if (!inDone) {
                    val inIdx = decoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val ib = decoder.getInputBuffer(inIdx)!!
                        val sz = aExt.readSampleData(ib, 0)
                        if (sz < 0) {
                            if (project.audioLoop && loopCount < 20 && ptsOffsetUs + lastDecPtsUs < targetUs) {
                                loopCount++
                                ptsOffsetUs += lastDecPtsUs + 23_000L
                                aExt.seekTo(project.audioStartMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                                decoder.queueInputBuffer(inIdx, 0, 0, 0, 0)
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inDone = true
                            }
                        } else {
                            val rawPts = (aExt.sampleTime - project.audioStartMs * 1000L).coerceAtLeast(0L)
                            lastDecPtsUs = rawPts
                            val pts = ptsOffsetUs + rawPts
                            decoder.queueInputBuffer(inIdx, 0, sz, pts, 0)
                            aExt.advance()
                            if (pts >= targetUs + 500_000L) inDone = true
                        }
                    }
                }
                if (!decDone) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000L)
                    if (outIdx >= 0) {
                        val ob = decoder.getOutputBuffer(outIdx)
                        if (ob != null && decInfo.size > 0 && writtenUs < targetUs) {
                            val eInIdx = encoder.dequeueInputBuffer(10_000L)
                            if (eInIdx >= 0) {
                                val eib = encoder.getInputBuffer(eInIdx)!!
                                eib.clear()
                                val bytes = ByteArray(min(decInfo.size, eib.remaining()))
                                ob.position(decInfo.offset)
                                ob.get(bytes, 0, bytes.size)
                                // Apply volume + fade in/out on 16-bit PCM little-endian samples
                                val curUs = decInfo.presentationTimeUs.coerceAtLeast(0L)
                                var gain = vol
                                if (fadeInUs > 0 && curUs < fadeInUs) gain *= (curUs.toFloat() / fadeInUs)
                                if (fadeOutUs > 0 && curUs > targetUs - fadeOutUs) {
                                    gain *= ((targetUs - curUs).toFloat() / fadeOutUs).coerceIn(0f, 1f)
                                }
                                if (abs(gain - 1f) > 0.01f) {
                                    val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    for (i in 0 until sb.limit()) {
                                        sb.put(i, (sb.get(i) * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                                    }
                                }
                                eib.put(bytes)
                                encoder.queueInputBuffer(eInIdx, 0, bytes.size, curUs, 0)
                                writtenUs = curUs
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || writtenUs >= targetUs) {
                            val eInIdx = encoder.dequeueInputBuffer(10_000L)
                            if (eInIdx >= 0) encoder.queueInputBuffer(eInIdx, 0, 0, writtenUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            decDone = true
                        }
                    }
                }
                while (true) {
                    val eOutIdx = encoder.dequeueOutputBuffer(encInfo, 5_000L)
                    when {
                        eOutIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                        eOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxStarted) {
                                outATrack = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxStarted = true
                                copyTrackSamples(vExt, muxer, outVTrack, targetUs)
                            }
                        }
                        eOutIdx >= 0 -> {
                            val eob = encoder.getOutputBuffer(eOutIdx)
                            if (eob != null && muxStarted && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0 && encInfo.presentationTimeUs <= targetUs) {
                                eob.position(encInfo.offset)
                                eob.limit(encInfo.offset + encInfo.size)
                                muxer.writeSampleData(outATrack, eob, encInfo)
                            }
                            encoder.releaseOutputBuffer(eOutIdx, false)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encDone = true
                                break
                            }
                        }
                    }
                }
            }
        } finally {
            runCatching { decoder?.stop() }; runCatching { decoder?.release() }
            runCatching { encoder?.stop() }; runCatching { encoder?.release() }
            runCatching { vExt.release() }
            runCatching { aExt.release() }
            runCatching { muxer?.stop() }; runCatching { muxer?.release() }
        }
    }

    private fun copyTrackSamples(ext: MediaExtractor, muxer: MediaMuxer, track: Int, maxUs: Long) {
        val buf = ByteBuffer.allocate(512 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val sz = ext.readSampleData(buf, 0)
            if (sz < 0) break
            val pts = ext.sampleTime
            if (pts > maxUs + 100_000L) break
            info.offset = 0
            info.size = sz
            info.presentationTimeUs = pts.coerceAtLeast(0L)
            info.flags = ext.sampleFlags
            muxer.writeSampleData(track, buf, info)
            ext.advance()
        }
    }

    private fun copyAudioSamplesWithLoop(
        ext: MediaExtractor,
        muxer: MediaMuxer,
        track: Int,
        startUs: Long,
        targetUs: Long,
        loop: Boolean
    ) {
        val buf = ByteBuffer.allocate(128 * 1024)
        val info = MediaCodec.BufferInfo()
        var offsetUs = 0L
        var lastRawUs = 0L
        var loops = 0
        while (true) {
            val sz = ext.readSampleData(buf, 0)
            if (sz < 0) {
                if (!loop || loops >= 20 || lastRawUs <= 0L || offsetUs + lastRawUs >= targetUs) break
                loops++
                offsetUs += lastRawUs + 23_000L
                ext.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                continue
            }
            val rawUs = (ext.sampleTime - startUs).coerceAtLeast(0L)
            lastRawUs = rawUs
            val pts = offsetUs + rawUs
            if (pts > targetUs) break
            info.offset = 0
            info.size = sz
            info.presentationTimeUs = pts
            info.flags = ext.sampleFlags
            muxer.writeSampleData(track, buf, info)
            ext.advance()
        }
    }
}
