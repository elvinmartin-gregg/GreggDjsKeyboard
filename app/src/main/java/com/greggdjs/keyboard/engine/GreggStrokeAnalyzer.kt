package com.greggdjs.keyboard.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometric vector stroke recognizer for Gregg Shorthand (Diamond Jubilee Series).
 *
 * Converts raw touch/stylus strokes drawn on the handwriting pad into an N-best
 * beam of GST (Gregg Shorthand Text) outline hypotheses by analyzing:
 *  1. Baseline elevation (above-the-line, on-the-line, through/below-the-line)
 *  2. Multi-stroke structural relations:
 *     - Dots (`h` for initial a/h, final -ing, standalone a/an/thank, or interior `ea`)
 *     - Under-dashes (`w` dash beneath vowels)
 *     - Intersecting strokes (`-/-`, e.g., `k-/-t` = quantity)
 *     - Disjoined prefixes and suffixes (`/`, e.g., `a-b/l` = ability, `s/v-i-s-r` = supervisor)
 *  3. Continuous cursive outline segmentation:
 *     - Closed vowel circles & loops (`e`, `a`, `i`, `ye`, `ya`, `ie`, `ea`)
 *     - Sharp angle junctions (cusps where outside-angle rules apply)
 *     - Signed curvature inflection points (e.g., `f-r`, `s-s` ses wave)
 *     - Smooth quadrant-transition blends (`p-r`, `b-l`, `k-f`, `g-v`, `df`, `jnt`, `tn/tm`, `nt/mt`)
 *  4. Elliptical proportion & signed camber classification across short / medium / long ratios.
 */
class GreggStrokeAnalyzer(
    var referenceUnitPx: Float = 95f
) {

    private data class LoopSpan(
        val startIdx: Int,
        val endIdx: Int,
        val hypotheses: List<TokenHypothesis>,
        val bounds: StrokeBounds
    )

    private sealed class SegmentUnit {
        data class Preclassified(val hypotheses: List<TokenHypothesis>) : SegmentUnit()
        data class CurveSlice(val points: List<StrokePoint>) : SegmentUnit()
    }

    /**
     * Analyzes raw strokes from the canvas into ranked GST outline hypotheses.
     *
     * @param strokes Raw touch strokes in chronological drawing order.
     * @param baselineY Y-coordinate of the writing baseline on the canvas (optional; <= 0 disables).
     * @param unitOverride Optional dynamic stroke scale unit in pixels.
     */
    fun analyze(
        strokes: List<RawStroke>,
        baselineY: Float = -1f,
        unitOverride: Float? = null
    ): List<OutlineHypothesis> {
        if (strokes.isEmpty()) return emptyList()
        val u = max(24f, unitOverride ?: referenceUnitPx)

        // Filter out zero-point accidental touches
        val validStrokes = strokes.filter { it.points.isNotEmpty() }
        if (validStrokes.isEmpty()) return emptyList()

        val overallBaseline = computeBaselinePosition(validStrokes, baselineY, u)

        // Separate dot strokes, under-dash strokes, and body strokes
        val dotStrokes = mutableListOf<RawStroke>()
        val bodyStrokes = mutableListOf<RawStroke>()

        for (stroke in validStrokes) {
            if (isDotStroke(stroke, u)) {
                dotStrokes.add(stroke)
            } else {
                bodyStrokes.add(stroke)
            }
        }

        // Case 1: Only dot(s) drawn on canvas (e.g. "a", "an", or raised "thank")
        if (bodyStrokes.isEmpty()) {
            val raised = overallBaseline == BaselinePosition.ABOVE_LINE
            return if (raised) {
                listOf(
                    OutlineHypothesis("h", "^h", 0.94f, overallBaseline, listOf("^h (raised dot)")),
                    OutlineHypothesis("h", "h", 0.72f, BaselinePosition.ON_LINE, listOf("h (dot)"))
                )
            } else {
                listOf(
                    OutlineHypothesis("h", "h", 0.96f, overallBaseline, listOf("h (dot)"))
                )
            }
        }

        // Analyze each body stroke and determine joins / disjoiners / intersections / under-w dashes
        val lattice = mutableListOf<List<TokenHypothesis>>()
        val primaryBounds = bodyStrokes.first().boundingBox

        // Check if any dot precedes the first body stroke (initial 'h' or 'a-' dot)
        val consumedDots = BooleanArray(dotStrokes.size)
        val firstStart = bodyStrokes.first().points.first()
        for (dIdx in dotStrokes.indices) {
            val dc = dotStrokes[dIdx].boundingBox
            // Dot placed above or slightly left of the initial stroke start
            val nearStart = hypot(dc.centerX - firstStart.x, dc.centerY - firstStart.y) < 0.95f * u &&
                (dc.centerX <= firstStart.x + 0.35f * u) &&
                (dc.centerY <= firstStart.y + 0.25f * u)
            // Make sure it's not actually inside a loop of the body stroke
            if (nearStart && bodyStrokes.first().arcLength > 0.35f * u &&
                !isPointInsideBounds(dc.centerX, dc.centerY, primaryBounds, inset = 0.12f * u)
            ) {
                consumedDots[dIdx] = true
                lattice.add(listOf(TokenHypothesis("h", "h", 0.92f, "initial h/a dot")))
                lattice.add(listOf(TokenHypothesis("-", "-", 1.0f, "join")))
            }
        }

        var prevBodyStroke: RawStroke? = null
        for (bIdx in bodyStrokes.indices) {
            val stroke = bodyStrokes[bIdx]

            // Check if this secondary stroke is a short horizontal 'w' dash directly beneath the previous stroke
            if (prevBodyStroke != null && isUnderDashW(stroke, prevBodyStroke, u)) {
                lattice.add(listOf(TokenHypothesis("-", "-", 1.0f, "join")))
                lattice.add(listOf(TokenHypothesis("w", "w", 0.90f, "under-w dash")))
                continue
            }

            if (prevBodyStroke != null) {
                val relation = classifyStrokeRelation(prevBodyStroke, stroke, u)
                lattice.add(relation)
            }

            // Analyze single continuous cursive body stroke, passing unconsumed interior dots
            val interiorDots = mutableListOf<Pair<Int, StrokeBounds>>()
            for (dIdx in dotStrokes.indices) {
                if (!consumedDots[dIdx]) {
                    val db = dotStrokes[dIdx].boundingBox
                    if (isPointInsideBounds(db.centerX, db.centerY, stroke.boundingBox, inset = -0.15f * u)) {
                        interiorDots.add(dIdx to db)
                    }
                }
            }

            val strokeSegments = analyzeContinuousStroke(stroke, u, interiorDots, consumedDots)
            for (sIdx in strokeSegments.indices) {
                if (sIdx > 0) {
                    lattice.add(listOf(TokenHypothesis("-", "-", 1.0f, "join")))
                }
                lattice.add(strokeSegments[sIdx])
            }
            prevBodyStroke = stroke
        }

        // Remaining unconsumed dots at the end / right / bottom -> '-ing' ('-h') suffix dot
        for (dIdx in dotStrokes.indices) {
            if (!consumedDots[dIdx]) {
                consumedDots[dIdx] = true
                lattice.add(listOf(TokenHypothesis("-", "-", 1.0f, "join")))
                lattice.add(
                    listOf(
                        TokenHypothesis("h", "h", 0.92f, "final -ing dot"),
                        TokenHypothesis("e", "/e", 0.25f, "tiny circle (-ly/-ingly)")
                    )
                )
            }
        }

        return expandLatticeBeam(lattice, overallBaseline, maxHypotheses = 14)
    }

    private fun computeBaselinePosition(
        strokes: List<RawStroke>,
        baselineY: Float,
        u: Float
    ): BaselinePosition {
        if (baselineY <= 0f) return BaselinePosition.ON_LINE
        var maxBottom = Float.NEGATIVE_INFINITY
        var minTop = Float.POSITIVE_INFINITY
        for (s in strokes) {
            maxBottom = max(maxBottom, s.boundingBox.bottom)
            minTop = min(minTop, s.boundingBox.top)
        }
        // Strictly floating well above the writing baseline
        if (maxBottom < baselineY - 0.35f * u) {
            return BaselinePosition.ABOVE_LINE
        }
        // Hanging significantly below the writing baseline
        if (minTop > baselineY + 0.12f * u || maxBottom > baselineY + 0.95f * u) {
            return BaselinePosition.BELOW_LINE
        }
        return BaselinePosition.ON_LINE
    }

    private fun isDotStroke(stroke: RawStroke, u: Float): Boolean {
        if (stroke.points.size <= 2 && stroke.arcLength < 0.22f * u) return true
        return stroke.arcLength < 0.24f * u && stroke.boundingBox.diagonal < 0.20f * u
    }

    private fun isUnderDashW(candidate: RawStroke, host: RawStroke, u: Float): Boolean {
        val cb = candidate.boundingBox
        val hb = host.boundingBox
        if (candidate.arcLength !in (0.18f * u)..(0.62f * u)) return false
        if (abs(computeSignedCamberRatio(candidate.points)) > 0.11f) return false
        val start = candidate.points.first()
        val end = candidate.points.last()
        val angle = abs(mathAngleDeg(start, end))
        if (angle > 22f) return false // Must be horizontal straight left-to-right
        val horizontallyAligned = cb.centerX in (hb.left - 0.2f * u)..(hb.right + 0.25f * u)
        val directlyBelow = cb.top >= hb.bottom - 0.12f * u && cb.top <= hb.bottom + 0.65f * u
        return horizontallyAligned && directlyBelow
    }

    private fun classifyStrokeRelation(
        prev: RawStroke,
        next: RawStroke,
        u: Float
    ): List<TokenHypothesis> {
        // 1. Check geometric intersection between polyline segments -> "-/-"
        if (strokesIntersect(prev, next)) {
            return listOf(
                TokenHypothesis("-/-", "-/-", 0.92f, "intersected outline"),
                TokenHypothesis("/", "/", 0.35f, "disjoined outline")
            )
        }
        // 2. Check if next stroke continues right where previous ended (accidental brief pen lift)
        val prevEnd = prev.points.last()
        val nextStart = next.points.first()
        val gap = prevEnd.distanceTo(nextStart)
        return if (gap < 0.20f * u) {
            listOf(
                TokenHypothesis("-", "-", 0.78f, "joined continuation"),
                TokenHypothesis("/", "/", 0.52f, "close disjoiner")
            )
        } else {
            listOf(
                TokenHypothesis("/", "/", 0.93f, "disjoined prefix/suffix"),
                TokenHypothesis("-", "-", 0.25f, "wide join")
            )
        }
    }

    private fun analyzeContinuousStroke(
        rawStroke: RawStroke,
        u: Float,
        interiorDots: List<Pair<Int, StrokeBounds>>,
        consumedDots: BooleanArray
    ): List<List<TokenHypothesis>> {
        val step = max(3.0f, u * 0.045f)
        val resampled = resampleEquidistant(rawStroke.points, step)
        if (resampled.size < 3) {
            return listOf(classifyCurvePrimitive(rawStroke.points, u))
        }
        val pts = smoothPointsPreservingCorners(resampled)

        // 1. Check if the entire stroke is a single closed circle / loop (e.g., 'a' = I, 'e' = we, 'i' = why)
        val wholeLoop = tryClassifyWholeLoop(pts, u, interiorDots, consumedDots)
        if (wholeLoop != null) {
            return listOf(wholeLoop)
        }

        // 2. Detect interior closed vowel circles / loops along the polyline
        val loops = detectInteriorLoops(pts, u, interiorDots, consumedDots)

        // 3. Partition polyline into alternating CurveSlices and Preclassified Loops
        val units = mutableListOf<SegmentUnit>()
        var cursor = 0
        for (loop in loops) {
            if (loop.startIdx - cursor >= 3) {
                val slice = pts.subList(cursor, loop.startIdx + 1)
                if (polylineLength(slice) >= 0.14f * u) {
                    units.add(SegmentUnit.CurveSlice(slice))
                }
            }
            units.add(SegmentUnit.Preclassified(loop.hypotheses))
            cursor = loop.endIdx
        }
        if (pts.size - 1 - cursor >= 2) {
            val tail = pts.subList(cursor, pts.size)
            if (polylineLength(tail) >= 0.14f * u || units.isEmpty()) {
                units.add(SegmentUnit.CurveSlice(tail))
            }
        }

        // 4. Split each CurveSlice at sharp corners, curvature inflections, and quadrant transitions
        val result = mutableListOf<List<TokenHypothesis>>()
        for (unit in units) {
            when (unit) {
                is SegmentUnit.Preclassified -> result.add(unit.hypotheses)
                is SegmentUnit.CurveSlice -> {
                    val subSlices = splitCurveSlice(unit.points, u)
                    for (sub in subSlices) {
                        result.add(classifyCurvePrimitive(sub, u))
                    }
                }
            }
        }
        return result
    }

    private fun tryClassifyWholeLoop(
        pts: List<StrokePoint>,
        u: Float,
        interiorDots: List<Pair<Int, StrokeBounds>>,
        consumedDots: BooleanArray
    ): List<TokenHypothesis>? {
        val totalLen = polylineLength(pts)
        if (totalLen < 0.22f * u || totalLen > 4.2f * u) return null
        val start = pts.first()
        val end = pts.last()
        val closureGap = start.distanceTo(end)
        val bounds = RawStroke(pts).boundingBox
        val meanDiam = (bounds.width + bounds.height) * 0.5f
        if (meanDiam < 0.08f * u) return null

        val totalTurn = abs(totalSignedTurningDeg(pts))
        if (closureGap <= max(0.32f * u, meanDiam * 0.68f) && totalTurn >= 235f) {
            return classifyLoopGeometry(pts, bounds, u, interiorDots, consumedDots)
        }
        return null
    }

    private fun detectInteriorLoops(
        pts: List<StrokePoint>,
        u: Float,
        interiorDots: List<Pair<Int, StrokeBounds>>,
        consumedDots: BooleanArray
    ): List<LoopSpan> {
        val loops = mutableListOf<LoopSpan>()
        val n = pts.size
        val closeThresh = max(6f, 0.22f * u)
        var i = 0
        while (i < n - 6) {
            var bestJ = -1
            var bestDist = Float.POSITIVE_INFINITY
            val maxSpanIdx = min(n - 1, i + (3.6f * u / max(3f, u * 0.045f)).toInt() + 12)

            for (j in (i + 5)..maxSpanIdx) {
                // Check direct segment intersection or tight proximity closure
                val d = pts[i].distanceTo(pts[j])
                val intersects = i + 2 < j - 1 &&
                    segmentsIntersect(pts[i], pts[i + 1], pts[j - 1], pts[j])
                if (intersects || d < closeThresh) {
                    val sub = pts.subList(i, j + 1)
                    val len = polylineLength(sub)
                    val turn = abs(totalSignedTurningDeg(sub))
                    if (len in (0.18f * u)..(3.8f * u) && turn >= 225f) {
                        val effDist = if (intersects) 0f else d
                        if (effDist < bestDist) {
                            bestDist = effDist
                            bestJ = j
                            if (intersects) break
                        }
                    }
                }
            }

            if (bestJ != -1) {
                val loopPts = pts.subList(i, bestJ + 1)
                val bounds = RawStroke(loopPts).boundingBox
                val hyps = classifyLoopGeometry(loopPts, bounds, u, interiorDots, consumedDots)
                loops.add(LoopSpan(i, bestJ, hyps, bounds))
                i = bestJ + 1
            } else {
                i++
            }
        }
        return loops
    }

    private fun classifyLoopGeometry(
        loopPts: List<StrokePoint>,
        bounds: StrokeBounds,
        u: Float,
        interiorDots: List<Pair<Int, StrokeBounds>>,
        consumedDots: BooleanArray
    ): List<TokenHypothesis> {
        // Compute principal axis elongation via covariance of loop points
        val cx = bounds.centerX
        val cy = bounds.centerY
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (p in loopPts) {
            val dx = (p.x - cx).toDouble()
            val dy = (p.y - cy).toDouble()
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        val cnt = max(1, loopPts.size).toDouble()
        sxx /= cnt
        syy /= cnt
        sxy /= cnt
        val trace = sxx + syy
        val det = sqrt(max(0.0, (sxx - syy) * (sxx - syy) + 4.0 * sxy * sxy))
        val lambda1 = max(1e-3, (trace + det) * 0.5)
        val lambda2 = max(1e-3, (trace - det) * 0.5)
        // For an ellipse of semi-axes a, b sampled on perimeter, std ~ a / sqrt(2)
        val majorDiam = (2.0 * sqrt(2.0 * lambda1)).toFloat()
        val minorDiam = (2.0 * sqrt(2.0 * lambda2)).toFloat()
        val meanDiam = (majorDiam + minorDiam) * 0.5f
        val aspect = majorDiam / max(4f, minorDiam)

        // Check if an interior dot lies inside this circle -> 'ea' (or 'i')
        var hasInteriorDot = false
        for ((dotIdx, dotBounds) in interiorDots) {
            if (!consumedDots[dotIdx] &&
                isPointInsideBounds(dotBounds.centerX, dotBounds.centerY, bounds, inset = 0f)
            ) {
                consumedDots[dotIdx] = true
                hasInteriorDot = true
            }
        }

        if (hasInteriorDot) {
            return listOf(
                TokenHypothesis("ea", "ea", 0.90f, "large circle with interior dot (ea/ia)"),
                TokenHypothesis("i", "i", 0.72f, "indented/marked circle (long i)"),
                TokenHypothesis("a", "a", 0.35f, "large vowel circle (a)")
            )
        }

        // Check for sharp inward indentation / dimple / inner sub-loop ('i' or 'ie')
        val hasDimple = detectLoopIndentation(loopPts, cx, cy, meanDiam)
        val totalTurn = abs(totalSignedTurningDeg(loopPts))
        if (totalTurn >= 520f && meanDiam >= 0.38f * u) {
            return listOf(
                TokenHypothesis("ie", "ie", 0.86f, "double nested circle (ie/ia)"),
                TokenHypothesis("s-s", "ss", 0.45f, "double loop"),
                TokenHypothesis("a", "a", 0.40f, "large circle")
            )
        }
        if (hasDimple && meanDiam >= 0.34f * u) {
            return listOf(
                TokenHypothesis("i", "i", 0.88f, "indented circle (long i)"),
                TokenHypothesis("a", "a", 0.48f, "large vowel circle (a)"),
                TokenHypothesis("ea", "ea", 0.30f, "ea vowel circle")
            )
        }

        // Check elongated oval loops ('ye' and 'ya')
        if (aspect >= 1.95f) {
            return if (majorDiam < 0.72f * u) {
                listOf(
                    TokenHypothesis("ye", "ye", 0.82f, "small oval loop (ye/-ily/-ally)"),
                    TokenHypothesis("e", "e", 0.62f, "tiny vowel circle (e)")
                )
            } else {
                listOf(
                    TokenHypothesis("ya", "ya", 0.80f, "large oval loop (ya/-ars)"),
                    TokenHypothesis("a", "a", 0.62f, "large vowel circle (a)")
                )
            }
        }

        // Standard circle: tiny 'e' vs large 'a' (threshold ~0.44 * U)
        val ratio = meanDiam / u
        return when {
            ratio < 0.36f -> listOf(
                TokenHypothesis("e", "e", 0.93f, "tiny vowel circle (e/i)"),
                TokenHypothesis("a", "a", 0.18f, "large vowel circle (a)")
            )
            ratio < 0.48f -> {
                // Borderline circle size -> emit strong hypotheses for both 'e' and 'a'
                val eFirst = ratio < 0.43f
                if (eFirst) {
                    listOf(
                        TokenHypothesis("e", "e", 0.76f, "small-medium circle (e)"),
                        TokenHypothesis("a", "a", 0.64f, "medium circle (a)"),
                        TokenHypothesis("i", "i", 0.24f, "long i circle")
                    )
                } else {
                    listOf(
                        TokenHypothesis("a", "a", 0.76f, "medium-large circle (a)"),
                        TokenHypothesis("e", "e", 0.60f, "small circle (e)"),
                        TokenHypothesis("i", "i", 0.30f, "long i circle")
                    )
                }
            }
            else -> listOf(
                TokenHypothesis("a", "a", 0.91f, "large vowel circle (a)"),
                TokenHypothesis("i", "i", 0.32f, "long i circle"),
                TokenHypothesis("e", "e", 0.16f, "small vowel circle (e)")
            )
        }
    }

    private fun detectLoopIndentation(
        pts: List<StrokePoint>,
        cx: Float,
        cy: Float,
        meanDiam: Float
    ): Boolean {
        if (pts.size < 8) return false
        val meanRadius = meanDiam * 0.5f
        // Check if end or start pokes sharply into the interior of the circle, or sharp inward cusp exists
        val endDist = hypot(pts.last().x - cx, pts.last().y - cy)
        if (endDist < meanRadius * 0.42f) return true

        for (i in 2 until pts.size - 2) {
            val turn = abs(turningAngleDeg(pts[i - 2], pts[i], pts[i + 2]))
            val r = hypot(pts[i].x - cx, pts[i].y - cy)
            if (turn > 82f && r < meanRadius * 0.62f) {
                return true
            }
        }
        return false
    }

    /**
     * Splits an open curve slice at:
     *  1. Sharp angle corners (turning angle >= 54 deg)
     *  2. Signed curvature inflections (CW <-> CCW transitions like `f-r` or `s-s` wave)
     *  3. Smooth single-chirality 90-degree quadrant transitions (`p-r`, `b-l`, `k-f`, `g-v`)
     *     while keeping true blends (`tn/tm`, `nt/mt`, `df`, `jnt`, `o`, `u`) intact.
     */
    private fun splitCurveSlice(pts: List<StrokePoint>, u: Float): List<List<StrokePoint>> {
        val totalLen = polylineLength(pts)
        if (pts.size < 8 || totalLen < 0.56f * u) {
            return listOf(pts)
        }

        // Step A: Find sharp corners (cusps) — require genuine local cusp sharpness so smooth hooks
        // ('o', 'u') and sweeping blends ('df', 'jnt') are never split at their curved apex.
        val win = max(2, min(4, pts.size / 6))
        val cornerIndices = mutableListOf<Int>()
        var idx = win
        while (idx < pts.size - win) {
            val turn = abs(turningAngleDeg(pts[idx - win], pts[idx], pts[idx + win]))
            if (turn >= 54f) {
                // Local maximum search within window
                var peakIdx = idx
                var peakTurn = turn
                val searchEnd = min(pts.size - win - 1, idx + win)
                for (k in (idx + 1)..searchEnd) {
                    val kt = abs(turningAngleDeg(pts[k - win], pts[k], pts[k + win]))
                    if (kt > peakTurn) {
                        peakTurn = kt
                        peakIdx = k
                    }
                }
                val localVertexSharpness = abs(turningAngleDeg(pts[peakIdx - 1], pts[peakIdx], pts[peakIdx + 1]))
                val prevCut = cornerIndices.lastOrNull() ?: 0
                if (localVertexSharpness >= 30f &&
                    polylineLength(pts.subList(prevCut, peakIdx + 1)) >= 0.18f * u &&
                    polylineLength(pts.subList(peakIdx, pts.size)) >= 0.18f * u
                ) {
                    cornerIndices.add(peakIdx)
                    idx = peakIdx + win + 1
                    continue
                }
            }
            idx++
        }

        if (cornerIndices.isNotEmpty()) {
            val parts = mutableListOf<List<StrokePoint>>()
            var start = 0
            for (c in cornerIndices) {
                parts.addAll(splitSmoothSegment(pts.subList(start, c + 1), u))
                start = c
            }
            parts.addAll(splitSmoothSegment(pts.subList(start, pts.size), u))
            return parts
        }

        return splitSmoothSegment(pts, u)
    }

    private fun splitSmoothSegment(pts: List<StrokePoint>, u: Float): List<List<StrokePoint>> {
        val len = polylineLength(pts)
        if (pts.size < 8 || len < 0.48f * u) return listOf(pts)

        // Check for S-curve inflection (significant positive camber on one half and negative on the other)
        val w = max(2, pts.size / 5)
        val curvatures = FloatArray(pts.size)
        for (i in w until pts.size - w) {
            curvatures[i] = signedTurningDeg(pts[i - w], pts[i], pts[i + w])
        }

        var maxPos = 0f
        var maxNeg = 0f
        var posIdx = -1
        var negIdx = -1
        for (i in w until pts.size - w) {
            if (curvatures[i] > maxPos) {
                maxPos = curvatures[i]
                posIdx = i
            }
            if (curvatures[i] < maxNeg) {
                maxNeg = curvatures[i]
                negIdx = i
            }
        }

        // Significant inflection (both CW and CCW bends >= 18 deg) -> split at zero crossing between peaks
        if (maxPos >= 18f && maxNeg <= -18f && posIdx != -1 && negIdx != -1) {
            val lo = min(posIdx, negIdx)
            val hi = max(posIdx, negIdx)
            var zeroIdx = (lo + hi) / 2
            var minAbs = Float.POSITIVE_INFINITY
            for (k in lo..hi) {
                if (abs(curvatures[k]) < minAbs) {
                    minAbs = abs(curvatures[k])
                    zeroIdx = k
                }
            }
            val left = pts.subList(0, zeroIdx + 1)
            val right = pts.subList(zeroIdx, pts.size)
            if (polylineLength(left) >= 0.16f * u && polylineLength(right) >= 0.16f * u) {
                return listOf(left, right)
            }
        }

        // Check for smooth quadrant transition between descending and horizontal curves:
        //  - CCW descending -> horizontal (`p/b` -> `r/l`)
        //  - CW horizontal -> descending (`k/g` -> `f/v`)
        // Note: Do NOT split tiny hooks (< 0.58 * u) or full 150+ deg blends (`df` / `jnt`)
        // or horizontal <-> ascending blends (`nt/mt`, `tn/tm`).
        if (len >= 0.68f * u) {
            val kSpan = max(2, pts.size / 5)
            val startAng = mathAngleDeg(pts.first(), pts[kSpan])
            val endAng = mathAngleDeg(pts[pts.size - 1 - kSpan], pts.last())

            val isDescToHoriz = startAng in -165f..-65f && endAng in -30f..28f
            val isHorizToDesc = startAng in -28f..28f && endAng in -165f..-65f

            if (isDescToHoriz || isHorizToDesc) {
                // Split where local tangent crosses -50 degrees
                var bestSplit = pts.size / 2
                var bestDiff = Float.POSITIVE_INFINITY
                for (i in kSpan until pts.size - kSpan) {
                    val localAng = mathAngleDeg(pts[i - kSpan / 2 - 1], pts[i + kSpan / 2 + 1])
                    val diff = abs(localAng - (-50f))
                    if (diff < bestDiff) {
                        bestDiff = diff
                        bestSplit = i
                    }
                }
                val left = pts.subList(0, bestSplit + 1)
                val right = pts.subList(bestSplit, pts.size)
                if (polylineLength(left) >= 0.22f * u && polylineLength(right) >= 0.22f * u) {
                    return listOf(left, right)
                }
            }
        }

        return listOf(pts)
    }

    /**
     * Classifies a single open primitive curve/line segment into ranked Gregg DJS tokens.
     *
     * Screen coordinate convention:
     *  - `angleDeg = atan2(-(end.y - start.y), end.x - start.x)` in [-180, 180]:
     *      0 deg   = East (horizontal right: n, m, mn, k, g, r, l, o, u)
     *     +52 deg  = North-East (upward slant: t, d, td, th, tn, tm, nt, mt)
     *    -120 deg  = South-West (downward cursive slant: sh, ch, j, s, p, b, f, v)
     *     -32 deg  = South-East (downward-right nasal slant: ng, nk)
     *  - `signedCamberRatio`:
     *     > 0 (Clockwise / Right-motion): k, g, s1, f, v, th1, tn, tm, df, u-hook
     *     < 0 (Counter-clockwise / Left-motion): r, l, rd, ld, s2, p, b, th2, nt, mt, jnt, o-hook
     */
    private fun classifyCurvePrimitive(
        pts: List<StrokePoint>,
        u: Float
    ): List<TokenHypothesis> {
        if (pts.size < 2) {
            return listOf(TokenHypothesis("h", "h", 0.85f, "dot"))
        }
        val start = pts.first()
        val end = pts.last()
        val arcLen = polylineLength(pts)
        val chord = max(1f, start.distanceTo(end))
        val normLen = arcLen / u
        val angle = mathAngleDeg(start, end)
        val camber = computeSignedCamberRatio(pts) // signed max perpendicular offset / chord
        val absCamber = abs(camber)
        val arcToChord = arcLen / chord

        // 1. Deep compact hooks ('o' vs 'u') and large 150-deg sweeping blends ('df' vs 'jnt')
        if (arcToChord >= 1.32f || absCamber >= 0.34f) {
            if (normLen < 0.64f) {
                return if (camber < 0f) {
                    // Concave upward trough (U-shape) -> 'o' hook
                    listOf(
                        TokenHypothesis("o", "o", 0.90f, "o-hook (upward opening)"),
                        TokenHypothesis("r", "r", 0.42f, "short r curve"),
                        TokenHypothesis("s", "s2", 0.25f, "left s")
                    )
                } else {
                    // Convex upward arch (n-shape) -> 'u' (oo) hook
                    listOf(
                        TokenHypothesis("u", "u", 0.90f, "oo-hook (downward opening)"),
                        TokenHypothesis("k", "k", 0.42f, "short k curve"),
                        TokenHypothesis("s", "s1", 0.25f, "comma s")
                    )
                }
            } else if (arcToChord >= 1.48f || absCamber >= 0.45f) {
                // Large sweeping half-oval blend: 'df' (CW arch) vs 'jnt' (CCW scoop)
                return if (camber > 0f) {
                    listOf(
                        TokenHypothesis("df", "df", 0.86f, "def/dev/div blend"),
                        TokenHypothesis("tn", "tn", 0.48f, "ten/den blend"),
                        TokenHypothesis("u", "u", 0.30f, "large oo-hook")
                    )
                } else {
                    listOf(
                        TokenHypothesis("jnt", "jnt", 0.86f, "gent/pend blend"),
                        TokenHypothesis("nt", "nt", 0.48f, "nt/nd blend"),
                        TokenHypothesis("o", "o", 0.30f, "large o-hook")
                    )
                }
            }
        }

        val isStraight = absCamber < 0.105f && arcToChord < 1.07f

        // 2. Straight lines (or near-straight strokes)
        if (isStraight) {
            return classifyStraightLine(angle, normLen, camber)
        }

        // 3. Curved strokes by directional sector & camber sign
        return when {
            // Sector A: Horizontal Eastward curves (-26 deg .. +26 deg) -> k/g vs r/l/rd/ld
            angle in -26f..26f -> classifyHorizontalCurve(normLen, camber, pts)

            // Sector B: Ascending North-East curves (+26 deg .. +85 deg) -> th vs tn/tm vs nt/mt
            angle in 26f..85f -> classifyAscendingCurve(normLen, camber)

            // Sector C: Descending curves (-168 deg .. -48 deg) -> s vs p/b vs f/v
            angle in -168f..-48f -> classifyDescendingCurve(normLen, camber, angle)

            // Sector D: Downward-Right (-48 deg .. -26 deg) -> ng/nk or tilted r/k
            angle in -48f..-26f -> {
                val hyps = mutableListOf<TokenHypothesis>()
                if (normLen < 0.95f) {
                    hyps.add(TokenHypothesis("ng", "ng", 0.72f, "ng downward slant"))
                } else {
                    hyps.add(TokenHypothesis("nk", "nk", 0.74f, "nk downward slant"))
                }
                hyps.addAll(classifyHorizontalCurve(normLen, camber, pts).map {
                    it.copy(probability = it.probability * 0.7f)
                })
                hyps
            }

            else -> classifyStraightLine(angle, normLen, camber)
        }
    }

    private fun classifyStraightLine(
        angle: Float,
        normLen: Float,
        camber: Float
    ): List<TokenHypothesis> {
        return when {
            // Horizontal right: n (short), m (medium), mn (long blend)
            angle in -20f..22f -> {
                val main = when {
                    normLen < 0.78f -> listOf(
                        TokenHypothesis("n", "n", 0.90f, "short horizontal (n)"),
                        TokenHypothesis("m", "m", 0.35f, "medium horizontal (m)")
                    )
                    normLen < 1.62f -> listOf(
                        TokenHypothesis("m", "m", 0.89f, "medium horizontal (m)"),
                        TokenHypothesis("n", "n", 0.36f, "short horizontal (n)"),
                        TokenHypothesis("mn", "mn", 0.34f, "men/mem blend")
                    )
                    else -> listOf(
                        TokenHypothesis("mn", "mn", 0.88f, "long horizontal (men/mem)"),
                        TokenHypothesis("m", "m", 0.48f, "medium horizontal (m)")
                    )
                }
                // Add slight curve fallback in case user wrote a flat k/r
                val curveFallback = if (camber >= 0f) {
                    TokenHypothesis(if (normLen < 1.0f) "k" else "g", if (normLen < 1.0f) "k" else "g", 0.24f, "flat k/g")
                } else {
                    TokenHypothesis(if (normLen < 1.0f) "r" else "l", if (normLen < 1.0f) "r" else "l", 0.24f, "flat r/l")
                }
                main + curveFallback
            }

            // Upward-right slant: t (short), d (medium), td (long blend)
            angle in 22f..85f -> {
                val main = when {
                    normLen < 0.74f -> listOf(
                        TokenHypothesis("t", "t", 0.90f, "short upward slant (t)"),
                        TokenHypothesis("d", "d", 0.34f, "medium upward slant (d)"),
                        TokenHypothesis("th", if (camber >= 0f) "th1" else "th2", 0.28f, "flat th")
                    )
                    normLen < 1.52f -> listOf(
                        TokenHypothesis("d", "d", 0.89f, "medium upward slant (d)"),
                        TokenHypothesis("t", "t", 0.35f, "short upward slant (t)"),
                        TokenHypothesis("td", "td", 0.34f, "ted/ded blend")
                    )
                    else -> listOf(
                        TokenHypothesis("td", "td", 0.88f, "long upward slant (ted/ded)"),
                        TokenHypothesis("d", "d", 0.46f, "medium upward slant (d)")
                    )
                }
                main
            }

            // Downward-right slant: ng (short), nk (long)
            angle in -58f..-20f -> {
                if (normLen < 0.95f) {
                    listOf(
                        TokenHypothesis("ng", "ng", 0.88f, "short down-right slant (ng)"),
                        TokenHypothesis("nk", "nk", 0.38f, "long down-right slant (nk)"),
                        TokenHypothesis("n", "n", 0.30f, "slanted n")
                    )
                } else {
                    listOf(
                        TokenHypothesis("nk", "nk", 0.88f, "long down-right slant (nk)"),
                        TokenHypothesis("ng", "ng", 0.40f, "short down-right slant (ng)"),
                        TokenHypothesis("m", "m", 0.28f, "slanted m")
                    )
                }
            }

            // Downward / Downward-left cursive slant: sh (short), ch (medium), j (long)
            angle in -165f..-58f -> {
                val main = when {
                    normLen < 0.62f -> listOf(
                        TokenHypothesis("sh", "sh", 0.89f, "short downward straight (sh)"),
                        TokenHypothesis("s", if (camber >= 0f) "s1" else "s2", 0.42f, "straightened s"),
                        TokenHypothesis("ch", "ch", 0.34f, "medium downward straight (ch)")
                    )
                    normLen < 1.26f -> listOf(
                        TokenHypothesis("ch", "ch", 0.88f, "medium downward straight (ch)"),
                        TokenHypothesis("sh", "sh", 0.35f, "short downward straight (sh)"),
                        TokenHypothesis("j", "j", 0.35f, "long downward straight (j)"),
                        TokenHypothesis(if (camber >= 0f) "f" else "p", if (camber >= 0f) "f" else "p", 0.26f, "flat f/p")
                    )
                    else -> listOf(
                        TokenHypothesis("j", "j", 0.89f, "long downward straight (j)"),
                        TokenHypothesis("ch", "ch", 0.38f, "medium downward straight (ch)"),
                        TokenHypothesis(if (camber >= 0f) "v" else "b", if (camber >= 0f) "v" else "b", 0.26f, "flat v/b")
                    )
                }
                main
            }

            else -> listOf(TokenHypothesis("n", "n", 0.50f, "fallback stroke"))
        }
    }

    private fun classifyHorizontalCurve(
        normLen: Float,
        camber: Float,
        pts: List<StrokePoint>
    ): List<TokenHypothesis> {
        return if (camber > 0f) {
            // Convex upward arch (CW): k (short), g (long), or wide u-hook if very short
            when {
                normLen < 0.44f -> listOf(
                    TokenHypothesis("u", "u", 0.78f, "compact arch (oo-hook)"),
                    TokenHypothesis("k", "k", 0.72f, "very short arch (k)")
                )
                normLen < 1.04f -> listOf(
                    TokenHypothesis("k", "k", 0.90f, "short horizontal arch (k)"),
                    TokenHypothesis("g", "g", 0.36f, "long horizontal arch (g)")
                )
                else -> listOf(
                    TokenHypothesis("g", "g", 0.90f, "long horizontal arch (gay)"),
                    TokenHypothesis("k", "k", 0.36f, "short horizontal arch (k)")
                )
            }
        } else {
            // Concave upward saucer (CCW): r (short), l (long), rd / ld if tail rises significantly
            val kSpan = max(1, pts.size / 4)
            val endRiseAngle = mathAngleDeg(pts[pts.size - 1 - kSpan], pts.last())
            val hasRaisedTail = endRiseAngle >= 34f && pts.last().y < pts.first().y - 0.12f * referenceUnitPx

            when {
                normLen < 0.44f -> listOf(
                    TokenHypothesis("o", "o", 0.78f, "compact trough (o-hook)"),
                    TokenHypothesis("r", "r", 0.72f, "very short saucer (r)")
                )
                normLen < 1.04f -> {
                    if (hasRaisedTail) {
                        listOf(
                            TokenHypothesis("rd", "rd", 0.84f, "r with raised end (rd blend)"),
                            TokenHypothesis("r", "r", 0.70f, "short saucer (r)")
                        )
                    } else {
                        listOf(
                            TokenHypothesis("r", "r", 0.90f, "short horizontal saucer (r)"),
                            TokenHypothesis("l", "l", 0.35f, "long horizontal saucer (l)"),
                            TokenHypothesis("rd", "rd", 0.24f, "rd blend")
                        )
                    }
                }
                else -> {
                    if (hasRaisedTail && normLen >= 1.25f) {
                        listOf(
                            TokenHypothesis("ld", "ld", 0.86f, "l with raised end (ld blend)"),
                            TokenHypothesis("l", "l", 0.72f, "long saucer (l)")
                        )
                    } else {
                        listOf(
                            TokenHypothesis("l", "l", 0.90f, "long horizontal saucer (l)"),
                            TokenHypothesis("r", "r", 0.34f, "short horizontal saucer (r)"),
                            TokenHypothesis("ld", "ld", 0.28f, "ld blend")
                        )
                    }
                }
            }
        }
    }

    private fun classifyAscendingCurve(
        normLen: Float,
        camber: Float
    ): List<TokenHypothesis> {
        return if (camber > 0f) {
            // Clockwise ascending curve (bulges up-left): th1 (tiny), tn (medium), tm (long)
            when {
                normLen < 0.68f -> listOf(
                    TokenHypothesis("th", "th1", 0.89f, "short over-th curve"),
                    TokenHypothesis("t", "t", 0.38f, "curved t"),
                    TokenHypothesis("tn", "tn", 0.30f, "short ten/den blend")
                )
                normLen < 1.36f -> listOf(
                    TokenHypothesis("tn", "tn", 0.89f, "medium CW ascending blend (ten/den)"),
                    TokenHypothesis("tm", "tm", 0.38f, "long CW ascending blend (tem/dem)"),
                    TokenHypothesis("th", "th1", 0.32f, "large over-th"),
                    TokenHypothesis("d", "d", 0.26f, "curved d")
                )
                else -> listOf(
                    TokenHypothesis("tm", "tm", 0.89f, "long CW ascending blend (tem/dem)"),
                    TokenHypothesis("tn", "tn", 0.44f, "medium CW ascending blend (ten/den)")
                )
            }
        } else {
            // Counter-clockwise ascending curve (bulges down-right): th2 (tiny), nt (medium), mt (long)
            when {
                normLen < 0.68f -> listOf(
                    TokenHypothesis("th", "th2", 0.88f, "short under-th curve"),
                    TokenHypothesis("nt", "nt", 0.40f, "short nt/nd blend"),
                    TokenHypothesis("t", "t", 0.34f, "curved t")
                )
                normLen < 1.36f -> listOf(
                    TokenHypothesis("nt", "nt", 0.89f, "medium CCW ascending blend (nt/nd)"),
                    TokenHypothesis("mt", "mt", 0.38f, "long CCW ascending blend (mt/md)"),
                    TokenHypothesis("rd", "rd", 0.32f, "rising rd blend"),
                    TokenHypothesis("th", "th2", 0.28f, "under-th")
                )
                else -> listOf(
                    TokenHypothesis("mt", "mt", 0.89f, "long CCW ascending blend (mt/md)"),
                    TokenHypothesis("nt", "nt", 0.44f, "medium CCW ascending blend (nt/nd)"),
                    TokenHypothesis("ld", "ld", 0.34f, "rising ld blend")
                )
            }
        }
    }

    private fun classifyDescendingCurve(
        normLen: Float,
        camber: Float,
        angle: Float
    ): List<TokenHypothesis> {
        return if (camber > 0f) {
            // Clockwise / Right-motion ')' curve: s1 (tiny; or x if forward-tilted), f (medium), v (long)
            when {
                normLen < 0.58f -> {
                    val isTiltedX = angle > -85f // slanted down-right instead of down-left
                    if (isTiltedX) {
                        listOf(
                            TokenHypothesis("x", "x1", 0.84f, "inclined s (x)"),
                            TokenHypothesis("s", "s1", 0.78f, "comma s (s1)"),
                            TokenHypothesis("f", "f", 0.28f, "short f")
                        )
                    } else {
                        listOf(
                            TokenHypothesis("s", "s1", 0.90f, "tiny right-motion curve (comma s)"),
                            TokenHypothesis("f", "f", 0.34f, "medium right-motion curve (f)"),
                            TokenHypothesis("x", "x1", 0.24f, "inclined s (x)")
                        )
                    }
                }
                normLen < 1.24f -> listOf(
                    TokenHypothesis("f", "f", 0.90f, "medium right-motion curve (f)"),
                    TokenHypothesis("v", "v", 0.36f, "long right-motion curve (v)"),
                    TokenHypothesis("s", "s1", 0.28f, "large comma s")
                )
                else -> listOf(
                    TokenHypothesis("v", "v", 0.90f, "long right-motion curve (v)"),
                    TokenHypothesis("f", "f", 0.38f, "medium right-motion curve (f)")
                )
            }
        } else {
            // Counter-clockwise / Left-motion '(' curve: s2 (tiny), p (medium), b (long)
            when {
                normLen < 0.58f -> {
                    val isTiltedX = angle > -85f
                    if (isTiltedX) {
                        listOf(
                            TokenHypothesis("x", "x2", 0.82f, "inclined left s (x)"),
                            TokenHypothesis("s", "s2", 0.78f, "left s (s2)"),
                            TokenHypothesis("p", "p", 0.28f, "short p")
                        )
                    } else {
                        listOf(
                            TokenHypothesis("s", "s2", 0.90f, "tiny left-motion curve (left s)"),
                            TokenHypothesis("p", "p", 0.34f, "medium left-motion curve (p)"),
                            TokenHypothesis("x", "x2", 0.22f, "inclined s (x)")
                        )
                    }
                }
                normLen < 1.24f -> listOf(
                    TokenHypothesis("p", "p", 0.90f, "medium left-motion curve (p)"),
                    TokenHypothesis("b", "b", 0.36f, "long left-motion curve (b)"),
                    TokenHypothesis("s", "s2", 0.28f, "large left s")
                )
                else -> listOf(
                    TokenHypothesis("b", "b", 0.90f, "long left-motion curve (b)"),
                    TokenHypothesis("p", "p", 0.38f, "medium left-motion curve (p)")
                )
            }
        }
    }

    /**
     * Beam search expansion over the segment lattice to produce top whole-outline GST strings.
     */
    private fun expandLatticeBeam(
        lattice: List<List<TokenHypothesis>>,
        baselinePosition: BaselinePosition,
        maxHypotheses: Int
    ): List<OutlineHypothesis> {
        if (lattice.isEmpty()) return emptyList()

        data class BeamState(
            val canonParts: List<String>,
            val varParts: List<String>,
            val logProb: Float,
            val desc: List<String>
        )

        var beam = listOf(BeamState(emptyList(), emptyList(), 0f, emptyList()))
        val beamWidth = 20

        for (slot in lattice) {
            val nextBeam = ArrayList<BeamState>(beam.size * slot.size)
            for (state in beam) {
                for (hyp in slot.take(4)) {
                    val p = max(0.02f, hyp.probability)
                    val lp = state.logProb + kotlin.math.ln(p)
                    nextBeam.add(
                        BeamState(
                            canonParts = state.canonParts + hyp.token,
                            varParts = state.varParts + hyp.variantToken,
                            logProb = lp,
                            desc = if (hyp.token == "-" || hyp.token == "/") state.desc
                            else state.desc + "${hyp.variantToken} (${hyp.description})"
                        )
                    )
                }
            }
            nextBeam.sortByDescending { it.logProb }
            beam = nextBeam.take(beamWidth)
        }

        val prefixMarker = if (baselinePosition == BaselinePosition.ABOVE_LINE) "^" else ""
        val dedup = LinkedHashMap<String, OutlineHypothesis>()
        val tokenSlotCount = max(1, lattice.count { slot ->
            val first = slot.firstOrNull()?.token
            first != "-" && first != "/" && first != "-/-"
        })

        for (state in beam) {
            val canonRaw = buildGstString(state.canonParts)
            val varRaw = prefixMarker + buildGstString(state.varParts)
            if (canonRaw.isEmpty()) continue
            val geomMeanProb = kotlin.math.exp((state.logProb / tokenSlotCount).toDouble()).toFloat()
                .coerceIn(0.01f, 1.0f)

            val key = "$canonRaw|$varRaw"
            if (!dedup.containsKey(key)) {
                dedup[key] = OutlineHypothesis(
                    canonicalGst = canonRaw,
                    variantGst = varRaw,
                    confidence = geomMeanProb,
                    baselinePosition = baselinePosition,
                    segmentBreakdown = state.desc
                )
            }
            if (dedup.size >= maxHypotheses) break
        }

        return dedup.values.toList()
    }

    private fun buildGstString(parts: List<String>): String {
        val sb = StringBuilder()
        for (part in parts) {
            when (part) {
                "-", "/", "-/-" -> {
                    // Avoid duplicate or dangling separators
                    if (sb.isNotEmpty() && sb.last() != '-' && sb.last() != '/') {
                        sb.append(part)
                    }
                }
                else -> {
                    if (sb.isNotEmpty() && sb.last() != '-' && sb.last() != '/') {
                        sb.append('-')
                    }
                    sb.append(part)
                }
            }
        }
        return sb.toString().trim('-', '/')
    }

    // ---- Low-level Geometry Helpers ----

    private fun resampleEquidistant(points: List<StrokePoint>, step: Float): List<StrokePoint> {
        if (points.size < 2) return points
        val out = ArrayList<StrokePoint>()
        out.add(points.first())
        var carry = 0f
        var prev = points.first()

        for (i in 1 until points.size) {
            var curr = points[i]
            var d = prev.distanceTo(curr)
            while (carry + d >= step) {
                val t = (step - carry) / max(1e-4f, d)
                val nx = prev.x + t * (curr.x - prev.x)
                val ny = prev.y + t * (curr.y - prev.y)
                val nt = prev.timestampMs + (t * (curr.timestampMs - prev.timestampMs)).toLong()
                val interp = StrokePoint(nx, ny, nt)
                out.add(interp)
                prev = interp
                d = prev.distanceTo(curr)
                carry = 0f
            }
            carry += d
            prev = curr
        }
        if (out.last().distanceTo(points.last()) > step * 0.25f) {
            out.add(points.last())
        }
        return out
    }

    private fun smoothPointsPreservingCorners(pts: List<StrokePoint>): List<StrokePoint> {
        if (pts.size < 5) return pts
        val out = ArrayList<StrokePoint>(pts.size)
        out.add(pts.first())
        for (i in 1 until pts.size - 1) {
            val turn = if (i >= 2 && i < pts.size - 2) {
                abs(turningAngleDeg(pts[i - 2], pts[i], pts[i + 2]))
            } else 0f
            if (turn >= 52f) {
                // Keep sharp corner crisp!
                out.add(pts[i])
            } else {
                val sx = 0.22f * pts[i - 1].x + 0.56f * pts[i].x + 0.22f * pts[i + 1].x
                val sy = 0.22f * pts[i - 1].y + 0.56f * pts[i].y + 0.22f * pts[i + 1].y
                out.add(StrokePoint(sx, sy, pts[i].timestampMs, pts[i].pressure))
            }
        }
        out.add(pts.last())
        return out
    }

    private fun polylineLength(pts: List<StrokePoint>): Float {
        var len = 0f
        for (i in 1 until pts.size) {
            len += pts[i - 1].distanceTo(pts[i])
        }
        return len
    }

    /**
     * Math angle in degrees [-180, +180] where 0 = East (+X), +90 = North (-Y), -90 = South (+Y).
     */
    private fun mathAngleDeg(a: StrokePoint, b: StrokePoint): Float {
        return (atan2(-(b.y - a.y).toDouble(), (b.x - a.x).toDouble()) * 180.0 / PI).toFloat()
    }

    /**
     * Signed turning angle in math coordinates: > 0 means CCW left turn, < 0 means CW right turn.
     */
    private fun signedTurningDeg(a: StrokePoint, b: StrokePoint, c: StrokePoint): Float {
        val a1 = mathAngleDeg(a, b)
        val a2 = mathAngleDeg(b, c)
        var diff = a2 - a1
        while (diff <= -180f) diff += 360f
        while (diff > 180f) diff -= 360f
        return diff
    }

    private fun turningAngleDeg(a: StrokePoint, b: StrokePoint, c: StrokePoint): Float =
        signedTurningDeg(a, b, c)

    private fun totalSignedTurningDeg(pts: List<StrokePoint>): Float {
        if (pts.size < 3) return 0f
        var sum = 0f
        for (i in 1 until pts.size - 1) {
            sum += signedTurningDeg(pts[i - 1], pts[i], pts[i + 1])
        }
        return sum
    }

    /**
     * Computes signed perpendicular camber divided by chord length.
     * Using screen normal `n_cw = (uy, -ux)`:
     *  - `> 0`: Clockwise / Right-motion bulge (k, g, s1, f, v, th1, tn, tm, df, u-hook)
     *  - `< 0`: Counter-clockwise / Left-motion bulge (r, l, s2, p, b, th2, nt, mt, jnt, o-hook)
     */
    private fun computeSignedCamberRatio(pts: List<StrokePoint>): Float {
        if (pts.size < 3) return 0f
        val start = pts.first()
        val end = pts.last()
        val dx = end.x - start.x
        val dy = end.y - start.y
        val chord = hypot(dx, dy)
        if (chord < 3f) return 0f

        val ux = dx / chord
        val uy = dy / chord
        // Normal pointing to the clockwise bulge side in screen coords (+X right, +Y down)
        val nx = uy
        val ny = -ux

        var maxPos = 0f
        var maxNeg = 0f
        for (i in 1 until pts.size - 1) {
            val px = pts[i].x - start.x
            val py = pts[i].y - start.y
            val proj = px * nx + py * ny
            if (proj > maxPos) maxPos = proj
            if (proj < maxNeg) maxNeg = proj
        }
        return if (maxPos >= abs(maxNeg)) {
            maxPos / chord
        } else {
            maxNeg / chord
        }
    }

    private fun isPointInsideBounds(
        x: Float,
        y: Float,
        bounds: StrokeBounds,
        inset: Float
    ): Boolean {
        return x >= bounds.left + inset &&
            x <= bounds.right - inset &&
            y >= bounds.top + inset &&
            y <= bounds.bottom - inset
    }

    private fun strokesIntersect(a: RawStroke, b: RawStroke): Boolean {
        val ab = a.boundingBox
        val bb = b.boundingBox
        if (ab.right < bb.left || bb.right < ab.left || ab.bottom < bb.top || bb.bottom < ab.top) {
            return false
        }
        val pa = a.points
        val pb = b.points
        val stepA = max(1, pa.size / 40)
        val stepB = max(1, pb.size / 40)
        var i = 0
        while (i < pa.size - stepA) {
            var j = 0
            while (j < pb.size - stepB) {
                if (segmentsIntersect(pa[i], pa[i + stepA], pb[j], pb[j + stepB])) {
                    return true
                }
                j += stepB
            }
            i += stepA
        }
        return false
    }

    private fun segmentsIntersect(
        p1: StrokePoint,
        p2: StrokePoint,
        q1: StrokePoint,
        q2: StrokePoint
    ): Boolean {
        fun ccw(a: StrokePoint, b: StrokePoint, c: StrokePoint): Float =
            (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

        val d1 = ccw(p1, p2, q1)
        val d2 = ccw(p1, p2, q2)
        val d3 = ccw(q1, q2, p1)
        val d4 = ccw(q1, q2, p2)
        return ((d1 > 0f && d2 < 0f) || (d1 < 0f && d2 > 0f)) &&
            ((d3 > 0f && d4 < 0f) || (d3 < 0f && d4 > 0f))
    }
}
