package com.greggdjs.keyboard.engine

/**
 * Unified Dual-Engine Gregg Shorthand (Diamond Jubilee Series) Recognizer.
 *
 * Combines:
 *  1. [GreggStrokeAnalyzer]: 2D cursive vector segmentation & N-best GST outline beam
 *  2. [DjsDictionaryRepository]: Full 35,828-outline in-memory Diamond Jubilee Dictionary (exact + fuzzy)
 *  3. [DjsAnalyticalDecoder]: Analytical decoding from Diamond Jubilee Student's Manual rules
 *     (brief-form derivatives, joined/disjoined prefixes & suffixes, intersections, phonetic skeletons,
 *      Viterbi phrasing, and out-of-vocabulary phonetic synthesis).
 */
class GreggRecognitionEngine(
    val dictionary: DjsDictionaryRepository,
    val strokeAnalyzer: GreggStrokeAnalyzer = GreggStrokeAnalyzer(),
    val analyticalDecoder: DjsAnalyticalDecoder = DjsAnalyticalDecoder(dictionary)
) {

    enum class ShiftState {
        LOWER,
        SHIFT_ONCE,
        CAPS_LOCK
    }

    /**
     * Recognizes raw touch/stylus strokes from the handwriting pad.
     */
    fun recognizeStrokes(
        strokes: List<RawStroke>,
        baselineY: Float = -1f,
        unitOverride: Float? = null,
        shiftState: ShiftState = ShiftState.LOWER,
        maxCandidates: Int = 12
    ): RecognitionResult {
        val hypotheses = strokeAnalyzer.analyze(
            strokes = strokes,
            baselineY = baselineY,
            unitOverride = unitOverride
        )
        if (hypotheses.isEmpty()) {
            return RecognitionResult(emptyList(), emptyList(), "")
        }
        return recognizeFromHypotheses(hypotheses, shiftState, maxCandidates)
    }

    /**
     * Directly decodes a GST outline string (useful for testing & Dictionary/Analytical Inspector).
     */
    fun recognizeGstDirect(
        gst: String,
        baselinePosition: BaselinePosition = BaselinePosition.ON_LINE,
        shiftState: ShiftState = ShiftState.LOWER,
        maxCandidates: Int = 12
    ): RecognitionResult {
        val clean = DjsDictionaryRepository.normalizeCanonicalQuery(gst)
        val hyp = OutlineHypothesis(
            canonicalGst = clean,
            variantGst = gst.trim(),
            confidence = 1.0f,
            baselinePosition = baselinePosition,
            segmentBreakdown = listOf(gst.trim())
        )
        return recognizeFromHypotheses(listOf(hyp), shiftState, maxCandidates)
    }

    fun recognizeFromHypotheses(
        hypotheses: List<OutlineHypothesis>,
        shiftState: ShiftState = ShiftState.LOWER,
        maxCandidates: Int = 12
    ): RecognitionResult {
        val merged = LinkedHashMap<String, RecognitionCandidate>(24)

        fun upsert(cand: RecognitionCandidate) {
            val formattedText = applyShiftCasing(cand.text, shiftState)
            val key = formattedText.lowercase()
            val existing = merged[key]
            if (existing == null) {
                merged[key] = cand.copy(text = formattedText)
            } else if (cand.score > existing.score) {
                merged[key] = cand.copy(text = formattedText)
            } else if (existing.source != CandidateSource.ANALYTICAL_RULE &&
                cand.source == CandidateSource.ANALYTICAL_RULE
            ) {
                // Dual confirmation bonus when both DJS Dictionary and Analytical Rules agree!
                merged[key] = existing.copy(
                    score = existing.score + 4.5f,
                    explanation = "${existing.explanation} • Verified by ${cand.explanation}"
                )
            }
        }

        // Pass 1: Exact in-memory Diamond Jubilee Dictionary & Brief Form lookup across the outline beam
        for ((idx, hyp) in hypotheses.withIndex()) {
            val rankDecay = 1.0f - (idx * 0.045f).coerceAtMost(0.38f)
            val geomWeight = (0.50f + 0.50f * hyp.confidence) * rankDecay
            val exactHits = dictionary.lookupExact(
                canonicalGst = hyp.canonicalGst,
                variantGst = hyp.variantGst,
                baselinePosition = hyp.baselinePosition
            )
            for (hit in exactHits.take(8)) {
                upsert(hit.copy(score = hit.score * geomWeight))
            }
        }

        // Pass 2: Analytical Diamond Jubilee Manual Rules Decoder on top outline hypotheses
        for ((idx, hyp) in hypotheses.take(5).withIndex()) {
            val rankDecay = 1.0f - (idx * 0.07f)
            val geomWeight = (0.52f + 0.48f * hyp.confidence) * rankDecay
            val analyticalHits = analyticalDecoder.decodeAnalytically(
                canonicalGst = hyp.canonicalGst,
                baselinePosition = hyp.baselinePosition,
                limit = 8
            )
            for (hit in analyticalHits) {
                upsert(hit.copy(score = hit.score * geomWeight))
            }
        }

        // Pass 3: Gregg-weighted Fuzzy Dictionary Lookup if exact matches are sparse or ambiguous
        if (merged.size < 6) {
            for ((idx, hyp) in hypotheses.take(2).withIndex()) {
                val rankDecay = if (idx == 0) 0.92f else 0.80f
                val fuzzyHits = dictionary.lookupFuzzy(
                    canonicalGst = hyp.canonicalGst,
                    maxEditCost = 0.85f,
                    limit = 8
                )
                for (hit in fuzzyHits) {
                    upsert(hit.copy(score = hit.score * hyp.confidence * rankDecay))
                }
            }
        }

        val sorted = merged.values
            .sortedByDescending { it.score }
            .take(maxCandidates)

        return RecognitionResult(
            candidates = sorted,
            outlineHypotheses = hypotheses,
            primaryGst = hypotheses.first().variantGst.ifEmpty { hypotheses.first().canonicalGst }
        )
    }

    private fun applyShiftCasing(word: String, shiftState: ShiftState): String {
        if (word.isEmpty()) return word
        if (word == "I" || word.startsWith("I ")) return if (shiftState == ShiftState.CAPS_LOCK) word.uppercase() else word
        return when (shiftState) {
            ShiftState.LOWER -> word
            ShiftState.SHIFT_ONCE -> word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            ShiftState.CAPS_LOCK -> word.uppercase()
        }
    }
}
