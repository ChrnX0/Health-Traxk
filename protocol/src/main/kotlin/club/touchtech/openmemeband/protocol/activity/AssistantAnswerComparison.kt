package club.touchtech.openmemeband.protocol.activity

import java.security.MessageDigest
import java.text.Normalizer

/**
 * Local, deterministic comparison of two AI answers to the same question and the same data
 * (idea 053). It only measures word overlap between sentences: it never checks whether either
 * answer is correct, and the UI must say so.
 *
 * - Agreements pair each sentence of the first answer with the most similar unused sentence of the
 *   second when their content words overlap enough (Jaccard similarity).
 * - Sentences without a pair are listed as only in one answer.
 * - Sentences with hedging words ("talvez", "may", "não é possível"...) are listed as uncertainty.
 */
public object AssistantAnswerComparison {
    /** Minimum Jaccard similarity of content words for two sentences to count as agreeing. */
    public const val AGREEMENT_THRESHOLD: Double = 0.3

    public data class Agreement(val first: String, val second: String, val similarity: Double)

    public data class Result(
        val agreements: List<Agreement>,
        val onlyFirst: List<String>,
        val onlySecond: List<String>,
        val uncertainFirst: List<String>,
        val uncertainSecond: List<String>,
        /** Jaccard similarity of all content words of both answers, 0.0–1.0. */
        val overallSimilarity: Double,
    )

    // Short function words in Portuguese and English that would inflate the overlap.
    private val stopWords = setOf(
        "the", "and", "for", "are", "was", "were", "with", "this", "that", "these", "those", "from", "have", "has",
        "had", "not", "but", "you", "your", "its", "can", "will", "would", "there", "their", "than", "then", "also",
        "into", "about", "which", "what", "when", "how", "more", "less", "some", "any", "all", "our", "they",
        "que", "com", "para", "por", "uma", "uns", "umas", "dos", "das", "nos", "nas", "pelo", "pela", "pelos",
        "pelas", "como", "mais", "menos", "mas", "sao", "foi", "era", "ser", "esta", "este", "isso", "isto", "essa",
        "esse", "seu", "sua", "seus", "suas", "ao", "aos", "entre", "sobre", "tambem", "ja", "muito", "pouco", "voce",
        "ele", "ela", "eles", "elas", "num", "numa", "onde", "quando", "qual", "quais", "tem", "ter", "houve", "ha",
    )

    // Hedging markers, matched on the accent-free, lower-case sentence.
    private val uncertaintyMarkers = listOf(
        "talvez", "pode ", "podem ", "poderia", "possivel", "possivelmente", "provavel", "provavelmente",
        "incerto", "incerteza", "nao e possivel", "nao da para", "nao ha como", "limitac", "sugere", "parece",
        "estimad", "aproximad", "nao confirm",
        "may ", "might", "could", "possibly", "probably", "likely", "uncertain", "unclear", "not possible",
        "cannot determine", "limitation", "suggest", "appears", "seems", "estimate", "approximate",
    )

    /** Splits an answer into trimmed sentences, dropping Markdown bullets, headings and very short fragments. */
    public fun sentences(answer: String): List<String> =
        answer.split('\n')
            .flatMap { line -> line.split(Regex("(?<=[.!?;])\\s+")) }
            .map { it.trim().replace(Regex("^(?:[-*•>#]+|\\d+[.)])\\s*"), "").trim() }
            .filter { tokens(it).size >= 3 }

    /** Lower-case, accent-free content words; numbers are always kept because they carry measurements. */
    public fun tokens(text: String): Set<String> =
        normalize(text).split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() && (it.any(Char::isDigit) || (it.length >= 3 && it !in stopWords)) }
            .toSet()

    public fun isUncertain(sentence: String): Boolean {
        val normalized = " " + normalize(sentence).replace(Regex("[^a-z0-9]+"), " ") + " "
        return uncertaintyMarkers.any { marker -> normalized.contains(" $marker") }
    }

    public fun similarity(first: Set<String>, second: Set<String>): Double {
        if (first.isEmpty() && second.isEmpty()) return 0.0
        val union = (first + second).size
        return (first intersect second).size.toDouble() / union
    }

    public fun compare(
        first: String,
        second: String,
        threshold: Double = AGREEMENT_THRESHOLD,
        maxItems: Int = 8,
    ): Result {
        val a = sentences(first)
        val b = sentences(second)
        val bTokens = b.map(::tokens)
        val usedB = BooleanArray(b.size)
        val agreements = mutableListOf<Agreement>()
        val onlyFirst = mutableListOf<String>()
        for (sentence in a) {
            val words = tokens(sentence)
            var best = -1
            var bestScore = 0.0
            for (j in b.indices) {
                if (usedB[j]) continue
                val score = similarity(words, bTokens[j])
                if (score > bestScore) {
                    best = j
                    bestScore = score
                }
            }
            if (best >= 0 && bestScore >= threshold) {
                usedB[best] = true
                agreements += Agreement(sentence, b[best], bestScore)
            } else {
                onlyFirst += sentence
            }
        }
        val onlySecond = b.filterIndexed { index, _ -> !usedB[index] }
        val limit = maxItems.coerceAtLeast(0)
        return Result(
            agreements = agreements.sortedByDescending { it.similarity }.take(limit),
            onlyFirst = onlyFirst.take(limit),
            onlySecond = onlySecond.take(limit),
            uncertainFirst = a.filter(::isUncertain).take(limit),
            uncertainSecond = b.filter(::isUncertain).take(limit),
            overallSimilarity = similarity(tokens(first), tokens(second)),
        )
    }

    /**
     * Short reference (12 hex chars of SHA-256) for the exact question and data sent, so both answers
     * can be shown as coming from the same version of the data.
     */
    public fun fingerprint(question: String, payload: String?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(question.encodeToByteArray())
        digest.update(0)
        payload?.let { digest.update(it.encodeToByteArray()) }
        return digest.digest().take(6).joinToString("") { "%02x".format(it) }
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
}
