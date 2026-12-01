package it.tuoprogetto.copione

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressiveHintManagerTest {

    @Test
    fun revealsHintsAtConfiguredSilenceThresholds() = runTest {
        val manager = manager()
        manager.begin(1L, "Essere o non essere", enabled = true, HintTimings(4, 8, 12))
        assertFalse(manager.state.value.timerRunning)
        manager.onRecognizerReady(1L)
        runCurrent()

        assertEquals(HintLevel.NONE, manager.state.value.level)
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(HintLevel.FIRST_WORD, manager.state.value.level)
        assertEquals("Essere", manager.state.value.suggestion)

        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(HintLevel.FIRST_WORDS, manager.state.value.level)
        assertEquals("Essere o non essere", manager.state.value.suggestion)

        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(HintLevel.FULL_LINE, manager.state.value.level)
        assertEquals("Essere o non essere", manager.state.value.suggestion)
        assertTrue(manager.state.value.isAutomatic)
        assertFalse(manager.state.value.timerRunning)
    }

    @Test
    fun speechPausesCountdownAndSilenceAccumulatesAcrossSpeech() = runTest {
        val manager = manager()
        manager.begin(2L, "Una battuta con più parole", enabled = true, HintTimings())
        manager.onRecognizerReady(2L)
        runCurrent()
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(HintLevel.FIRST_WORD, manager.state.value.level)

        manager.onSpeechStarted(2L)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(HintLevel.FIRST_WORD, manager.state.value.level)
        assertFalse(manager.state.value.timerRunning)

        manager.onSpeechEnded(2L)
        runCurrent()
        assertTrue(manager.state.value.timerRunning)
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(HintLevel.FIRST_WORDS, manager.state.value.level)
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(HintLevel.FULL_LINE, manager.state.value.level)
    }

    @Test
    fun recoverableRecognitionErrorDoesNotResetHintCountdown() = runTest {
        val manager = manager()
        manager.begin(3L, "La mia battuta", enabled = true, HintTimings())
        manager.onRecognizerReady(3L)
        runCurrent()
        advanceTimeBy(2_000)
        manager.onRecognitionError(3L)
        runCurrent()
        assertTrue(manager.state.value.timerRunning)
        assertEquals(2_000L, manager.state.value.elapsedSilenceMillis)

        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(HintLevel.FIRST_WORD, manager.state.value.level)
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(HintLevel.FIRST_WORDS, manager.state.value.level)
    }

    @Test
    fun keepsProgressiveHintLevelAcrossRecognitionRetries() = runTest {
        val manager = manager()
        manager.begin(8L, "Questa è una battuta lunga", enabled = true, HintTimings())
        manager.onRecognizerReady(8L)
        runCurrent()
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(HintLevel.FIRST_WORD, manager.state.value.level)

        manager.onRecognitionError(8L)
        assertTrue(manager.state.value.timerRunning)
        assertEquals(4_000L, manager.state.value.elapsedSilenceMillis)
        advanceTimeBy(1_000)
        assertEquals(HintLevel.FIRST_WORD, manager.state.value.level)

        manager.begin(8L, "Questa è una battuta lunga", enabled = true, HintTimings())
        manager.onRecognizerReady(8L)
        runCurrent()
        assertTrue(manager.state.value.timerRunning)
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(HintLevel.FIRST_WORDS, manager.state.value.level)

        manager.begin(9L, "Una nuova battuta", enabled = true, HintTimings())
        assertEquals(HintLevel.NONE, manager.state.value.level)
        assertFalse(manager.state.value.timerRunning)
        manager.onRecognitionError(8L)
        runCurrent()
        assertFalse(manager.state.value.timerRunning)
        assertEquals(HintLevel.NONE, manager.state.value.level)
        manager.onRecognizerReady(9L)
        runCurrent()
        assertTrue(manager.state.value.timerRunning)
        manager.cancel()
        advanceTimeBy(20_000)
        runCurrent()
        assertNull(manager.state.value.lineId)
        assertEquals(HintLevel.NONE, manager.state.value.level)
        assertFalse(manager.state.value.timerRunning)
    }

    @Test
    fun manualHintIsNotAutomaticAndEmptyLineDoesNotStartTimer() = runTest {
        val manager = manager()
        manager.begin(4L, "Questa è la battuta", enabled = false, HintTimings())
        manager.showManualHint(4L)
        assertEquals(HintLevel.FULL_LINE, manager.state.value.level)
        assertEquals("Questa è la battuta", manager.state.value.suggestion)
        assertFalse(manager.state.value.isAutomatic)

        manager.begin(5L, "   ", enabled = true, HintTimings())
        manager.onRecognizerReady(5L)
        runCurrent()
        advanceTimeBy(20_000)
        assertEquals(HintLevel.NONE, manager.state.value.level)
        assertNull(manager.state.value.suggestion)
        assertFalse(manager.state.value.timerRunning)
    }

    @Test
    fun cancellationAndStaleLineEventsCannotRevealHints() = runTest {
        val manager = manager()
        manager.begin(6L, "Batti questa", enabled = true, HintTimings())
        manager.onRecognizerReady(6L)
        runCurrent()
        advanceTimeBy(2_000)
        manager.begin(7L, "Nuova battuta", enabled = true, HintTimings())
        assertEquals(HintLevel.NONE, manager.state.value.level)
        assertEquals(0L, manager.state.value.elapsedSilenceMillis)
        assertFalse(manager.state.value.timerRunning)
        manager.onRecognizerReady(6L)
        runCurrent()
        assertFalse(manager.state.value.timerRunning)
        manager.onRecognizerReady(7L)
        runCurrent()
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(HintLevel.FIRST_WORD, manager.state.value.level)

        manager.cancel()
        advanceTimeBy(20_000)
        assertNull(manager.state.value.lineId)
        assertFalse(manager.state.value.timerRunning)
    }

    @Test
    fun timingsMustBePositiveAndStrictlyIncreasing() {
        assertFalse(HintTimings(0, 8, 12).isValid())
        assertFalse(HintTimings(4, 4, 12).isValid())
        assertFalse(HintTimings(4, 8, 8).isValid())
        assertTrue(HintTimings(4, 8, 12).isValid())
    }

    private fun TestScope.manager() =
        ProgressiveHintManager(backgroundScope) { testScheduler.currentTime }
}
