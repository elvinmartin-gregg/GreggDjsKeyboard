package com.greggdjs.keyboard.engine

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Holds the complete 35,800+ Gregg Shorthand Diamond Jubilee Series Dictionary in memory.
 *
 * Provides:
 *  1. O(1) exact canonical & chirality/baseline-aware outline lookup
 *  2. Length-bucketed Gregg-proportion-aware fuzzy edit-distance outline lookup
 *  3. Phonetic consonant-skeleton & full English word index to ground analytical decoding
 *  4. Fast prefix/substring word & GST search for the in-app Dictionary Browser
 */
class DjsDictionaryRepository {

    data class DictEntry(
        val canonicalGst: String,
        val variantGst: String,
        val word: String,
        val priority: Int,
        val tag: Char // 'B' = Brief Form, 'P' = DJS Phrase, 'D' = DJS Dictionary Word
    )

    private data class TokenizedOutline(
        val canonicalGst: String,
        val tokens: Array<String>,
        val topPriority: Int
    )

    private val allEntries = ArrayList<DictEntry>(36500)
    private val exactByCanonical = HashMap<String, MutableList<DictEntry>>(32000)
    private val byTokenCount = HashMap<Int, MutableList<TokenizedOutline>>(24)
    private val englishWordLowerMap = HashMap<String, String>(36000) // lower -> canonical casing
    private val wordToOutlines = HashMap<String, MutableList<DictEntry>>(36000)
    private val skeletonIndex = HashMap<String, MutableList<String>>(24000)

    @Volatile
    var isLoaded: Boolean = false
        private set

    val entryCount: Int get() = allEntries.size

    fun loadFromStream(inputStream: InputStream) {
        BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8), 65536).use { reader ->
            loadFromReader(reader)
        }
    }

    /**
     * Registers supplementary English words (elementary words and regular inflections not listed as
     * separate headwords in the printed DJS dictionary) into the orthographic & consonant-skeleton
     * index used by [DjsAnalyticalDecoder].
     */
    @Synchronized
    fun loadSupplementaryLexicon(inputStream: InputStream) {
        BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8), 16384).use { reader ->
            var line = reader.readLine()
            while (line != null) {
                val word = line.trim()
                if (word.isNotEmpty() && !word.contains(' ')) {
                    val lower = word.lowercase()
                    if (!englishWordLowerMap.containsKey(lower)) {
                        englishWordLowerMap[lower] = word
                    }
                    val skel = computeEnglishConsonantSkeleton(lower)
                    if (skel.isNotEmpty()) {
                        val list = skeletonIndex.getOrPut(skel) { ArrayList(3) }
                        if (!list.contains(lower)) list.add(lower)
                    }
                }
                line = reader.readLine()
            }
        }
    }

    @Synchronized
    fun loadFromReader(reader: BufferedReader) {
        if (isLoaded) return
        allEntries.clear()
        exactByCanonical.clear()
        byTokenCount.clear()
        englishWordLowerMap.clear()
        wordToOutlines.clear()
        skeletonIndex.clear()

        val outlinePriority = HashMap<String, Int>(32000)

        var line = reader.readLine()
        while (line != null) {
            if (line.isNotEmpty()) {
                val parts = line.split('\t')
                if (parts.size >= 4) {
                    val canon = parts[0].trim()
                    val variant = parts[1].trim()
                    val word = parts[2].trim()
                    val prio = parts[3].trim().toIntOrNull() ?: 40
                    val tag = if (parts.size >= 5 && parts[4].isNotEmpty()) parts[4][0] else 'D'

                    if (canon.isNotEmpty() && word.isNotEmpty()) {
                        val entry = DictEntry(canon, variant, word, prio, tag)
                        allEntries.add(entry)
                        exactByCanonical.getOrPut(canon) { ArrayList(2) }.add(entry)

                        val curMax = outlinePriority[canon] ?: 0
                        if (prio > curMax) outlinePriority[canon] = prio

                        val lower = word.lowercase()
                        wordToOutlines.getOrPut(lower) { ArrayList(1) }.add(entry)

                        if (!word.contains(' ')) {
                            // Prefer lowercase standard word casing unless only capitalized exists
                            val existing = englishWordLowerMap[lower]
                            if (existing == null || (existing[0].isUpperCase() && word[0].isLowerCase())) {
                                englishWordLowerMap[lower] = word
                            }
                            val skel = computeEnglishConsonantSkeleton(lower)
                            if (skel.isNotEmpty()) {
                                val list = skeletonIndex.getOrPut(skel) { ArrayList(3) }
                                if (!list.contains(lower)) list.add(lower)
                            }
                        }
                    }
                }
            }
            line = reader.readLine()
        }

        // Sort each canonical bucket by descending priority, and build tokenized buckets for fuzzy matching
        for ((canon, entries) in exactByCanonical) {
            entries.sortByDescending { it.priority }
            val toks = splitGstTokens(canon)
            val maxPrio = outlinePriority[canon] ?: 40
            byTokenCount.getOrPut(toks.size) { ArrayList() }
                .add(TokenizedOutline(canon, toks, maxPrio))
        }

        isLoaded = true
    }

    /**
     * Exact canonical GST lookup with chirality (`s1`/`s2`, `th1`/`th2`) and baseline (`^`) ranking boost.
     */
    fun lookupExact(
        canonicalGst: String,
        variantGst: String = "",
        baselinePosition: BaselinePosition = BaselinePosition.ON_LINE
    ): List<RecognitionCandidate> {
        val norm = normalizeCanonicalQuery(canonicalGst)
        val direct = exactByCanonical[norm].orEmpty()

        // In Gregg DJS, 'x' is an inclined 's', so also check 'x' <-> 's' swap if present
        val altX = if (norm.contains('s') || norm.contains('x')) {
            val swapped = if (norm.contains("-x") || norm.startsWith("x")) {
                norm.replace("x", "s")
            } else null
            if (swapped != null && swapped != norm) exactByCanonical[swapped].orEmpty() else emptyList()
        } else emptyList()

        val combined = direct + altX
        if (combined.isEmpty()) return emptyList()

        val out = ArrayList<RecognitionCandidate>(combined.size)
        for (entry in combined) {
            var bonus = 0f
            val entryRaised = entry.variantGst.startsWith("^")
            if (baselinePosition == BaselinePosition.ABOVE_LINE && entryRaised) {
                bonus += 18f
            } else if (baselinePosition == BaselinePosition.ON_LINE && entryRaised) {
                bonus -= 6f
            }

            if (variantGst.isNotEmpty() && entry.variantGst.removePrefix("^") == variantGst.removePrefix("^")) {
                bonus += 4f
            }

            val source = when (entry.tag) {
                'B' -> CandidateSource.BRIEF_FORM
                'P' -> CandidateSource.PHRASE
                else -> CandidateSource.DICTIONARY_EXACT
            }

            out.add(
                RecognitionCandidate(
                    text = entry.word,
                    matchedGst = entry.variantGst.ifEmpty { entry.canonicalGst },
                    score = entry.priority.toFloat() + bonus,
                    source = source,
                    explanation = when (entry.tag) {
                        'B' -> "DJS Brief Form (${entry.variantGst})"
                        'P' -> "DJS Dictionary Phrase (${entry.canonicalGst})"
                        else -> "DJS Dictionary (${entry.canonicalGst})"
                    }
                )
            )
        }
        out.sortByDescending { it.score }
        return out
    }

    /**
     * Gregg-geometry-weighted fuzzy outline lookup across length-adjacent buckets.
     * Accounts for proportional stroke ambiguity (e.g., t<->d, k<->g, r<->l, e<->a, p<->b, f<->v).
     */
    fun lookupFuzzy(
        canonicalGst: String,
        maxEditCost: Float = 0.95f,
        limit: Int = 12
    ): List<RecognitionCandidate> {
        val norm = normalizeCanonicalQuery(canonicalGst)
        val qTokens = splitGstTokens(norm)
        if (qTokens.isEmpty()) return emptyList()

        val minLen = max(1, qTokens.size - 1)
        val maxLen = qTokens.size + 1

        data class FuzzyHit(val canon: String, val cost: Float, val prio: Int)
        val hits = ArrayList<FuzzyHit>()

        for (len in minLen..maxLen) {
            val bucket = byTokenCount[len] ?: continue
            for (cand in bucket) {
                if (cand.canonicalGst == norm) continue // Exact hits handled by lookupExact
                val cost = greggWeightedEditDistance(qTokens, cand.tokens, maxEditCost)
                if (cost <= maxEditCost) {
                    hits.add(FuzzyHit(cand.canonicalGst, cost, cand.topPriority))
                }
            }
        }

        hits.sortWith(compareBy<FuzzyHit> { it.cost }.thenByDescending { it.prio })

        val results = ArrayList<RecognitionCandidate>(limit)
        for (hit in hits) {
            val entries = exactByCanonical[hit.canon] ?: continue
            for (entry in entries.take(2)) {
                val proximityFactor = (1.0f - (hit.cost / (maxEditCost + 0.35f))).coerceIn(0.25f, 0.95f)
                val score = entry.priority * proximityFactor * 0.86f
                results.add(
                    RecognitionCandidate(
                        text = entry.word,
                        matchedGst = entry.canonicalGst,
                        score = score,
                        source = CandidateSource.DICTIONARY_FUZZY,
                        explanation = "DJS Fuzzy Match (${entry.canonicalGst}, Δ=${String.format(java.util.Locale.US, "%.2f", hit.cost)})"
                    )
                )
                if (results.size >= limit) return results
            }
        }
        return results
    }

    fun isKnownEnglishWord(wordLower: String): Boolean =
        englishWordLowerMap.containsKey(wordLower)

    fun getCanonicalCasing(wordLower: String): String? =
        englishWordLowerMap[wordLower]

    fun getWordsByConsonantSkeleton(skeleton: String): List<String> =
        skeletonIndex[skeleton].orEmpty()

    fun getOutlinesForWord(word: String): List<DictEntry> =
        wordToOutlines[word.trim().lowercase()].orEmpty()

    /**
     * Interactive search for the Dictionary & Reference Explorer UI.
     * Supports searching either by English word prefix/substring or by GST outline (e.g. "k-a-t", "a-b/l").
     */
    fun searchDictionary(query: String, maxResults: Int = 80): List<DictEntry> {
        val q = query.trim()
        if (q.isEmpty()) {
            return allEntries.filter { it.tag == 'B' }.sortedByDescending { it.priority }.take(maxResults)
        }
        val qLower = q.lowercase()
        val looksLikeGst = qLower.contains('-') || qLower.contains('/')

        val exactMatches = mutableListOf<DictEntry>()
        val prefixMatches = mutableListOf<DictEntry>()
        val containsMatches = mutableListOf<DictEntry>()

        for (e in allEntries) {
            if (looksLikeGst) {
                when {
                    e.canonicalGst == qLower || e.variantGst.lowercase() == qLower -> exactMatches.add(e)
                    e.canonicalGst.startsWith(qLower) -> prefixMatches.add(e)
                    e.canonicalGst.contains(qLower) -> containsMatches.add(e)
                }
            } else {
                val wLower = e.word.lowercase()
                when {
                    wLower == qLower || e.canonicalGst == qLower -> exactMatches.add(e)
                    wLower.startsWith(qLower) -> prefixMatches.add(e)
                    wLower.contains(qLower) -> containsMatches.add(e)
                }
            }
        }

        exactMatches.sortByDescending { it.priority }
        prefixMatches.sortWith(compareByDescending<DictEntry> { it.priority }.thenBy { it.word.length })
        containsMatches.sortBy { it.word.length }

        val combined = ArrayList<DictEntry>(maxResults)
        for (list in listOf(exactMatches, prefixMatches, containsMatches)) {
            for (item in list) {
                combined.add(item)
                if (combined.size >= maxResults) return combined
            }
        }
        return combined
    }

    companion object {
        private val PROPORTIONAL_TWINS: Set<Pair<String, String>> = buildSet {
            fun pair(a: String, b: String) {
                add(a to b)
                add(b to a)
            }
            // Length / proportion twins in Gregg Shorthand
            pair("t", "d"); pair("d", "td"); pair("t", "th")
            pair("n", "m"); pair("m", "mn"); pair("n", "ng"); pair("ng", "nk")
            pair("k", "g"); pair("k", "u")
            pair("r", "l"); pair("r", "rd"); pair("l", "ld"); pair("r", "o")
            pair("p", "b"); pair("s", "p")
            pair("f", "v"); pair("s", "f"); pair("s", "x")
            pair("sh", "ch"); pair("ch", "j"); pair("s", "sh")
            pair("tn", "tm"); pair("nt", "mt"); pair("tn", "nt"); pair("th", "tn"); pair("th", "nt")
            pair("df", "tn"); pair("jnt", "nt")
            // Circle vowel size & loop twins
            pair("e", "a"); pair("a", "i"); pair("a", "ea"); pair("i", "ea"); pair("i", "ie")
            pair("e", "ye"); pair("a", "ya")
            // Join vs close disjoiner
            pair("/", "-/-")
        }

        fun normalizeCanonicalQuery(gst: String): String {
            return gst.trim()
                .removePrefix("^")
                .lowercase()
                .replace("s1", "s")
                .replace("s2", "s")
                .replace("th1", "th")
                .replace("th2", "th")
                .replace("x1", "x")
                .replace("x2", "x")
                .replace("-ss", "-s-s")
                .replace("ss-", "s-s-")
        }

        fun splitGstTokens(gst: String): Array<String> {
            if (gst.isEmpty()) return emptyArray()
            val out = ArrayList<String>(8)
            var i = 0
            while (i < gst.length) {
                when {
                    gst.startsWith("-/-", i) -> {
                        out.add("-/-")
                        i += 3
                    }
                    gst[i] == '/' -> {
                        out.add("/")
                        i++
                    }
                    gst[i] == '-' -> i++
                    else -> {
                        val s = i
                        while (i < gst.length && gst[i] != '-' && gst[i] != '/') i++
                        if (i > s) out.add(gst.substring(s, i))
                    }
                }
            }
            return out.toTypedArray()
        }

        fun computeEnglishConsonantSkeleton(wordLower: String): String {
            // Maps English orthography to canonical Gregg phonetic consonant skeleton
            val w = wordLower
                .replace("tion", "sh")
                .replace("sion", "sh")
                .replace("cian", "sh")
                .replace("ture", "tr")
                .replace("ph", "f")
                .replace("gh", "")
                .replace("ck", "k")
                .replace("qu", "kw")
                .replace("dg", "j")
                .replace("tch", "ch")
                .replace("sh", "S")
                .replace("ch", "C")
                .replace("th", "T")
                .replace("ng", "G")
                .replace("nk", "K")

            val sb = StringBuilder(w.length)
            var prev = '\u0000'
            for (idx in w.indices) {
                val c = w[idx]
                val mapped = when (c) {
                    'a', 'e', 'i', 'o', 'u', 'y', 'w', 'h', '-', '\'' -> null
                    'c' -> if (idx + 1 < w.length && (w[idx + 1] == 'e' || w[idx + 1] == 'i' || w[idx + 1] == 'y')) 's' else 'k'
                    'g' -> 'g'
                    'x' -> 's'
                    'z' -> 's'
                    'S' -> 'S' // sh
                    'C' -> 'C' // ch
                    'T' -> 'T' // th
                    'G' -> 'G' // ng
                    'K' -> 'K' // nk
                    in 'b'..'v' -> c
                    else -> null
                }
                if (mapped != null && mapped != prev) {
                    sb.append(mapped)
                    prev = mapped
                }
            }
            return sb.toString()
        }

        private fun isMinorVowelToken(t: String): Boolean =
            t == "e" || t == "a" || t == "o" || t == "u"

        private fun substitutionCost(a: String, b: String): Float {
            if (a == b) return 0f
            if (PROPORTIONAL_TWINS.contains(a to b)) return 0.34f
            if (isMinorVowelToken(a) && isMinorVowelToken(b)) return 0.45f
            return 1.15f
        }

        private fun indelCost(t: String): Float {
            return when {
                t == "e" -> 0.48f
                t == "a" || t == "o" || t == "u" -> 0.58f
                t == "/" -> 0.50f
                else -> 0.98f
            }
        }

        private fun greggWeightedEditDistance(
            a: Array<String>,
            b: Array<String>,
            cutoff: Float
        ): Float {
            val n = a.size
            val m = b.size
            if (abs(n - m) * 0.48f > cutoff) return cutoff + 1f

            var prev = FloatArray(m + 1)
            var curr = FloatArray(m + 1)
            for (j in 1..m) {
                prev[j] = prev[j - 1] + indelCost(b[j - 1])
            }

            for (i in 1..n) {
                curr[0] = prev[0] + indelCost(a[i - 1])
                var rowMin = curr[0]
                for (j in 1..m) {
                    val sub = prev[j - 1] + substitutionCost(a[i - 1], b[j - 1])
                    val del = prev[j] + indelCost(a[i - 1])
                    val ins = curr[j - 1] + indelCost(b[j - 1])
                    val best = min(sub, min(del, ins))
                    curr[j] = best
                    if (best < rowMin) rowMin = best
                }
                if (rowMin > cutoff) return cutoff + 1f
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[m]
        }
    }
}
