package com.greggdjs.keyboard.engine

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Generates authentic 2D Gregg Shorthand (Diamond Jubilee Series) vector stroke paths
 * from any GST (Gregg Shorthand Text) outline string (e.g., "k-a-t", "g-v-m", "a-b/l", "k-/-t").
 *
 * Used for:
 *  1. Rendering shorthand outline previews in the Dictionary Browser & Brief-Form Reference Sheet
 *  2. Drawing ghost-trace practice guides on the handwriting canvas
 *  3. Automated round-trip geometric verification with [GreggStrokeAnalyzer]
 */
object GreggOutlineRenderer {

    fun generateStrokes(
        gstRaw: String,
        startX: Float = 120f,
        baselineY: Float = 220f,
        unitPx: Float = 95f
    ): List<RawStroke> {
        val raw = gstRaw.trim()
        if (raw.isEmpty()) return emptyList()

        val u = max(24f, unitPx)
        val raised = raw.startsWith("^")
        val clean = raw.removePrefix("^")

        val strokes = mutableListOf<RawStroke>()
        val extraDotsAndDashes = mutableListOf<RawStroke>()

        var curX = startX
        var curY = if (raised) baselineY - 0.72f * u else baselineY - 0.08f * u
        var prevSegMidX = curX
        var prevSegMidY = curY
        var prevTangentRad = 0.0

        // Tokenize preserving "/", "-/-", and "-"
        val tokens = tokenizeGst(clean)
        var currentPoly = mutableListOf<StrokePoint>()

        fun flushCurrentPoly() {
            if (currentPoly.size >= 2) {
                strokes.add(RawStroke(currentPoly.toList()))
            }
            currentPoly = mutableListOf()
        }

        for (idx in tokens.indices) {
            val tok = tokens[idx]
            when (tok) {
                "-" -> {
                    // Joined continuation inside currentPoly
                }
                "/" -> {
                    flushCurrentPoly()
                    curX += 0.34f * u
                    curY += 0.22f * u
                }
                "-/-" -> {
                    flushCurrentPoly()
                    // Position next stroke so it intersects across the midpoint of the previous stroke
                    val nextTok = tokens.getOrNull(idx + 1) ?: "t"
                    val preview = buildPrimitivePoints(nextTok, 0f, 0f, u, prevTangentRad)
                    val endPt = preview.lastOrNull() ?: StrokePoint(0.4f * u, -0.4f * u)
                    curX = prevSegMidX - endPt.x * 0.5f
                    curY = prevSegMidY - endPt.y * 0.5f
                }
                "h" -> {
                    // Standalone, initial, or final '-ing' dot
                    val dotX: Float
                    val dotY: Float
                    if (idx == 0 && tokens.size > 1) {
                        dotX = curX - 0.26f * u
                        dotY = curY - 0.22f * u
                    } else if (idx == 0 && tokens.size == 1) {
                        dotX = curX
                        dotY = curY
                    } else {
                        flushCurrentPoly()
                        dotX = curX + 0.18f * u
                        dotY = curY + 0.20f * u
                    }
                    extraDotsAndDashes.add(
                        RawStroke(
                            listOf(
                                StrokePoint(dotX, dotY),
                                StrokePoint(dotX + 0.03f * u, dotY + 0.02f * u)
                            )
                        )
                    )
                }
                "w" -> {
                    // Horizontal 'w' dash drawn beneath the outline
                    val refBounds = if (currentPoly.size >= 2) {
                        RawStroke(currentPoly).boundingBox
                    } else {
                        StrokeBounds(curX - 0.2f * u, curY, curX + 0.2f * u, curY + 0.1f * u)
                    }
                    val wy = refBounds.bottom + 0.24f * u
                    val wx = refBounds.centerX - 0.22f * u
                    val wPts = sampleLine(wx, wy, wx + 0.44f * u, wy, steps = 10)
                    extraDotsAndDashes.add(RawStroke(wPts))
                }
                else -> {
                    if (currentPoly.isEmpty()) {
                        currentPoly.add(StrokePoint(curX, curY))
                    }
                    val segPts = buildPrimitivePoints(tok, curX, curY, u, prevTangentRad)
                    if (segPts.isNotEmpty()) {
                        // Append skipping duplicate start point
                        for (pIdx in 1 until segPts.size) {
                            currentPoly.add(segPts[pIdx])
                        }
                        if (tok == "ea") {
                            // Add interior dot inside the 'ea' circle
                            val lb = RawStroke(segPts).boundingBox
                            extraDotsAndDashes.add(
                                RawStroke(
                                    listOf(
                                        StrokePoint(lb.centerX, lb.centerY),
                                        StrokePoint(lb.centerX + 0.02f * u, lb.centerY + 0.02f * u)
                                    )
                                )
                            )
                        }
                        val mid = segPts[segPts.size / 2]
                        prevSegMidX = mid.x
                        prevSegMidY = mid.y
                        if (segPts.size >= 2) {
                            val a = segPts[max(0, segPts.size - 3)]
                            val b = segPts.last()
                            prevTangentRad = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
                        }
                        curX = segPts.last().x
                        curY = segPts.last().y
                    }
                }
            }
        }

        flushCurrentPoly()
        // If dot was initial, prepend it; otherwise append secondary dots/dashes
        return if (tokens.firstOrNull() == "h" && tokens.size > 1 && extraDotsAndDashes.isNotEmpty()) {
            listOf(extraDotsAndDashes.first()) + strokes + extraDotsAndDashes.drop(1)
        } else {
            strokes + extraDotsAndDashes
        }
    }

    private fun tokenizeGst(clean: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < clean.length) {
            when {
                clean.startsWith("-/-", i) -> {
                    out.add("-/-")
                    i += 3
                }
                clean[i] == '-' -> {
                    out.add("-")
                    i++
                }
                clean[i] == '/' -> {
                    out.add("/")
                    i++
                }
                else -> {
                    val start = i
                    while (i < clean.length && clean[i] != '-' && clean[i] != '/') {
                        i++
                    }
                    val tok = clean.substring(start, i).trim()
                    if (tok.isNotEmpty()) {
                        if (tok == "ss") {
                            out.add("s1")
                            out.add("-")
                            out.add("s2")
                        } else {
                            out.add(tok)
                        }
                    }
                }
            }
        }
        return out
    }

    private fun buildPrimitivePoints(
        tok: String,
        sx: Float,
        sy: Float,
        u: Float,
        prevTangentRad: Double
    ): List<StrokePoint> {
        return when (tok.lowercase()) {
            // Straight horizontal East (0 deg)
            "n" -> samplePolarLine(sx, sy, len = 0.54f * u, mathDeg = 0f)
            "m" -> samplePolarLine(sx, sy, len = 1.22f * u, mathDeg = 0f)
            "mn" -> samplePolarLine(sx, sy, len = 1.98f * u, mathDeg = 0f)

            // Straight upward North-East (+52 deg)
            "t" -> samplePolarLine(sx, sy, len = 0.52f * u, mathDeg = 52f)
            "d" -> samplePolarLine(sx, sy, len = 1.14f * u, mathDeg = 52f)
            "td" -> samplePolarLine(sx, sy, len = 1.88f * u, mathDeg = 52f)

            // Straight downward South-West (-116 deg)
            "sh" -> samplePolarLine(sx, sy, len = 0.45f * u, mathDeg = -116f)
            "ch" -> samplePolarLine(sx, sy, len = 0.94f * u, mathDeg = -116f)
            "j" -> samplePolarLine(sx, sy, len = 1.62f * u, mathDeg = -116f)

            // Straight downward-right South-East (-36 deg)
            "ng" -> samplePolarLine(sx, sy, len = 0.66f * u, mathDeg = -36f)
            "nk" -> samplePolarLine(sx, sy, len = 1.32f * u, mathDeg = -36f)

            // Horizontal curves: CW arch (k, g) vs CCW saucer (r, l, rd, ld)
            "k" -> sampleCamberArc(sx, sy, chord = 0.68f * u, mathDeg = 0f, camberRatio = +0.23f)
            "g" -> sampleCamberArc(sx, sy, chord = 1.36f * u, mathDeg = 0f, camberRatio = +0.21f)
            "r" -> sampleCamberArc(sx, sy, chord = 0.68f * u, mathDeg = 0f, camberRatio = -0.23f)
            "l" -> sampleCamberArc(sx, sy, chord = 1.36f * u, mathDeg = 0f, camberRatio = -0.21f)
            "rd" -> sampleCamberArc(sx, sy, chord = 0.76f * u, mathDeg = 14f, camberRatio = -0.26f)
            "ld" -> sampleCamberArc(sx, sy, chord = 1.44f * u, mathDeg = 14f, camberRatio = -0.25f)

            // Descending curves: CCW left-motion (s2, p, b) vs CW right-motion (s1, f, v, x)
            "s", "s2", "z" -> sampleCamberArc(sx, sy, chord = 0.36f * u, mathDeg = -114f, camberRatio = -0.24f)
            "s1" -> sampleCamberArc(sx, sy, chord = 0.36f * u, mathDeg = -114f, camberRatio = +0.24f)
            "x", "x1" -> sampleCamberArc(sx, sy, chord = 0.38f * u, mathDeg = -70f, camberRatio = +0.24f)
            "x2" -> sampleCamberArc(sx, sy, chord = 0.38f * u, mathDeg = -70f, camberRatio = -0.24f)
            "p" -> sampleCamberArc(sx, sy, chord = 0.86f * u, mathDeg = -114f, camberRatio = -0.23f)
            "b" -> sampleCamberArc(sx, sy, chord = 1.54f * u, mathDeg = -114f, camberRatio = -0.22f)
            "f" -> sampleCamberArc(sx, sy, chord = 0.86f * u, mathDeg = -114f, camberRatio = +0.23f)
            "v" -> sampleCamberArc(sx, sy, chord = 1.54f * u, mathDeg = -114f, camberRatio = +0.22f)

            // Ascending curves: CW over-curve (th1, tn, tm) vs CCW under-curve (th2, nt, mt)
            "th", "th1" -> sampleCamberArc(sx, sy, chord = 0.44f * u, mathDeg = 50f, camberRatio = +0.25f)
            "th2" -> sampleCamberArc(sx, sy, chord = 0.44f * u, mathDeg = 50f, camberRatio = -0.25f)
            "tn" -> sampleCamberArc(sx, sy, chord = 0.96f * u, mathDeg = 48f, camberRatio = +0.24f)
            "tm" -> sampleCamberArc(sx, sy, chord = 1.64f * u, mathDeg = 46f, camberRatio = +0.23f)
            "nt" -> sampleCamberArc(sx, sy, chord = 0.96f * u, mathDeg = 48f, camberRatio = -0.24f)
            "mt" -> sampleCamberArc(sx, sy, chord = 1.64f * u, mathDeg = 46f, camberRatio = -0.23f)

            // Compact hooks (o = upward-opening U-trough, u = downward-opening n-arch)
            "o" -> sampleCamberArc(sx, sy, chord = 0.26f * u, mathDeg = 0f, camberRatio = -0.52f)
            "u" -> sampleCamberArc(sx, sy, chord = 0.26f * u, mathDeg = 0f, camberRatio = +0.52f)

            // Large sweeping half-oval blends (df = CW top arch, jnt = CCW bottom bowl)
            "df" -> sampleCamberArc(sx, sy, chord = 0.76f * u, mathDeg = 0f, camberRatio = +0.62f)
            "jnt" -> sampleCamberArc(sx, sy, chord = 0.76f * u, mathDeg = 0f, camberRatio = -0.62f)

            // Closed vowel circles and loops
            "e" -> sampleClosedLoop(sx, sy, majorR = 0.11f * u, minorR = 0.11f * u, prevTangentRad)
            "a", "ea" -> sampleClosedLoop(sx, sy, majorR = 0.28f * u, minorR = 0.28f * u, prevTangentRad)
            "i" -> sampleClosedLoop(
                sx, sy,
                majorR = 0.28f * u,
                minorR = 0.28f * u,
                prevTangentRad,
                indented = true
            )
            "ie" -> sampleClosedLoop(
                sx, sy,
                majorR = 0.28f * u,
                minorR = 0.28f * u,
                prevTangentRad,
                doubleLoop = true
            )
            "ye" -> sampleClosedLoop(sx, sy, majorR = 0.26f * u, minorR = 0.09f * u, prevTangentRad)
            "ya" -> sampleClosedLoop(sx, sy, majorR = 0.46f * u, minorR = 0.16f * u, prevTangentRad)

            else -> samplePolarLine(sx, sy, len = 0.45f * u, mathDeg = 0f)
        }
    }

    private fun samplePolarLine(
        sx: Float,
        sy: Float,
        len: Float,
        mathDeg: Float,
        steps: Int = 16
    ): List<StrokePoint> {
        val rad = mathDeg * PI / 180.0
        val ex = sx + (len * cos(rad)).toFloat()
        val ey = sy - (len * sin(rad)).toFloat()
        return sampleLine(sx, sy, ex, ey, steps)
    }

    private fun sampleLine(
        sx: Float,
        sy: Float,
        ex: Float,
        ey: Float,
        steps: Int = 16
    ): List<StrokePoint> {
        val out = ArrayList<StrokePoint>(steps + 1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            out.add(StrokePoint(sx + t * (ex - sx), sy + t * (ey - sy)))
        }
        return out
    }

    /**
     * Generates a quadratic Bezier arc whose maximum perpendicular offset equals `camberRatio * chord`
     * along the clockwise bulge normal `n_cw = (uy, -ux)`.
     */
    private fun sampleCamberArc(
        sx: Float,
        sy: Float,
        chord: Float,
        mathDeg: Float,
        camberRatio: Float,
        steps: Int = 22
    ): List<StrokePoint> {
        val rad = mathDeg * PI / 180.0
        val dx = (chord * cos(rad)).toFloat()
        val dy = -(chord * sin(rad)).toFloat()
        val ex = sx + dx
        val ey = sy + dy
        val len = max(1f, hypot(dx, dy))
        val ux = dx / len
        val uy = dy / len
        val nx = uy
        val ny = -ux

        // For quadratic Bezier with control point at midpoint + offset*n, mid-curve peak = 0.5 * offset
        val ctrlOffset = 2.0f * camberRatio * chord
        val cx = (sx + ex) * 0.5f + nx * ctrlOffset
        val cy = (sy + ey) * 0.5f + ny * ctrlOffset

        val out = ArrayList<StrokePoint>(steps + 1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val omt = 1f - t
            val px = omt * omt * sx + 2f * omt * t * cx + t * t * ex
            val py = omt * omt * sy + 2f * omt * t * cy + t * t * ey
            out.add(StrokePoint(px, py))
        }
        return out
    }

    /**
     * Generates a closed circle/oval tangent to `(sx, sy)` and returning smoothly to `(sx, sy)`.
     */
    private fun sampleClosedLoop(
        sx: Float,
        sy: Float,
        majorR: Float,
        minorR: Float,
        tangentRad: Double,
        indented: Boolean = false,
        doubleLoop: Boolean = false
    ): List<StrokePoint> {
        val axisAngle = tangentRad
        val normalAngle = axisAngle - PI / 2.0 // Loop offset outside/above current tangent
        val cx = sx + (minorR * cos(normalAngle)).toFloat()
        val cy = sy + (minorR * sin(normalAngle)).toFloat()

        val totalTurns = if (doubleLoop) 2.05 else 1.02
        val steps = if (doubleLoop) 48 else 28
        val out = ArrayList<StrokePoint>(steps + 3)

        val cosA = cos(axisAngle).toFloat()
        val sinA = sin(axisAngle).toFloat()

        for (i in 0..steps) {
            val frac = i.toDouble() / steps.toDouble()
            val scale = if (doubleLoop) (1.0 - 0.35 * frac).toFloat() else 1.0f
            val theta = PI / 2.0 + frac * 2.0 * PI * totalTurns
            var lx = (majorR * scale * cos(theta)).toFloat()
            var ly = (minorR * scale * sin(theta)).toFloat()

            // Indented 'i' circle: sharp dimple near 60% of perimeter
            if (indented && frac in 0.42..0.62) {
                val dip = (1.0 - kotlin.math.abs(frac - 0.52) / 0.10).toFloat().coerceIn(0f, 1f)
                val factor = 1.0f - 0.72f * dip
                lx *= factor
                ly *= factor
            }

            val wx = cx + lx * cosA - ly * sinA
            val wy = cy + lx * sinA + ly * cosA
            out.add(StrokePoint(wx, wy))
        }
        // Ensure clean return to anchor so subsequent consonant joins seamlessly
        if (!indented && !doubleLoop) {
            out.add(StrokePoint(sx, sy))
        }
        return out
    }
}
