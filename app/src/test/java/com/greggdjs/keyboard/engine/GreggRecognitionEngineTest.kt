package com.greggdjs.keyboard.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class GreggRecognitionEngineTest {

    companion object {
        private lateinit var dictionary: DjsDictionaryRepository
        private lateinit var engine: GreggRecognitionEngine

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            dictionary = DjsDictionaryRepository()
            val candidates = listOf(
                File("src/main/assets/djs_dictionary.tsv"),
                File("app/src/main/assets/djs_dictionary.tsv")
            )
            val dictFile = candidates.firstOrNull { it.exists() }
            assertNotNull("Expected djs_dictionary.tsv asset to exist", dictFile)
            dictFile!!.inputStream().use { dictionary.loadFromStream(it) }
            val lexFile = File(dictFile.parentFile, "english_lexicon.txt")
            if (lexFile.exists()) {
                lexFile.inputStream().use { dictionary.loadSupplementaryLexicon(it) }
            }
            engine = GreggRecognitionEngine(dictionary)
        }
    }

    @Test
    fun fullDiamondJubileeDictionaryLoadsIntoMemory() {
        assertTrue(
            "Expected > 35,000 Diamond Jubilee outlines in memory, got ${dictionary.entryCount}",
            dictionary.entryCount >= 35500
        )
    }

    @Test
    fun exactDictionaryAndBriefFormsLookup() {
        val cases = mapOf(
            "g-v-m" to "government",
            "b-s" to "business",
            "k-p" to "company",
            "a-b/l" to "ability",
            "k-/-t" to "quantity",
            "a-b-a-n-tn" to "abandon",
            "mn-h" to "morning",
            "a-b-th-a-tm" to "about that time"
        )
        for ((gst, expectedWord) in cases) {
            val res = engine.recognizeGstDirect(gst)
            val words = res.candidates.map { it.text.lowercase() }
            assertTrue(
                "Expected '$expectedWord' in candidates for '$gst', got $words",
                words.contains(expectedWord.lowercase())
            )
        }
    }

    @Test
    fun baselineElevationDistinguishesPositionalBriefForms() {
        val onLineO = engine.recognizeGstDirect("o", BaselinePosition.ON_LINE)
        assertEquals("of", onLineO.candidates.first().text.lowercase())

        val aboveLineO = engine.recognizeGstDirect("^o", BaselinePosition.ABOVE_LINE)
        assertEquals("over", aboveLineO.candidates.first().text.lowercase())

        val aboveLineU = engine.recognizeGstDirect("^u", BaselinePosition.ABOVE_LINE)
        assertEquals("under", aboveLineU.candidates.first().text.lowercase())
    }

    @Test
    fun analyticalDecoderSynthesizesDisjoinedAndInflectedAndNovelForms() {
        val decoder = engine.analyticalDecoder

        // 1. Disjoined word ending (/l -> -bility)
        val reliability = decoder.decodeAnalytically("r-e-l-i-b/l").map { it.text.lowercase() }
        assertTrue("Expected 'reliability' from analytical /l rule, got $reliability", "reliability" in reliability)

        // 2. Disjoined word beginning (o/ + u-k -> over + work -> overwork)
        val overwork = decoder.decodeAnalytically("o/u-k").map { it.text.lowercase() }
        assertTrue("Expected 'overwork' from analytical o/ rule, got $overwork", "overwork" in overwork)

        // 3. Brief-form inflection (g-v + r -> govern + -or -> governor)
        val governor = decoder.decodeAnalytically("g-v-r").map { it.text.lowercase() }
        assertTrue("Expected 'governor' from analytical derivative rule, got $governor", "governor" in governor)

        // 4. Analytical Viterbi phrasing (a-d-l-i-k -> I would like)
        val phrase = decoder.decodeAnalytically("a-d-l-i-k").map { it.text.lowercase() }
        assertTrue("Expected 'i would like' from analytical Viterbi phrase rule, got $phrase", "i would like" in phrase)

        // 5. Out-of-vocabulary pure phonetic synthesis
        val oov = decoder.synthesizePurePhoneticSpelling("t-e-l-e-p-o-r-t")
        assertEquals("teleport", oov)
    }

    @Test
    fun geometricVectorStrokesRoundTripToExpectedWords() {
        val baselineY = 240f
        val unitPx = 95f

        val vectorCases = listOf(
            "k" to "can",
            "g" to "good",
            "r" to "are",
            "l" to "will",
            "t" to "to",
            "d" to "would",
            "n" to "in",
            "m" to "am",
            "p" to "put",
            "b" to "be",
            "f" to "for",
            "v" to "have",
            "sh" to "shall",
            "ch" to "which",
            "^o" to "over",
            "h" to "a",
            "k-a-t" to "cat",
            "a-b/l" to "ability",
            "k-/-t" to "quantity",
            "mn-h" to "morning"
        )

        for ((gst, expected) in vectorCases) {
            val strokes = GreggOutlineRenderer.generateStrokes(
                gstRaw = gst,
                startX = 120f,
                baselineY = baselineY,
                unitPx = unitPx
            )
            val result = engine.recognizeStrokes(
                strokes = strokes,
                baselineY = baselineY,
                unitOverride = unitPx
            )
            val topWords = result.candidates.map { it.text.lowercase() }
            assertTrue(
                "Expected '$expected' in recognized vector candidates for '$gst' (primaryGst=${result.primaryGst}), got $topWords",
                expected.lowercase() in topWords
            )
        }
    }
}
