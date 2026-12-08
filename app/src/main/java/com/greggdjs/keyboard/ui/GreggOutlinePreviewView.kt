package com.greggdjs.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.greggdjs.keyboard.R
import com.greggdjs.keyboard.engine.GreggOutlineRenderer
import com.greggdjs.keyboard.engine.RawStroke
import com.greggdjs.keyboard.engine.StrokePoint
import kotlin.math.max
import kotlin.math.min

/**
 * Renders an authentic 2D vector Gregg Shorthand (Diamond Jubilee Series) outline
 * auto-centered and scaled onto a ruled shorthand baseline card.
 */
class GreggOutlinePreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private var gstOutline: String = ""
    private val renderedPaths = mutableListOf<Path>()
    private val dotCenters = mutableListOf<Pair<Float, Float>>()

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_accent)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.6f * density
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_accent)
        style = Paint.Style.FILL
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_baseline)
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * density
    }

    fun setOutlineGst(gst: String) {
        gstOutline = gst
        rebuild()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
    }

    private fun rebuild() {
        renderedPaths.clear()
        dotCenters.clear()
        if (gstOutline.isBlank() || width <= 0 || height <= 0) return

        val baseUnit = 70f
        val rawStrokes: List<RawStroke> = GreggOutlineRenderer.generateStrokes(
            gstRaw = gstOutline,
            startX = 0f,
            baselineY = 0f,
            unitPx = baseUnit
        )
        if (rawStrokes.isEmpty()) return

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (s in rawStrokes) {
            val b = s.boundingBox
            minX = min(minX, b.left)
            minY = min(minY, b.top)
            maxX = max(maxX, b.right)
            maxY = max(maxY, b.bottom)
        }
        // Include baseline y=0 in vertical framing
        minY = min(minY, -baseUnit * 0.4f)
        maxY = max(maxY, baseUnit * 0.25f)

        val pad = 10f * density
        val availW = max(16f, width - pad * 2f)
        val availH = max(16f, height - pad * 2f)
        val spanW = max(24f, maxX - minX)
        val spanH = max(24f, maxY - minY)
        val scale = min(availW / spanW, availH / spanH).coerceAtMost(1.35f * density)

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val viewCx = width * 0.5f
        val viewCy = height * 0.5f

        for (s in rawStrokes) {
            val transformed = s.points.map { p ->
                StrokePoint(
                    x = viewCx + (p.x - cx) * scale,
                    y = viewCy + (p.y - cy) * scale
                )
            }
            if (s.arcLength < baseUnit * 0.08f && transformed.isNotEmpty()) {
                dotCenters.add(transformed.first().x to transformed.first().y)
            } else {
                renderedPaths.add(GreggHandwritingCanvasView.strokeToSmoothPath(transformed))
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val baseLineY = height * 0.72f
        canvas.drawLine(8f * density, baseLineY, width - 8f * density, baseLineY, linePaint)
        for (p in renderedPaths) {
            canvas.drawPath(p, strokePaint)
        }
        for ((dx, dy) in dotCenters) {
            canvas.drawCircle(dx, dy, 3.0f * density, dotPaint)
        }
    }
}
