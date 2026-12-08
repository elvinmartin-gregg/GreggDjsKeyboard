package com.greggdjs.keyboard.engine

import kotlin.math.max

/**
 * Analytical Gregg Shorthand (Diamond Jubilee Series) Decoder.
 *
 * Synthesizes English words and phrases directly from stroke sequences by applying
 * rules from the Gregg Shorthand: Diamond Jubilee Series Student's Manual:
 *  1. Disjoined Word Beginnings (`e-l/` electr-, `n/` inter-/enter-, `t/` trans-, `s/` super-/circum-/self-, etc.)
 *  2. Disjoined Word Endings (`/l` -bility/-ility/-logical, `/f` -fication, `/k` -ical, `/e` -ingly, `/sh` -ship, etc.)
 *  3. Intersection Principles (`-/-`, e.g., `k-/-t` quantity, `ch-m-/-k` Chamber of Commerce)
 *  4. Brief-Form & Root Derivative Inflection (`govern` + `-m` -> `government`, `order` + `-d` -> `ordered`, etc.)
 *  5. Joined Word Beginnings (`con-/com-` `k-`, `in-/un-` `n-`, `im-/em-` `m-`, `ex-` `e-s-`, `per-/pro-` `p-r-`)
 *     and Joined Word Endings (`-tion` `-sh`, `-ment` `-m`, `-able` `-b`, `-ful` `-f`, `-ing` `-h`, `-ly` `-e`, `-ily/-ally` `-ye`)
 *  6. Vowel-Group Trio & Unaccented Vowel-Omission Phonetic Skeleton Synthesis (including pure OOV words)
 *  7. Dynamic Programming (Viterbi) Phrasing Decoder for multi-word joined outlines (`I would like`, `you should have`, etc.)
 */
class DjsAnalyticalDecoder(
    private val dictionary: DjsDictionaryRepository
) {

    private data class AffixRule(
        val gstPattern: String,
        val englishForms: List<String>,
        val label: String
    )

    private val disjoinedPrefixes = listOf(
        AffixRule("e-l-e", listOf("electr", "electro", "electric"), "electr-"),
        AffixRule("e-l", listOf("electr", "electro", "electric"), "electr-"),
        AffixRule("n-t", listOf("inter", "intr", "enter", "intel"), "inter-/intr-"),
        AffixRule("n", listOf("inter", "intr", "enter", "intel"), "inter-/enter-"),
        AffixRule("t-r", listOf("trans"), "trans-"),
        AffixRule("t", listOf("trans", "tele"), "trans-"),
        AffixRule("s-e-r", listOf("circum"), "circum-"),
        AffixRule("s", listOf("super", "supre", "circum", "self", "sub"), "super-/circum-/self-"),
        AffixRule("sh", listOf("short", "ship"), "short-/ship-"),
        AffixRule("p", listOf("post", "para"), "post-"),
        AffixRule("o", listOf("over"), "over-"),
        AffixRule("u", listOf("under"), "under-"),
        AffixRule("k", listOf("centr", "center", "contr", "counter"), "centr-/contr-/counter-"),
        AffixRule("m-l", listOf("multi"), "multi-"),
        AffixRule("m", listOf("magn", "magni", "Mc"), "magn-/Mc-"),
        AffixRule("g", listOf("grand"), "grand-")
    )

    private val disjoinedSuffixes = listOf(
        AffixRule("k-e", listOf("ically"), "-ically"),
        AffixRule("u-sh", listOf("ulation"), "-ulation"),
        AffixRule("u-d", listOf("ulated"), "-ulated"),
        AffixRule("u-s", listOf("ulates"), "-ulates"),
        AffixRule("u-r", listOf("ulator"), "-ulator"),
        AffixRule("u-v", listOf("ulative"), "-ulative"),
        AffixRule("l-e", listOf("logically"), "-logically"),
        AffixRule("l", listOf("bility", "ability", "ibility", "ility", "ality", "lity", "logical", "logy"), "-bility/-ility/-logical"),
        AffixRule("e", listOf("ingly", "egraph"), "-ingly"),
        AffixRule("s", listOf("ings"), "-ings"),
        AffixRule("f", listOf("fication", "ification"), "-fication"),
        AffixRule("k", listOf("ical", "icle", "cle"), "-ical/-cle"),
        AffixRule("g", listOf("gram", "grim"), "-gram"),
        AffixRule("d", listOf("hood", "ward", "wards"), "-hood/-ward"),
        AffixRule("sh", listOf("ship"), "-ship"),
        AffixRule("m", listOf("mental", "mentality"), "-mental"),
        AffixRule("u", listOf("ulate"), "-ulate"),
        AffixRule("r", listOf("ority", "arity"), "-ority/-arity"),
        AffixRule("t-e", listOf("tude"), "-tude")
    )

    private val joinedPrefixes = listOf(
        AffixRule("e-s", listOf("ex"), "ex-"),
        AffixRule("p-r", listOf("pro", "per", "pur", "pre"), "pro-/per-/pur-"),
        AffixRule("d-s", listOf("dis", "des"), "dis-/des-"),
        AffixRule("s-b", listOf("sub"), "sub-"),
        AffixRule("f-o-r", listOf("for", "fore"), "for-/fore-"),
        AffixRule("k", listOf("con", "com", "coun"), "con-/com-"),
        AffixRule("n", listOf("in", "un", "en"), "in-/un-/en-"),
        AffixRule("m", listOf("im", "em"), "im-/em-"),
        AffixRule("r", listOf("re"), "re-"),
        AffixRule("d", listOf("de"), "de-"),
        AffixRule("f", listOf("for", "fore", "fur"), "for-/fur-")
    )

    private val joinedSuffixes = listOf(
        AffixRule("n-e-s", listOf("ness"), "-ness"),
        AffixRule("u-r", listOf("ture"), "-ture"),
        AffixRule("u-l", listOf("tual", "dual"), "-tual"),
        AffixRule("s-t", listOf("est", "ist"), "-est/-ist"),
        AffixRule("s-s", listOf("selves", "sis", "ses"), "-selves/-sis"),
        AffixRule("t-e", listOf("ty", "ity"), "-ty/-ity"),
        AffixRule("sh", listOf("tion", "ation", "ition", "sion"), "-tion/-sion"),
        AffixRule("ye", listOf("ily", "ally"), "-ily/-ally"),
        AffixRule("h", listOf("ing", "thing"), "-ing"),
        AffixRule("e", listOf("ly", "y"), "-ly/-y"),
        AffixRule("m", listOf("ment"), "-ment"),
        AffixRule("b", listOf("able", "ible", "ble"), "-able/-ble"),
        AffixRule("f", listOf("ful", "ify"), "-ful/-ify"),
        AffixRule("j", listOf("age"), "-age"),
        AffixRule("r", listOf("er", "or"), "-er/-or"),
        AffixRule("d", listOf("ed"), "-ed"),
        AffixRule("t", listOf("ed"), "-ed"),
        AffixRule("td", listOf("ted", "ded"), "-ted/-ded"),
        AffixRule("s", listOf("s", "es", "self", "less"), "-s/-self/-less")
    )

    private val intersectionMap = mapOf(
        "k-/-t" to ("quantity" to "DJS Intersected Form (k × t)"),
        "a-/-m" to ("a.m." to "DJS Intersected Form (a × m)"),
        "p-/-m" to ("p.m." to "DJS Intersected Form (p × m)"),
        "v-/-v" to ("vice versa" to "DJS Intersected Form (v × v)"),
        "k-/-o" to ("company" to "DJS Intersected Form (k × o)"),
        "r-/-r" to ("railroad" to "DJS Intersected Form (r × r)"),
        "d-/-p" to ("department" to "DJS Intersected Form (d × p)"),
        "ch-m-/-k" to ("Chamber of Commerce" to "DJS Intersected Commercial Phrase"),
        "b-l-/-l" to ("bill of lading" to "DJS Intersected Commercial Phrase"),
        "p-r-i-s-/-l" to ("price list" to "DJS Intersected Commercial Phrase"),
        "o-d-/-b" to ("order blank" to "DJS Intersected Commercial Phrase")
    )

    // High-frequency DJS phrasing brief forms used in continuous phrase outlines
    private val phraseWordMap: Map<String, List<Pair<String, Float>>> = mapOf(
        "a" to listOf("I" to 1.0f),
        "i" to listOf("I" to 0.92f, "why" to 0.70f),
        "u" to listOf("you" to 1.0f, "your" to 0.90f),
        "e" to listOf("we" to 0.98f, "with" to 0.90f, "he" to 0.88f),
        "th" to listOf("the" to 1.0f),
        "th-a" to listOf("that" to 0.98f),
        "th-e" to listOf("they" to 0.96f),
        "th-r" to listOf("there" to 0.95f, "their" to 0.92f),
        "th-m" to listOf("them" to 0.95f),
        "th-n" to listOf("then" to 0.93f, "than" to 0.92f),
        "th-s" to listOf("this" to 0.96f, "those" to 0.88f),
        "th-e-s" to listOf("these" to 0.95f),
        "t" to listOf("to" to 1.0f, "it" to 0.92f, "at" to 0.88f),
        "t-u" to listOf("to" to 0.95f),
        "n" to listOf("in" to 0.98f, "not" to 0.95f),
        "m" to listOf("am" to 0.94f, "him" to 0.82f, "me" to 0.80f),
        "m-e" to listOf("me" to 0.95f, "may" to 0.82f),
        "m-a" to listOf("may" to 0.95f),
        "m-i" to listOf("my" to 0.96f),
        "l" to listOf("will" to 1.0f, "well" to 0.84f),
        "d" to listOf("would" to 0.98f, "do" to 0.84f, "had" to 0.82f),
        "u-d" to listOf("would" to 0.96f),
        "h-a-d" to listOf("had" to 0.95f),
        "k" to listOf("can" to 0.98f),
        "k-n" to listOf("can" to 0.95f),
        "k-d" to listOf("could" to 0.97f),
        "sh" to listOf("shall" to 0.93f),
        "sh-d" to listOf("should" to 0.98f),
        "m-s" to listOf("must" to 0.95f),
        "v" to listOf("have" to 1.0f),
        "h-a-v" to listOf("have" to 0.95f),
        "b" to listOf("be" to 1.0f, "by" to 0.88f),
        "b-n" to listOf("been" to 0.97f),
        "a-b-l" to listOf("able" to 0.95f),
        "b-a" to listOf("be able" to 0.92f),
        "r" to listOf("are" to 0.96f, "our" to 0.92f),
        "s" to listOf("is" to 0.96f, "his" to 0.88f, "as" to 0.86f),
        "a-s" to listOf("as" to 0.96f, "has" to 0.90f),
        "o-s" to listOf("was" to 0.96f),
        "e-r" to listOf("were" to 0.94f),
        "o" to listOf("of" to 0.98f, "on" to 0.85f),
        "o-n" to listOf("on" to 0.96f),
        "f" to listOf("for" to 0.98f),
        "f-m" to listOf("from" to 0.96f),
        "a-b" to listOf("about" to 0.95f),
        "e-f" to listOf("if" to 0.95f),
        "h" to listOf("a" to 0.94f),
        "g-l" to listOf("glad" to 0.93f),
        "p-l-s-d" to listOf("pleased" to 0.92f),
        "v-e" to listOf("very" to 0.94f),
        "m-ch" to listOf("much" to 0.93f),
        "n-o" to listOf("know" to 0.94f),
        "s-e" to listOf("see" to 0.93f),
        "s-a" to listOf("say" to 0.93f),
        "g-o" to listOf("go" to 0.94f),
        "l-i-k" to listOf("like" to 0.95f),
        "h-o-p" to listOf("hope" to 0.94f),
        "s-e-n" to listOf("send" to 0.92f),
        "tm" to listOf("time" to 0.90f),
        "t-i-m" to listOf("time" to 0.94f)
    )

    /**
     * Produces ranked analytical candidates for a canonical GST outline.
     */
    fun decodeAnalytically(
        canonicalGst: String,
        baselinePosition: BaselinePosition = BaselinePosition.ON_LINE,
        limit: Int = 10
    ): List<RecognitionCandidate> {
        val norm = DjsDictionaryRepository.normalizeCanonicalQuery(canonicalGst)
        if (norm.isEmpty()) return emptyList()

        val found = LinkedHashMap<String, RecognitionCandidate>()

        fun addCandidate(
            word: String,
            score: Float,
            source: CandidateSource,
            explanation: String
        ) {
            val cleaned = word.trim()
            if (cleaned.length < 2 && cleaned.lowercase() != "i" && cleaned.lowercase() != "a") return
            val key = cleaned.lowercase()
            val cased = dictionary.getCanonicalCasing(key) ?: cleaned
            val existing = found[key]
            if (existing == null || score > existing.score) {
                found[key] = RecognitionCandidate(
                    text = cased,
                    matchedGst = norm,
                    score = score,
                    source = source,
                    explanation = explanation
                )
            }
        }

        // 1. Intersection Principle ("-/-")
        intersectionMap[norm]?.let { (word, desc) ->
            addCandidate(word, 88f, CandidateSource.ANALYTICAL_RULE, desc)
        }
        if (norm.contains("-/-")) {
            decodeGeneralIntersection(norm).forEach { (w, s, exp) ->
                addCandidate(w, s, CandidateSource.ANALYTICAL_RULE, exp)
            }
        }

        // 2. Disjoined Word Beginnings & Disjoined Word Endings ("/")
        if (norm.contains("/")) {
            decodeDisjoinedOutline(norm).forEach { (w, s, exp) ->
                addCandidate(w, s, CandidateSource.ANALYTICAL_RULE, exp)
            }
        }

        // 3. Joined Prefix + Stem/Brief-Form + Joined Suffix Morphological Synthesis
        if (!norm.contains("/")) {
            decodeJoinedMorphology(norm, baselinePosition).forEach { (w, s, exp) ->
                addCandidate(w, s, CandidateSource.ANALYTICAL_RULE, exp)
            }
        }

        // 4. Analytical Phonetic Consonant-Skeleton & Vowel-Constraint Lexicon Matcher
        if (!norm.contains("/")) {
            decodePhoneticSkeletonWithLexicon(norm).forEach { (w, s, exp) ->
                addCandidate(w, s, CandidateSource.ANALYTICAL_RULE, exp)
            }
        }

        // 5. Analytical DJS Phrasing Viterbi Decoder (joined multi-word phrases)
        if (!norm.contains("/")) {
            decodeJoinedPhraseViterbi(norm).forEach { (phrase, s, exp) ->
                addCandidate(phrase, s, CandidateSource.ANALYTICAL_PHRASE, exp)
            }
        }

        // 6. Pure Phonetic Grapheme Synthesis (DJS Lesson 1-6 direct phonetic writing)
        // If direct phonetic transcription yields a verified English word (e.g. k-a-t -> "cat",
        // t-e-l-e-p-o-r-t -> "teleport"), award high analytical confidence; otherwise keep as OOV fallback.
        val purePhonetic = synthesizePurePhoneticSpelling(norm)
        if (purePhonetic.isNotEmpty()) {
            val isVerifiedWord = dictionary.isKnownEnglishWord(purePhonetic.lowercase())
            val baseScore = when {
                isVerifiedWord -> 84f
                found.isEmpty() -> 58f
                else -> 34f
            }
            addCandidate(
                purePhonetic,
                baseScore,
                CandidateSource.ANALYTICAL_RULE,
                if (isVerifiedWord) "DJS Direct Phonetic Rule ($norm → $purePhonetic)"
                else "DJS Phonetic Synthesis ($norm)"
            )
        }

        return found.values.sortedByDescending { it.score }.take(limit)
    }

    private fun decodeGeneralIntersection(norm: String): List<Triple<String, Float, String>> {
        val parts = norm.split("-/-")
        if (parts.size != 2) return emptyList()
        val leftWords = resolveStemWords(parts[0]).take(3)
        val rightTok = parts[1]
        val rightHints = when (rightTok) {
            "m" -> listOf("manager", "month", "department")
            "k" -> listOf("company", "committee", "commerce")
            "l" -> listOf("list", "lading", "line")
            "b" -> listOf("bank", "blank", "board", "bill")
            "p" -> listOf("price", "policy", "party")
            "a" -> listOf("agent", "association", "account")
            "d" -> listOf("department", "director")
            "s" -> listOf("society", "system", "service")
            else -> resolveStemWords(rightTok).take(2)
        }
        val out = mutableListOf<Triple<String, Float, String>>()
        for (lw in leftWords) {
            for (rw in rightHints.take(2)) {
                out.add(Triple("$lw $rw", 64f, "DJS Intersected Outline ($lw × $rw)"))
            }
        }
        return out
    }

    private fun decodeDisjoinedOutline(norm: String): List<Triple<String, Float, String>> {
        val segments = norm.split("/").filter { it.isNotEmpty() }
        if (segments.size < 2) return emptyList()

        val out = mutableListOf<Triple<String, Float, String>>()

        // Case A: Disjoined Prefix / Root (e.g. `t/f-o-r-m` -> transform, `s/v-i-s-r` -> supervisor, `e-l/k-t-r-e-k` -> electric)
        val firstSeg = segments.first()
        for (pRule in disjoinedPrefixes) {
            if (firstSeg == pRule.gstPattern) {
                val remainderGst = segments.drop(1).joinToString("/")
                val stems = resolveStemAndAnalyticalRoots(remainderGst)
                for (stem in stems) {
                    for (pref in pRule.englishForms) {
                        val combined = joinPrefixAndStem(pref, stem)
                        val isKnown = dictionary.isKnownEnglishWord(combined.lowercase())
                        val score = if (isKnown) 81f else 56f
                        out.add(
                            Triple(
                                combined,
                                score,
                                "DJS Disjoined Prefix ${pRule.label} + $stem"
                            )
                        )
                    }
                }
            }
        }

        // Case B: Root / Disjoined Suffix (e.g. `a-b/l` -> ability, `r-e-l-i-b/l` -> reliability, `k-l-a-s/f` -> classification)
        val lastSeg = segments.last()
        for (sRule in disjoinedSuffixes) {
            if (lastSeg == sRule.gstPattern) {
                val rootGst = segments.dropLast(1).joinToString("/")
                val stems = resolveStemAndAnalyticalRoots(rootGst)
                for (stem in stems) {
                    for (suff in sRule.englishForms) {
                        for (candidate in attachSuffixOrthographically(stem, suff)) {
                            val isKnown = dictionary.isKnownEnglishWord(candidate.lowercase())
                            if (isKnown || stems.first() == stem) {
                                val score = if (isKnown) 83f else 54f
                                out.add(
                                    Triple(
                                        candidate,
                                        score,
                                        "DJS Root '$stem' + Disjoined Ending ${sRule.label}"
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        return out
    }

    private fun decodeJoinedMorphology(
        norm: String,
        baselinePosition: BaselinePosition
    ): List<Triple<String, Float, String>> {
        val tokens = norm.split("-").filter { it.isNotEmpty() }
        if (tokens.size < 2) return emptyList()

        val out = mutableListOf<Triple<String, Float, String>>()

        // 1. Stem / Brief Form + Joined Suffix (e.g., `g-v` + `r` -> governor, `o-d` + `d` -> ordered, `u-k` + `h` -> working)
        for (sRule in joinedSuffixes) {
            val sToks = sRule.gstPattern.split("-")
            if (tokens.size > sToks.size && tokens.takeLast(sToks.size) == sToks) {
                val stemGst = tokens.dropLast(sToks.size).joinToString("-")
                val stems = resolveStemWords(stemGst, baselinePosition)
                for (stem in stems.take(4)) {
                    for (suff in sRule.englishForms) {
                        for (derived in attachSuffixOrthographically(stem, suff)) {
                            if (dictionary.isKnownEnglishWord(derived.lowercase())) {
                                out.add(
                                    Triple(
                                        derived,
                                        79f,
                                        "DJS Derivative: '$stem' + ${sRule.label}"
                                    )
                                )
                            } else if (stems.first() == stem && sRule.englishForms.first() == suff) {
                                out.add(
                                    Triple(
                                        derived,
                                        52f,
                                        "DJS Analytical Inflection: '$stem' + ${sRule.label}"
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Joined Prefix + Stem / Brief Form (e.g., `n` + `p-b` -> unpublic/unpublished, `r` + `o-d` -> reorder, `d-s` + `o-d` -> disorder)
        for (pRule in joinedPrefixes) {
            val pToks = pRule.gstPattern.split("-")
            if (tokens.size > pToks.size && tokens.take(pToks.size) == pToks) {
                val stemGst = tokens.drop(pToks.size).joinToString("-")
                val stems = resolveStemWords(stemGst)
                for (stem in stems.take(4)) {
                    for (pref in pRule.englishForms) {
                        val derived = joinPrefixAndStem(pref, stem)
                        if (dictionary.isKnownEnglishWord(derived.lowercase())) {
                            out.add(
                                Triple(
                                    derived,
                                    78f,
                                    "DJS Prefix ${pRule.label} + '$stem'"
                                )
                            )
                        }
                    }
                }

                // 3. Joined Prefix + Stem + Joined Suffix (e.g., `n-` + `r-e-l-i` + `-b` -> unreliable, `r-` + `o-d` + `-h` -> reordering)
                val remTokens = tokens.drop(pToks.size)
                for (sRule in joinedSuffixes) {
                    val sToks = sRule.gstPattern.split("-")
                    if (remTokens.size > sToks.size && remTokens.takeLast(sToks.size) == sToks) {
                        val midGst = remTokens.dropLast(sToks.size).joinToString("-")
                        val midStems = resolveStemWords(midGst)
                        for (mid in midStems.take(3)) {
                            for (pref in pRule.englishForms) {
                                val prefMid = joinPrefixAndStem(pref, mid)
                                for (suff in sRule.englishForms) {
                                    for (full in attachSuffixOrthographically(prefMid, suff)) {
                                        if (dictionary.isKnownEnglishWord(full.lowercase())) {
                                            out.add(
                                                Triple(
                                                    full,
                                                    77f,
                                                    "DJS ${pRule.label} + '$mid' + ${sRule.label}"
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        return out
    }

    /**
     * Converts a GST outline into its phonetic consonant skeleton + vowel checks,
     * matching English words whose unaccented vowels were omitted per DJS rules.
     */
    private fun decodePhoneticSkeletonWithLexicon(norm: String): List<Triple<String, Float, String>> {
        val tokens = norm.split("-").filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        val skeletons = buildConsonantSkeletonsFromGst(tokens)
        val initialVowelGroup = firstVowelConstraint(tokens.first())

        val out = mutableListOf<Triple<String, Float, String>>()
        for (skel in skeletons.take(4)) {
            if (skel.length < 2) continue
            val words = dictionary.getWordsByConsonantSkeleton(skel)
            for (w in words) {
                // Verify initial vowel/consonant alignment & expressed vowel compatibility
                if (initialVowelGroup != null) {
                    if (w.first() !in initialVowelGroup) continue
                } else {
                    if (w.first() in "aeiou") continue
                }
                val vScore = scoreExpressedVowels(tokens, w)
                if (vScore >= 0.45f) {
                    val extraChars = max(0, w.length - (tokens.size + 1))
                    val concisenessBonus = (10f - extraChars * 3.0f).coerceIn(0f, 10f)
                    out.add(
                        Triple(
                            w,
                            52f + 16f * vScore + concisenessBonus,
                            "DJS Phonetic Skeleton [$skel] & Vowel Rule"
                        )
                    )
                }
            }
        }
        return out.sortedWith(compareByDescending<Triple<String, Float, String>> { it.second }.thenBy { it.first.length }).take(10)
    }

    /**
     * Dynamic programming (Viterbi) phrase decoder for joined Gregg DJS outlines.
     * Segments continuous stroke chains like `a-d-l-i-k` -> "I would like",
     * `u-sh-d-v` -> "you should have", `e-k-n-g-o` -> "we can go".
     */
    private fun decodeJoinedPhraseViterbi(norm: String): List<Triple<String, Float, String>> {
        val tokens = norm.split("-").filter { it.isNotEmpty() }
        if (tokens.size !in 2..9) return emptyList()

        val n = tokens.size
        data class PathNode(val words: List<String>, val score: Float)

        val dp = Array(n + 1) { mutableListOf<PathNode>() }
        dp[0].add(PathNode(emptyList(), 0f))

        for (i in 0 until n) {
            if (dp[i].isEmpty()) continue
            val maxSpan = minOf(n - i, 5)
            for (len in 1..maxSpan) {
                val subGst = tokens.subList(i, i + len).joinToString("-")
                val wordChoices = mutableListOf<Pair<String, Float>>()

                // Prefer dedicated DJS phrasing forms
                phraseWordMap[subGst]?.let { wordChoices.addAll(it) }

                // For multi-stroke final content word in phrase (e.g., "I would [send/accept/work]")
                if (wordChoices.isEmpty() && len >= 2 && i + len == n) {
                    dictionary.lookupExact(subGst)
                        .filter { !it.text.contains(' ') && it.score >= 50f }
                        .take(2)
                        .forEach { wordChoices.add(it.text to (it.score / 108f)) }
                }

                if (wordChoices.isEmpty()) continue

                for (prev in dp[i].take(4)) {
                    for ((w, wProb) in wordChoices.take(2)) {
                        // Grammar transition sanity bonus (pronoun -> modal -> verb, prep -> article)
                        val transBonus = phraseGrammarBonus(prev.words.lastOrNull(), w)
                        if (transBonus < -0.5f) continue
                        val nextScore = prev.score + wProb * len + transBonus
                        dp[i + len].add(PathNode(prev.words + w, nextScore))
                    }
                }
                dp[i + len].sortByDescending { it.score }
                if (dp[i + len].size > 6) {
                    val trimmed = dp[i + len].take(6)
                    dp[i + len].clear()
                    dp[i + len].addAll(trimmed)
                }
            }
        }

        val finals = dp[n].filter { it.words.size in 2..5 }
        return finals.take(3).mapNotNull { node ->
            val avg = node.score / max(1, n)
            if (avg < 0.82f) null
            else {
                val phrase = node.words.joinToString(" ")
                Triple(
                    phrase,
                    (58f + avg * 14f).coerceAtMost(84f),
                    "DJS Analytical Phrasing (${node.words.joinToString(" + ")})"
                )
            }
        }
    }

    private fun phraseGrammarBonus(prev: String?, next: String): Float {
        if (prev == null) return 0f
        val p = prev.lowercase()
        val nx = next.lowercase()
        if (p == nx) return -1.0f // Reject duplicate consecutive function words like "to to"

        val pronouns = setOf("i", "you", "we", "they", "he", "it", "there", "that", "this")
        val modals = setOf("will", "would", "can", "could", "should", "must", "may", "shall", "am", "are", "is", "was", "were", "have", "had", "do")
        val preps = setOf("to", "in", "on", "of", "for", "from", "with", "by", "at", "about", "as", "if")
        val determiners = setOf("the", "a", "this", "that", "these", "those", "your", "our", "my", "his", "their")

        return when {
            p in pronouns && nx in modals -> 0.35f
            p in modals && nx in setOf("be", "have", "been", "not", "like", "go", "see", "say", "know", "send") -> 0.35f
            p == "be" && nx in setOf("glad", "pleased", "able", "very") -> 0.40f
            p in preps && nx in determiners -> 0.38f
            p in preps && nx in setOf("you", "me", "them", "it", "this", "that") -> 0.32f
            p in determiners && nx in preps -> -0.8f
            p in determiners && nx in pronouns -> -0.8f
            else -> 0.02f
        }
    }

    private fun resolveStemAndAnalyticalRoots(gst: String): List<String> {
        val direct = resolveStemWords(gst)
        if (direct.isNotEmpty()) return direct.take(4)
        val skelHits = decodePhoneticSkeletonWithLexicon(gst).map { it.first }
        if (skelHits.isNotEmpty()) return skelHits.take(3)
        val synth = synthesizePurePhoneticSpelling(gst)
        return if (synth.isNotEmpty()) listOf(synth) else emptyList()
    }

    private fun resolveStemWords(
        gst: String,
        baselinePosition: BaselinePosition = BaselinePosition.ON_LINE
    ): List<String> {
        return dictionary.lookupExact(gst, baselinePosition = baselinePosition)
            .filter { !it.text.contains(' ') }
            .map { it.text }
            .distinct()
    }

    private fun joinPrefixAndStem(prefix: String, stem: String): String {
        val s = stem.lowercase()
        // Handle electric + current / electro + magnet / inter + national cleanly
        if (prefix.endsWith("o") && s.startsWith("o")) {
            return prefix + s.drop(1)
        }
        if (prefix == "Mc" && s.isNotEmpty()) {
            return "Mc" + s.replaceFirstChar { it.uppercase() }
        }
        return prefix + s
    }

    /**
     * Applies standard English morphological spelling rules when attaching a DJS suffix to a root.
     */
    private fun attachSuffixOrthographically(stemRaw: String, suffix: String): List<String> {
        val stem = stemRaw.lowercase()
        if (stem.isEmpty()) return emptyList()
        val variants = LinkedHashSet<String>(4)
        val startsWithVowel = suffix.first() in "aeiouy"

        // 1. Special "-ble" -> "-bility" (e.g., reliable -> reliability, capable -> capability, able -> ability)
        if (suffix == "bility" || suffix == "ility") {
            if (stem == "able") variants.add("ability")
            if (stem.endsWith("able")) variants.add(stem.removeSuffix("able") + "ability")
            if (stem.endsWith("ible")) variants.add(stem.removeSuffix("ible") + "ibility")
            if (stem.endsWith("b")) variants.add(stem.removeSuffix("b") + "bility")
        }

        // 2. Direct concatenation
        variants.add(stem + suffix)

        // 3. Drop silent final 'e' before vowel suffix (create -> creating/creation, write -> writer, surprise -> surprisingly)
        if (stem.endsWith("e") && stem.length >= 3 && startsWithVowel) {
            val base = stem.dropLast(1)
            if (suffix == "tion" && base.endsWith("t")) {
                variants.add(base.dropLast(1) + "tion") // create -> creation, locate -> location
            }
            variants.add(base + suffix)
        }
        if (stem.endsWith("te") && (suffix == "tion" || suffix == "ation")) {
            variants.add(stem.dropLast(2) + "tion")
        }
        if (stem.endsWith("t") && suffix == "tion") {
            variants.add(stem.dropLast(1) + "tion") // act -> action, object -> objection
        }
        if (stem.endsWith("d") && suffix == "sion") {
            variants.add(stem.dropLast(1) + "sion") // decide/expand -> decision/expansion
        }

        // 4. Final '-y' after consonant -> '-i-' (happy + ly -> happily, satisfy + ed -> satisfied, classify + fication -> classification)
        if (stem.endsWith("y") && stem.length >= 3 && stem[stem.length - 2] !in "aeiou" && suffix != "ing") {
            val base = stem.dropLast(1) + "i"
            if (suffix == "ly") variants.add(base + "ly")
            else if (suffix == "ily") variants.add(stem.dropLast(1) + "ily")
            else variants.add(base + suffix)
        }

        // 5. CVC final consonant doubling before -ing / -ed / -er / -est (plan -> planning, ship -> shipping)
        if (startsWithVowel && stem.length >= 3) {
            val last = stem.last()
            val prev = stem[stem.length - 2]
            val prev2 = stem[stem.length - 3]
            if (last !in "aeiouwxy" && prev in "aeiou" && prev2 !in "aeiou") {
                variants.add(stem + last + suffix)
            }
        }

        return variants.toList()
    }

    private fun buildConsonantSkeletonsFromGst(tokens: List<String>): List<String> {
        var partials = listOf("")
        for (idx in tokens.indices) {
            val tok = tokens[idx]
            val choices: List<String> = when (tok) {
                "a", "e", "i", "o", "ea", "ie", "ye", "ya" -> listOf("")
                "u" -> if (idx == 0) listOf("") else listOf("") // 'w' omitted in consonant skeleton
                "h" -> if (idx == tokens.lastIndex && tokens.size > 1) listOf("G") else listOf("")
                "w" -> listOf("")
                "k" -> listOf("k")
                "g" -> listOf("g")
                "r" -> listOf("r")
                "l" -> listOf("l")
                "n" -> listOf("n")
                "m" -> listOf("m")
                "t" -> listOf("t")
                "d" -> listOf("d")
                "p" -> listOf("p")
                "b" -> listOf("b")
                "f" -> listOf("f")
                "v" -> listOf("v")
                "s", "x" -> listOf("s")
                "j" -> listOf("j", "g")
                "sh" -> listOf("S")
                "ch" -> listOf("C")
                "th" -> listOf("T")
                "ng" -> listOf("G")
                "nk" -> listOf("K", "nk")
                "tn" -> listOf("tn", "dn")
                "tm" -> listOf("tm", "dm")
                "nt" -> listOf("nt", "nd")
                "mt" -> listOf("mt", "md")
                "mn" -> listOf("mn", "m")
                "td" -> listOf("td", "d", "t")
                "rd" -> listOf("rd")
                "ld" -> listOf("ld")
                "df" -> listOf("df", "dv")
                "jnt" -> listOf("jnt", "pnt", "pnd", "gnt")
                else -> listOf("")
            }
            val next = ArrayList<String>(partials.size * choices.size)
            for (p in partials) {
                for (c in choices) {
                    val merged = if (c.isNotEmpty() && p.endsWith(c.first())) {
                        p + c.drop(1)
                    } else {
                        p + c
                    }
                    if (!next.contains(merged)) next.add(merged)
                }
            }
            partials = next.take(8)
        }
        return partials
    }

    private fun firstVowelConstraint(firstTok: String): String? {
        return when (firstTok) {
            "a" -> "ae"
            "e" -> "eiy"
            "i" -> "iy"
            "o" -> "oa"
            "u" -> "uow"
            "ea" -> "ea"
            "ie" -> "ie"
            else -> null
        }
    }

    private fun scoreExpressedVowels(tokens: List<String>, word: String): Float {
        var checks = 0
        var hits = 0
        var searchFrom = 0
        for (idx in tokens.indices) {
            val expectedChars = when (tokens[idx]) {
                "a" -> "a"
                "e" -> "eiy"
                "i" -> "iy"
                "o" -> "oa"
                "u" -> "uow"
                else -> null
            }
            if (expectedChars != null) {
                checks++
                val matchIdx = word.indexOfAny(expectedChars.toCharArray(), startIndex = searchFrom)
                if (matchIdx >= 0) {
                    hits++
                    searchFrom = minOf(word.length, matchIdx + 1)
                }
            }
        }
        return if (checks == 0) 0.75f else hits.toFloat() / checks.toFloat()
    }

    /**
     * Direct grapheme-phoneme synthesizer from Gregg DJS strokes into readable English spelling.
     */
    fun synthesizePurePhoneticSpelling(norm: String): String {
        val clean = norm.replace("-/-", "-").replace("/", "-")
        val tokens = clean.split("-").filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return ""

        val sb = StringBuilder()
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            val next = tokens.getOrNull(i + 1)
            val isLast = i == tokens.lastIndex
            val isFirst = i == 0

            // Handle diphthongs (a-u -> ou, o-e -> oi, e-u -> u)
            if (tok == "a" && next == "u") {
                sb.append("ou")
                i += 2
                continue
            }
            if (tok == "o" && next == "e") {
                sb.append("oi")
                i += 2
                continue
            }
            if (tok == "e" && next == "u") {
                sb.append("u")
                i += 2
                continue
            }
            // Initial u + vowel in Gregg DJS represents 'w' (e.g., u-a-t -> wait, u-e -> we)
            if (isFirst && tok == "u" && next in setOf("a", "e", "i", "o")) {
                sb.append("w")
                i++
                continue
            }

            val piece = when (tok) {
                "a" -> "a"
                "e" -> if (isLast && tokens.size >= 3) "y" else "e"
                "i" -> if (isLast) "y" else "i"
                "o" -> "o"
                "u" -> "oo"
                "ea" -> "ea"
                "ie" -> "ie"
                "ye" -> if (isLast) "ily" else "ye"
                "ya" -> "ya"
                "h" -> if (isFirst) "h" else if (isLast) "ing" else "h"
                "w" -> "w"
                "k" -> when {
                    isFirst && next !in setOf("a", "e", "i", "o", "u", "r", "l") -> "con"
                    next in setOf("a", "o", "u", "l", "r") -> "c"
                    else -> "k"
                }
                "g" -> "g"
                "r" -> "r"
                "l" -> "l"
                "n" -> if (isFirst && next !in setOf("a", "e", "i", "o", "u")) "in" else "n"
                "m" -> if (isLast && tokens.size >= 3) "ment" else "m"
                "t" -> "t"
                "d" -> "d"
                "p" -> "p"
                "b" -> if (isLast && tokens.size >= 3) "able" else "b"
                "f" -> if (isLast && tokens.size >= 3) "ful" else "f"
                "v" -> "v"
                "s" -> "s"
                "x" -> "x"
                "sh" -> if (isLast && tokens.size >= 2) "tion" else "sh"
                "ch" -> "ch"
                "j" -> if (isLast && tokens.size >= 3) "age" else "j"
                "th" -> "th"
                "ng" -> "ng"
                "nk" -> "nk"
                "tn" -> "ten"
                "tm" -> "tem"
                "nt" -> "nd"
                "mt" -> "md"
                "mn" -> "men"
                "td" -> "ted"
                "rd" -> "rd"
                "ld" -> "ld"
                "df" -> "def"
                "jnt" -> "gent"
                else -> tok
            }
            sb.append(piece)
            i++
        }
        return sb.toString()
    }
}
