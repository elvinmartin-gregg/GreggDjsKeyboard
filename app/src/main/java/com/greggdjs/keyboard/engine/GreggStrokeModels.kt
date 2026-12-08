package com.greggdjs.keyboard.engine

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Core geometric and symbolic models for Gregg Shorthand (Diamond Jubilee Series)
 * stroke capture, segmentation, dictionary matching, and analytical decoding.
 */
data class StrokePoint(
    val x: Float,
    val y: Float,
    val timestampMs: Long = 0L,
    val pressure: Float = 1.0f
) {
    fun distanceTo(other: StrokePoint): Float = hypot(other.x - x, other.y - y)
}

data class RawStroke(
    val points: List<StrokePoint>
) {
    val boundingBox: StrokeBounds by lazy {
        if (points.isEmpty()) {
            StrokeBounds(0f, 0f, 0f, 0f)
        } else {
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (p in points) {
                minX = min(minX, p.x)
                minY = min(minY, p.y)
                maxX = max(maxX, p.x)
                maxY = max(maxY, p.y)
            }
            StrokeBounds(minX, minY, maxX, maxY)
        }
    }

    val arcLength: Float by lazy {
        var sum = 0f
        for (i in 1 until points.size) {
            sum += points[i - 1].distanceTo(points[i])
        }
        sum
    }
}

data class StrokeBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = max(0f, right - left)
    val height: Float get() = max(0f, bottom - top)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val diagonal: Float get() = hypot(width, height)
}

/**
 * Position of an outline relative to the Gregg writing baseline.
 * Diamond Jubilee uses baseline elevation to distinguish key brief forms
 * (e.g., `o` on line = "of", `o` above line = "over"; `u` above line = "under";
 * raised dot = "thank" vs baseline dot = "a/an").
 */
enum class BaselinePosition {
    ABOVE_LINE,
    ON_LINE,
    BELOW_LINE
}

/**
 * Single stroke hypothesis for one segmented primitive inside a shorthand outline.
 */
data class TokenHypothesis(
    val token: String,          // Canonical GST token (e.g., "k", "a", "t", "tn", "sh", "/")
    val variantToken: String,   // Directional/chirality-specific token (e.g., "s1", "s2", "th1")
    val probability: Float,     // Confidence in [0, 1]
    val description: String = ""
)

/**
 * Ranked whole-outline GST hypothesis emitted by the geometric beam decoder.
 */
data class OutlineHypothesis(
    val canonicalGst: String,       // e.g. "k-a-t" or "a-b/l" or "k-/-t"
    val variantGst: String,         // e.g. "k-a-s2" or "^o"
    val confidence: Float,          // Geometric confidence [0, 1]
    val baselinePosition: BaselinePosition,
    val segmentBreakdown: List<String> = emptyList()
)

enum class CandidateSource(val badge: String) {
    BRIEF_FORM("DJS Brief"),
    PHRASE("DJS Phrase"),
    DICTIONARY_EXACT("DJS Dict"),
    DICTIONARY_FUZZY("DJS Fuzzy"),
    ANALYTICAL_RULE("Analytical"),
    ANALYTICAL_PHRASE("Analytical Phrase")
}

/**
 * Final ranked word or phrase candidate surfaced to the Gboard-style suggestion strip.
 */
data class RecognitionCandidate(
    val text: String,
    val matchedGst: String,
    val score: Float,
    val source: CandidateSource,
    val explanation: String = ""
)

/**
 * Complete result of recognizing a multi-stroke Gregg DJS input on the canvas.
 */
data class RecognitionResult(
    val candidates: List<RecognitionCandidate>,
    val outlineHypotheses: List<OutlineHypothesis>,
    val primaryGst: String
)
