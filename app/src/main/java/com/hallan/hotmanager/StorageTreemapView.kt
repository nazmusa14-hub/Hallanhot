package com.hallan.hotmanager

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/**
 * Interactive proportional Treemap Canvas visualizing top folders / categories
 * by exact disk usage with tap-to-inspect callbacks.
 */
class StorageTreemapView(c: Context) : View(c) {
    data class Slice(val label: String, val bytes: Long, val color: Int, val path: String = "")
    private data class RectItem(val rect: RectF, val slice: Slice)

    private var slices: List<Slice> = emptyList()
    private val laidOut = ArrayList<RectItem>()
    var onSliceTap: ((Slice) -> Unit)? = null

    fun setData(items: List<Slice>) {
        slices = items.filter { it.bytes > 0L }.sortedByDescending { it.bytes }.take(10)
        computeLayout()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeLayout()
    }

    private fun computeLayout() {
        laidOut.clear()
        if (slices.isEmpty() || width <= 8 || height <= 8) return
        val total = slices.sumOf { it.bytes }.coerceAtLeast(1L).toDouble()
        var rem = RectF(0f, 0f, width.toFloat(), height.toFloat())
        var remSum = total
        val gap = U.dp(context, 2).toFloat()

        slices.forEachIndexed { idx, s ->
            val ratio = (s.bytes.toDouble() / remSum).coerceIn(0.04, 1.0).toFloat()
            val cell = if (idx == slices.lastIndex) {
                RectF(rem)
            } else if (rem.width() >= rem.height()) {
                val cw = (rem.width() * ratio).coerceAtLeast(24f).coerceAtMost(rem.width())
                RectF(rem.left, rem.top, rem.left + cw, rem.bottom).also { rem.left += cw }
            } else {
                val ch = (rem.height() * ratio).coerceAtLeast(24f).coerceAtMost(rem.height())
                RectF(rem.left, rem.top, rem.right, rem.top + ch).also { rem.top += ch }
            }
            remSum = (remSum - s.bytes).coerceAtLeast(1.0)
            laidOut.add(RectItem(RectF(cell.left + gap, cell.top + gap, cell.right - gap, cell.bottom - gap), s))
        }
    }

    override fun onDraw(cv: Canvas) {
        if (laidOut.isEmpty()) return
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Fonts.face(Typeface.BOLD)
            textSize = U.dp(context, 11).toFloat()
        }
        val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDDFFFFFF.toInt()
            textSize = U.dp(context, 9).toFloat()
        }
        val rad = U.dp(context, 10).toFloat()
        for (item in laidOut) {
            fillP.color = item.slice.color
            cv.drawRoundRect(item.rect, rad, rad, fillP)
            if (item.rect.width() > U.dp(context, 46) && item.rect.height() > U.dp(context, 34)) {
                cv.save()
                cv.clipRect(item.rect)
                val lx = item.rect.left + U.dp(context, 7)
                val ly = item.rect.top + U.dp(context, 17)
                cv.drawText(item.slice.label.take(12), lx, ly, txtP)
                cv.drawText(U.size(item.slice.bytes), lx, ly + U.dp(context, 13), subP)
                cv.restore()
            }
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_UP) {
            val hit = laidOut.firstOrNull { it.rect.contains(ev.x, ev.y) }
            if (hit != null) {
                onSliceTap?.invoke(hit.slice)
                return true
            }
        }
        return super.onTouchEvent(ev) || ev.action == MotionEvent.ACTION_DOWN
    }
}
