package it.tuoprogetto.copione

import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

enum class WordDifferenceType {
    MISSING,
    ADDED,
    REPLACED
}

data class WordDifference(
    val type: WordDifferenceType,
    val expectedWord: String? = null,
    val recognizedWord: String? = null
)

data class LineMatchResult(
    val scorePercent: Int,
    val editDistance: Int,
    val expectedWordCount: Int,
    val recognizedWordCount: Int,
    val differences: List<WordDifference>
)

data class LineVerificationState(
    val transcript: String = "",
    val partialTranscript: String = "",
    val previewTranscript: String = "",
    val result: LineMatchResult? = null,
    val autoAdvanced: Boolean = false,
    val manuallyAdvanced: Boolean = false
) {
    val advanced: Boolean get() = autoAdvanced || manuallyAdvanced
}

object LineMatcher {
    const val DEFAULT_THRESHOLD_PERCENT = 85

    private val tokenPattern = Regex("[\\p{L}\\p{M}\\p{N}]+(?:['’][\\p{L}\\p{M}\\p{N}]+)*")
    private val whitespacePattern = Regex("\\s+")
    private val combiningMarksPattern = Regex("\\p{M}+")

    private data class Token(val text: String, val normalized: String, val start: Int, val end: Int)

    fun compare(expected: String, recognized: String): LineMatchResult {
        val expectedTokens = tokens(expected)
        val recognizedTokens = tokens(recognized)
        val distances = Array(expectedTokens.size + 1) { IntArray(recognizedTokens.size + 1) }

        for (i in 0..expectedTokens.size) distances[i][0] = i
        for (j in 0..recognizedTokens.size) distances[0][j] = j

        for (i in 1..expectedTokens.size) {
            for (j in 1..recognizedTokens.size) {
                val substitutionCost =
                    if (expectedTokens[i - 1].normalized == recognizedTokens[j - 1].normalized) 0 else 1
                distances[i][j] = minOf(
                    distances[i - 1][j - 1] + substitutionCost,
                    distances[i - 1][j] + 1,
                    distances[i][j - 1] + 1
                )
            }
        }

        val differences = mutableListOf<WordDifference>()
        var i = expectedTokens.size
        var j = recognizedTokens.size
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 &&
                expectedTokens[i - 1].normalized == recognizedTokens[j - 1].normalized &&
                distances[i][j] == distances[i - 1][j - 1]
            ) {
                i--
                j--
            } else if (i > 0 && j > 0 && distances[i][j] == distances[i - 1][j - 1] + 1) {
                differences += WordDifference(
                    type = WordDifferenceType.REPLACED,
                    expectedWord = expectedTokens[i - 1].text,
                    recognizedWord = recognizedTokens[j - 1].text
                )
                i--
                j--
            } else if (i > 0 && distances[i][j] == distances[i - 1][j] + 1) {
                differences += WordDifference(
                    type = WordDifferenceType.MISSING,
                    expectedWord = expectedTokens[i - 1].text
                )
                i--
            } else {
                differences += WordDifference(
                    type = WordDifferenceType.ADDED,
                    recognizedWord = recognizedTokens[j - 1].text
                )
                j--
            }
        }

        val distance = distances[expectedTokens.size][recognizedTokens.size]
        val score = if (expectedTokens.isEmpty()) {
            0
        } else {
            ((expectedTokens.size - distance).coerceAtLeast(0) * 100.0 / expectedTokens.size).roundToInt()
        }
        return LineMatchResult(
            scorePercent = score,
            editDistance = distance,
            expectedWordCount = expectedTokens.size,
            recognizedWordCount = recognizedTokens.size,
            differences = differences.asReversed()
        )
    }

    /**
     * Joins recognizer output from separate attempts, removing repeated prefixes and suffixes.
     * When an attempt looks like a complete rereading, the candidate closer to the expected line
     * wins so a repeated line does not accumulate duplicate words.
     */
    fun mergeTranscripts(previous: String, next: String, expected: String): String {
        val oldText = previous.trim().replace(whitespacePattern, " ")
        val newText = next.trim().replace(whitespacePattern, " ")
        if (oldText.isEmpty()) return newText
        if (newText.isEmpty()) return oldText

        val oldTokens = tokens(oldText)
        val newTokens = tokens(newText)
        if (oldTokens.isEmpty()) return newText
        if (newTokens.isEmpty()) return oldText
        val oldWords = oldTokens.map { it.normalized }
        val newWords = newTokens.map { it.normalized }

        if (isPrefix(oldWords, newWords)) return newText
        if (isPrefix(newWords, oldWords)) return oldText

        val overlap = (minOf(oldWords.size, newWords.size) downTo 1)
            .firstOrNull { count ->
                oldWords.takeLast(count) == newWords.take(count)
            } ?: 0
        val merged = if (overlap == 0) {
            "$oldText $newText"
        } else {
            val suffixStart = newTokens[overlap - 1].end
            "$oldText ${newText.substring(suffixStart).trimStart()}"
        }.trim()

        if (expected.isBlank()) return merged
        val mergedScore = compare(expected, merged).scorePercent
        val newScore = compare(expected, newText).scorePercent
        return if (newScore > mergedScore) newText else merged
    }

    private fun isPrefix(prefix: List<String>, words: List<String>): Boolean =
        prefix.size <= words.size && prefix.indices.all { prefix[it] == words[it] }

    private fun tokens(text: String): List<Token> =
        tokenPattern.findAll(text).map { match ->
            Token(
                text = match.value,
                normalized = normalize(match.value),
                start = match.range.first,
                end = match.range.last + 1
            )
        }.toList()

    private fun normalize(text: String): String =
        Normalizer.normalize(text.replace('’', '\''), Normalizer.Form.NFD)
            .replace(combiningMarksPattern, "")
            .lowercase(Locale.ROOT)
}

class LineVerificationSession(
    private val expectedLine: String,
    private val thresholdPercent: Int = LineMatcher.DEFAULT_THRESHOLD_PERCENT
) {
    var state: LineVerificationState = LineVerificationState()
        private set

    init {
        require(thresholdPercent in 1..100) { "La soglia di corrispondenza deve essere tra 1 e 100." }
    }

    fun beginAttempt(): LineVerificationState {
        if (!state.advanced) {
            state = state.copy(
                partialTranscript = "",
                previewTranscript = state.transcript
            )
        }
        return state
    }

    fun updatePartial(text: String): LineVerificationState {
        if (!state.advanced) {
            val partial = text.trim()
            state = state.copy(
                partialTranscript = partial,
                previewTranscript = LineMatcher.mergeTranscripts(state.transcript, partial, expectedLine)
            )
        }
        return state
    }

    fun recordIncomplete(text: String): LineVerificationState {
        if (state.advanced) return state
        val partial = text.ifBlank { state.partialTranscript }
        val transcript = LineMatcher.mergeTranscripts(state.transcript, partial, expectedLine)
        state = state.copy(
            transcript = transcript,
            partialTranscript = "",
            previewTranscript = transcript,
            result = transcript.takeIf { it.isNotBlank() }?.let { LineMatcher.compare(expectedLine, it) }
        )
        return state
    }

    /** Returns true only for the first final result meeting the score threshold. */
    fun submitFinal(text: String): Boolean {
        if (state.advanced) return false
        val resultText = text.ifBlank { state.partialTranscript }
        val transcript = LineMatcher.mergeTranscripts(state.transcript, resultText, expectedLine)
        val match = LineMatcher.compare(expectedLine, transcript)
        val accepted = match.scorePercent >= thresholdPercent
        state = state.copy(
            transcript = transcript,
            partialTranscript = "",
            previewTranscript = transcript,
            result = match,
            autoAdvanced = accepted
        )
        return accepted
    }

    fun repeatFromStart(): LineVerificationState {
        if (!state.advanced) state = LineVerificationState()
        return state
    }

    /** Returns false if either this line has already advanced or there is no turn to advance. */
    fun advanceManually(): Boolean {
        if (state.advanced) return false
        state = state.copy(
            partialTranscript = "",
            previewTranscript = state.transcript,
            manuallyAdvanced = true
        )
        return true
    }
}
