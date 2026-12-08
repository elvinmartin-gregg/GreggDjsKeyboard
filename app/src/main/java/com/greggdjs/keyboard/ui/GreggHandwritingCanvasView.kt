package com.greggdjs.keyboard.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.greggdjs.keyboard.R
import com.greggdjs.keyboard.engine.GreggOutlineRenderer
import com.greggdjs.keyboard.engine.RawStroke
import com.greggdjs.keyboard.engine.StrokePoint
import kotlin.math.abs
import kotlin.math.max

/**
 * Gboard-modeled handwriting pad specialized for Gregg Shorthand (Diamond Jubilee Series).
 *
 * Features:
 *  - Low-latency quadratic Bezier ink rendering
 *  - Gregg ruled writing baseline + faint 1U proportion guide line (for short/long strokes & raised brief forms)
 *  - Multi-stroke grouping with live recognition callback on every pen-up + configurable auto-commit dwell timer
 *  - Smooth ink fade-out settle animation on word commit
 *  - Optional ghost-trace shorthand outline overlay for learning & testing
 */
class GreggHandwritingCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onStrokesUpdated(strokes: List<RawStroke>, baselineY: Float, referenceUnitPx: Float)
        fun onDwellTimeoutCommit()
    }

    var listener: Listener? = null
    var autoCommitDelayMs: Int = 850
    var strokeScaleMultiplier: Float = 1.0f

    private val density = resources.displayMetrics.density

    private val completedStrokes = mutableListOf<RawStroke>()
    private val completedPaths = mutableListOf<Path>()

    private val activePoints = mutableListOf<StrokePoint>()
    private val activePath = Path()
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private var ghostGst: String? = null
    private var ghostLabel: String? = null
    private val ghostPaths = mutableListOf<Path>()

    // Fading ink snapshot on commit (Gboard settle effect)
    private val fadingPaths = mutableListOf<Path>()
    private var fadingAlpha = 0

    private val mainHandler = Handler(Looper.getMainLooper())
    private var dwellProgress = 0f
    private var dwellAnimator: ValueAnimator? = null
    private val dwellCommitRunnable = Runnable {
        if (completedStrokes.isNotEmpty() && activePoints.isEmpty()) {
            listener?.onDwellTimeoutCommit()
        }
    }

    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_ink)
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 3.6f * density
    }

    private val fadingInkPaint = Paint(inkPaint)

    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_accent)
        alpha = 78
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 4.2f * density
    }

    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_baseline)
        style = Paint.Style.STROKE
        strokeWidth = 1.3f * density
    }

    private val proportionGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_guide_dashed)
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * density
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 6f * density), 0f)
    }

    private val watermarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_watermark)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 18f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
    }

    private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_key_text_secondary)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
        textAlign = Paint.Align.LEFT
    }

    private val dwellBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.gboard_accent)
        style = Paint.Style.FILL
        alpha = 150
    }

    private val guidePath = Path()

    val baselineY: Float
        get() = height * 0.68f

    val referenceUnitPx: Float
        get() = max(36f, height * 0.34f * strokeScaleMultiplier)

    val hasUncommittedInk: Boolean
        get() = completedStrokes.isNotEmpty() || activePoints.isNotEmpty()

    fun setInkStrokeWidthDp(widthDp: Float) {
        inkPaint.strokeWidth = widthDp * density
        fadingInkPaint.strokeWidth = widthDp * density
        invalidate()
    }

    fun setGhostTraceOutline(gst: String?, wordLabel: String? = null) {
        ghostGst = gst
        ghostLabel = wordLabel
        rebuildGhostPaths()
        invalidate()
    }

    fun clearInk(animateFade: Boolean = false) {
        cancelDwellTimer()
        if (animateFade && completedPaths.isNotEmpty()) {
            fadingPaths.clear()
            completedPaths.forEach { fadingPaths.add(Path(it)) }
            ValueAnimator.ofInt(190, 0).apply {
                duration = 210L
                addUpdateListener { anim ->
                    fadingAlpha = anim.animatedValue as Int
                    invalidate()
                }
                start()
            }
        }
        completedStrokes.clear()
        completedPaths.clear()
        activePoints.clear()
        activePath.reset()
        invalidate()
    }

    fun undoLastStroke() {
        cancelDwellTimer()
        if (completedStrokes.isNotEmpty()) {
            completedStrokes.removeAt(completedStrokes.lastIndex)
            if (completedPaths.isNotEmpty()) {
                completedPaths.removeAt(completedPaths.lastIndex)
            }
            listener?.onStrokesUpdated(completedStrokes.toList(), baselineY, referenceUnitPx)
            if (completedStrokes.isNotEmpty()) {
                scheduleDwellTimer()
            }
            invalidate()
        }
    }

    fun getCurrentStrokes(): List<RawStroke> = completedStrokes.toList()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGhostPaths()
    }

    private fun rebuildGhostPaths() {
        ghostPaths.clear()
        val gst = ghostGst ?: return
        if (width <= 0 || height <= 0) return
        val u = referenceUnitPx
        val generated = GreggOutlineRenderer.generateStrokes(
            gstRaw = gst,
            startX = width * 0.24f,
            baselineY = baselineY,
            unitPx = u
        )
        for (s in generated) {
            ghostPaths.add(strokeToSmoothPath(s.points))
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val base = baselineY
        val unit = referenceUnitPx
        val padX = 18f * density

        // 1. Faint 1U proportion guide line + Gregg writing baseline
        val propY = (base - unit).coerceAtLeast(12f * density)
        guidePath.reset()
        guidePath.moveTo(padX, propY)
        guidePath.lineTo(w - padX, propY)
        canvas.drawPath(guidePath, proportionGuidePaint)
        canvas.drawText("1U", padX, propY - 4f * density, captionPaint)

        canvas.drawLine(padX, base, w - padX, base, baselinePaint)
        canvas.drawText("DJS line", padX, base + 12f * density, captionPaint)

        // 2. Watermark when pad is empty (modeled directly on Gboard's "Write here")
        if (!hasUncommittedInk && fadingAlpha == 0 && ghostPaths.isEmpty()) {
            canvas.drawText(
                context.getString(R.string.write_gregg_here),
                w * 0.5f,
                base - unit * 0.34f,
                watermarkPaint
            )
        }

        // 3. Optional ghost trace outline for learning/practice
        if (ghostPaths.isNotEmpty()) {
            for (gp in ghostPaths) {
                canvas.drawPath(gp, ghostPaint)
            }
            ghostLabel?.let { lbl ->
                canvas.drawText(
                    "Trace: $lbl (${ghostGst.orEmpty()})",
                    w * 0.5f,
                    22f * density,
                    watermarkPaint
                )
            }
        }

        // 4. Commit fade-out trail
        if (fadingAlpha > 0 && fadingPaths.isNotEmpty()) {
            fadingInkPaint.alpha = fadingAlpha
            for (fp in fadingPaths) {
                canvas.drawPath(fp, fadingInkPaint)
            }
        }

        // 5. Active & completed shorthand ink strokes
        for (p in completedPaths) {
            canvas.drawPath(p, inkPaint)
            // Draw crisp dot if path is near-zero length
        }
        for (s in completedStrokes) {
            if (s.arcLength < 4f * density && s.points.isNotEmpty()) {
                val pt = s.points.first()
                canvas.drawCircle(pt.x, pt.y, inkPaint.strokeWidth * 0.72f, inkPaint)
            }
        }
        if (!activePath.isEmpty) {
            canvas.drawPath(activePath, inkPaint)
        } else if (activePoints.size == 1) {
            val pt = activePoints.first()
            canvas.drawCircle(pt.x, pt.y, inkPaint.strokeWidth * 0.72f, inkPaint)
        }

        // 6. Subtle Gboard dwell countdown bar along bottom edge of canvas
        if (dwellProgress > 0f && hasUncommittedInk) {
            val barH = 2.5f * density
            canvas.drawRect(0f, h - barH, w * dwellProgress, h, dwellBarPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val x = event.x
        val y = event.y
        val now = event.eventTime
        val pressure = event.pressure

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelDwellTimer()
                activePoints.clear()
                activePath.reset()
                activePoints.add(StrokePoint(x, y, now, pressure))
                activePath.moveTo(x, y)
                lastTouchX = x
                lastTouchY = y
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                // Consume historical batched touch points for high-precision cursive loops!
                val historySize = event.historySize
                for (h in 0 until historySize) {
                    val hx = event.getHistoricalX(h)
                    val hy = event.getHistoricalY(h)
                    val ht = event.getHistoricalEventTime(h)
                    val hp = event.getHistoricalPressure(h)
                    appendMovePoint(hx, hy, ht, hp)
                }
                appendMovePoint(x, y, now, pressure)
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP -> {
                appendMovePoint(x, y, now, pressure)
                if (activePoints.size == 1) {
                    // Single tap dot ('h' / 'a' / '-ing')
                    activePoints.add(StrokePoint(x + 0.5f, y + 0.5f, now + 5, pressure))
                }
                completedStrokes.add(RawStroke(activePoints.toList()))
                completedPaths.add(Path(activePath))
                activePoints.clear()
                activePath.reset()

                listener?.onStrokesUpdated(completedStrokes.toList(), baselineY, referenceUnitPx)
                scheduleDwellTimer()
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                activePoints.clear()
                activePath.reset()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun appendMovePoint(x: Float, y: Float, t: Long, p: Float) {
        val dx = abs(x - lastTouchX)
        val dy = abs(y - lastTouchY)
        if (dx >= 1.2f || dy >= 1.2f) {
            val midX = (x + lastTouchX) * 0.5f
            val midY = (y + lastTouchY) * 0.5f
            activePath.quadTo(lastTouchX, lastTouchY, midX, midY)
            lastTouchX = x
            lastTouchY = y
            activePoints.add(StrokePoint(x, y, t, p))
        }
    }

    private fun scheduleDwellTimer() {
        cancelDwellTimer()
        val delay = autoCommitDelayMs
        if (delay <= 0) return

        mainHandler.postDelayed(dwellCommitRunnable, delay.toLong())
        dwellAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = delay.toLong()
            addUpdateListener { anim ->
                dwellProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun cancelDwellTimer() {
        mainHandler.removeCallbacks(dwellCommitRunnable)
        dwellAnimator?.cancel()
        dwellAnimator = null
        dwellProgress = 0f
    }

    override fun onDetachedFromWindow() {
        cancelDwellTimer()
        super.onDetachedFromWindow()
    }

    companion object {
        fun strokeToSmoothPath(points: List<StrokePoint>): Path {
            val path = Path()
            if (points.isEmpty()) return path
            path.moveTo(points.first().x, points.first().y)
            if (points.size == 1) {
                path.lineTo(points.first().x + 1f, points.first().y + 1f)
                return path
            }
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val curr = points[i]
                val mx = (prev.x + curr.x) * 0.5f
                val my = (prev.y + curr.y) * 0.5f
                path.quadTo(prev.x, prev.y, mx, my)
            }
            path.lineTo(points.last().x, points.last().y)
            return path
        }
    }
}
