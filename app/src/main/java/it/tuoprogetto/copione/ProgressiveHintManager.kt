package it.tuoprogetto.copione

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class HintLevel {
    NONE,
    FIRST_WORD,
    FIRST_WORDS,
    FULL_LINE;

    val label: String
        get() = when (this) {
            NONE -> "nessun aiuto"
            FIRST_WORD -> "prima parola"
            FIRST_WORDS -> "prime parole"
            FULL_LINE -> "battuta completa"
        }
}

data class HintTimings(
    val firstWordSeconds: Int = 4,
    val firstWordsSeconds: Int = 8,
    val fullLineSeconds: Int = 12
) {
    fun isValid(): Boolean =
        firstWordSeconds > 0 &&
            firstWordsSeconds > firstWordSeconds &&
            fullLineSeconds > firstWordsSeconds
}

data class ProgressiveHintState(
    val lineId: Long? = null,
    val level: HintLevel = HintLevel.NONE,
    val suggestion: String? = null,
    val elapsedSilenceMillis: Long = 0L,
    val timerRunning: Boolean = false,
    val monitoringActive: Boolean = false,
    val speechActive: Boolean = false,
    val isAutomatic: Boolean = false
)

/**
 * Shows visual hints during silence. SpeechRecognizer speech callbacks pause and resume this
 * independent timer; they are only an estimate of speech activity, not continuous voice detection.
 */
class ProgressiveHintManager(
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val _state = MutableStateFlow(ProgressiveHintState())
    private var lineText = ""
    private var timings = HintTimings()
    private var monitoringEnabled = false
    private var silenceClockStarted = false
    private var speechActive = false
    private var accumulatedSilenceMillis = 0L
    private var resumedAtMillis = 0L
    private var timerVersion = 0L
    private var timerJob: Job? = null

    val state: StateFlow<ProgressiveHintState> = _state.asStateFlow()

    fun begin(lineId: Long, text: String, enabled: Boolean, newTimings: HintTimings) {
        require(newTimings.isValid()) { "Gli intervalli dei suggerimenti devono essere crescenti e positivi." }
        val normalized = text.trim()
        val sameLine = _state.value.lineId == lineId && lineText == normalized

        if (sameLine && _state.value.timerRunning && timings != newTimings) pauseTimer()
        timings = newTimings
        if (!sameLine) {
            stopTimer()
            lineText = normalized
            monitoringEnabled = enabled && normalized.isNotEmpty()
            silenceClockStarted = false
            speechActive = false
            accumulatedSilenceMillis = 0L
            _state.value = ProgressiveHintState(
                lineId = lineId,
                monitoringActive = monitoringEnabled
            )
            return
        }

        if (enabled && normalized.isNotEmpty()) {
            monitoringEnabled = true
            if (silenceClockStarted && !speechActive && !_state.value.timerRunning) {
                resumeTimer()
            }
        } else {
            monitoringEnabled = false
            pauseTimer()
        }
        _state.update { it.copy(monitoringActive = monitoringEnabled) }
    }

    fun onRecognizerReady(lineId: Long) {
        if (!isCurrentLine(lineId) || silenceClockStarted) return
        silenceClockStarted = true
        if (monitoringEnabled && !speechActive) resumeTimer()
    }

    fun onSpeechStarted(lineId: Long) {
        if (!isCurrentLine(lineId) || speechActive) return
        silenceClockStarted = true
        speechActive = true
        if (monitoringEnabled) pauseTimer()
        _state.update { it.copy(speechActive = true) }
    }

    fun onPartialResult(lineId: Long, text: String) {
        if (text.isNotBlank()) onSpeechStarted(lineId)
    }

    /** Resume the cumulative silence clock after recognizer-reported speech activity. */
    fun onSpeechEnded(lineId: Long) {
        if (!isCurrentLine(lineId)) return
        val wasSpeechActive = speechActive
        silenceClockStarted = true
        speechActive = false
        if (!monitoringEnabled) {
            _state.update { it.copy(speechActive = false) }
            return
        }
        if (!wasSpeechActive && _state.value.timerRunning) {
            _state.update { it.copy(speechActive = false) }
            return
        }
        _state.update { it.copy(speechActive = false) }
        resumeTimer()
    }

    fun onRecognitionError(lineId: Long) {
        if (!isCurrentLine(lineId)) return
        if (speechActive) {
            onSpeechEnded(lineId)
        } else if (silenceClockStarted && monitoringEnabled && !_state.value.timerRunning) {
            resumeTimer()
        }
    }

    fun onRecognitionCancelled(lineId: Long) = onRecognitionError(lineId)

    fun onRecognitionCompleted(lineId: Long) {
        if (!isCurrentLine(lineId)) return
        speechActive = false
        monitoringEnabled = false
        pauseTimer()
        _state.update { it.copy(monitoringActive = false, speechActive = false) }
    }

    fun showManualHint(lineId: Long) {
        if (!isCurrentLine(lineId) || lineText.isBlank()) return
        monitoringEnabled = false
        pauseTimer()
        _state.update {
            it.copy(
                level = HintLevel.FULL_LINE,
                suggestion = lineText,
                timerRunning = false,
                monitoringActive = false,
                speechActive = speechActive,
                isAutomatic = false
            )
        }
    }

    fun cancel() {
        stopTimer()
        lineText = ""
        monitoringEnabled = false
        silenceClockStarted = false
        speechActive = false
        accumulatedSilenceMillis = 0L
        _state.value = ProgressiveHintState()
    }

    private fun isCurrentLine(lineId: Long): Boolean =
        _state.value.lineId == lineId && lineText.isNotEmpty()

    private fun elapsedNow(): Long =
        accumulatedSilenceMillis + (nowMillis() - resumedAtMillis).coerceAtLeast(0L)

    private fun pauseTimer() {
        if (_state.value.timerRunning) accumulatedSilenceMillis = elapsedNow()
        timerVersion++
        timerJob?.cancel()
        timerJob = null
        _state.update {
            it.copy(
                timerRunning = false,
                elapsedSilenceMillis = accumulatedSilenceMillis
            )
        }
    }

    private fun stopTimer() {
        timerVersion++
        timerJob?.cancel()
        timerJob = null
        _state.update { it.copy(timerRunning = false) }
    }

    private fun resumeTimer() {
        if (!monitoringEnabled || speechActive || lineText.isBlank()) return
        timerVersion++
        val version = timerVersion
        timerJob?.cancel()
        resumedAtMillis = nowMillis()
        _state.update {
            it.copy(
                timerRunning = true,
                elapsedSilenceMillis = accumulatedSilenceMillis,
                monitoringActive = true,
                speechActive = false
            )
        }
        timerJob = scope.launch {
            while (isActive && version == timerVersion) {
                val elapsed = elapsedNow()
                val next = nextHint()
                if (next == null) {
                    monitoringEnabled = false
                    _state.update { it.copy(timerRunning = false, monitoringActive = false) }
                    timerJob = null
                    return@launch
                }

                if (elapsed >= next.second) {
                    reveal(next.first, elapsed)
                    continue
                }

                _state.update { it.copy(elapsedSilenceMillis = elapsed) }
                val untilHint = next.second - elapsed
                delay(minOf(TICK_MILLIS, untilHint.coerceAtLeast(1L)))
            }
        }
    }

    private fun nextHint(): Pair<HintLevel, Long>? {
        val (level, seconds) = when (_state.value.level) {
            HintLevel.NONE -> HintLevel.FIRST_WORD to timings.firstWordSeconds
            HintLevel.FIRST_WORD -> HintLevel.FIRST_WORDS to timings.firstWordsSeconds
            HintLevel.FIRST_WORDS -> HintLevel.FULL_LINE to timings.fullLineSeconds
            HintLevel.FULL_LINE -> return null
        }
        return level to seconds * 1_000L
    }

    private fun reveal(level: HintLevel, elapsed: Long) {
        val words = lineText.split(WHITESPACE).filter { it.isNotEmpty() }
        val suggestion = when (level) {
            HintLevel.NONE -> null
            HintLevel.FIRST_WORD -> words.take(1).joinToString(" ")
            HintLevel.FIRST_WORDS -> words.take(HINT_WORD_COUNT).joinToString(" ")
            HintLevel.FULL_LINE -> lineText
        }
        _state.update {
            it.copy(
                level = level,
                suggestion = suggestion,
                elapsedSilenceMillis = elapsed,
                timerRunning = level != HintLevel.FULL_LINE,
                isAutomatic = true
            )
        }
        if (level == HintLevel.FULL_LINE) {
            monitoringEnabled = false
            timerVersion++
            timerJob = null
        }
    }

    private companion object {
        const val HINT_WORD_COUNT = 4
        const val TICK_MILLIS = 250L
        val WHITESPACE = Regex("\\s+")
    }
}
