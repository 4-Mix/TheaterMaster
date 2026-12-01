package it.tuoprogetto.copione

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechRecognitionManagerTest {

    private class FakeDriver(
        override var available: Boolean = true,
        var permissionGranted: Boolean = true
    ) : RecognitionDriver {
        var callbacks: RecognitionCallbacks? = null
        var startCalls = 0
        var cancelCalls = 0
        var stopCalls = 0
        var destroyed = false

        override fun hasRecordAudioPermission() = permissionGranted
        override fun start(callbacks: RecognitionCallbacks) {
            startCalls++
            this.callbacks = callbacks
        }
        override fun stopListening() {
            stopCalls++
        }
        override fun cancel() {
            cancelCalls++
        }
        override fun destroy() {
            destroyed = true
        }
    }

    @Test
    fun transitionsFromWaitingForTtsToFinalTranscript() {
        val driver = FakeDriver()
        val manager = SpeechRecognitionManager(driver)
        var finalResult: String? = null

        manager.waitingForTts()
        assertEquals(RecognitionPhase.WAITING_FOR_TTS, manager.state.value.phase)

        assertTrue(manager.startListening { finalResult = it })
        assertEquals(RecognitionPhase.LISTENING, manager.state.value.phase)
        val callbacks = driver.callbacks!!
        callbacks.onPartial("Essere")
        assertEquals("Essere", manager.state.value.partialText)

        callbacks.onEndOfSpeech()
        assertEquals(RecognitionPhase.PROCESSING, manager.state.value.phase)
        callbacks.onResults("Essere o non essere")

        assertEquals(RecognitionPhase.COMPLETED, manager.state.value.phase)
        assertEquals("Essere o non essere", manager.state.value.finalText)
        assertEquals("Essere o non essere", finalResult)
    }

    @Test
    fun errorsRemainRetryableAndDoNotProduceFinalResult() {
        val driver = FakeDriver()
        val manager = SpeechRecognitionManager(driver)
        var finalCount = 0
        var failure: RecognitionEvent.Failure? = null

        assertTrue(manager.startListening(
            onEvent = { event ->
                if (event is RecognitionEvent.Failure) failure = event
            }
        ) { finalCount++ })
        val firstCallbacks = driver.callbacks!!
        firstCallbacks.onPartial("Risultato parziale")
        firstCallbacks.onError("Timeout", recoverable = true)
        assertEquals(RecognitionPhase.ERROR, manager.state.value.phase)
        assertEquals("Timeout", manager.state.value.error)
        assertTrue(manager.state.value.recoverable)
        assertTrue(failure?.recoverable == true)
        assertEquals("Risultato parziale", manager.state.value.partialText)
        assertEquals(0, finalCount)

        manager.setRetrying(true)
        assertTrue(manager.state.value.retrying)
        assertTrue(manager.startListening { finalCount++ })
        assertEquals("", manager.state.value.partialText)
        assertFalse(manager.state.value.retrying)
        driver.callbacks!!.onResults("Risposta")
        assertEquals(1, finalCount)
    }

    @Test
    fun lateResultsFromAnEndedRecognitionSessionCannotReplaceTheRetry() {
        val driver = FakeDriver()
        val manager = SpeechRecognitionManager(driver)

        assertTrue(manager.startListening {})
        val oldCallbacks = driver.callbacks!!
        oldCallbacks.onError("Timeout", recoverable = true)

        assertTrue(manager.startListening {})
        val currentCallbacks = driver.callbacks!!
        assertEquals(2, driver.startCalls)

        oldCallbacks.onResults("Risultato tardivo")
        assertEquals(RecognitionPhase.LISTENING, manager.state.value.phase)
        assertEquals("", manager.state.value.finalText)

        currentCallbacks.onResults("Risultato corretto")
        assertEquals(RecognitionPhase.COMPLETED, manager.state.value.phase)
        assertEquals("Risultato corretto", manager.state.value.finalText)
    }

    @Test
    fun activeRecognitionCannotBeStartedTwice() {
        val driver = FakeDriver()
        val manager = SpeechRecognitionManager(driver)

        assertTrue(manager.startListening {})
        assertFalse(manager.startListening {})
        assertEquals(1, driver.startCalls)
    }

    @Test
    fun duplicateFinalCallbacksCannotAdvanceTwice() {
        val driver = FakeDriver()
        val manager = SpeechRecognitionManager(driver)
        var advanceCount = 0

        assertTrue(manager.startListening { advanceCount++ })
        val callbacks = driver.callbacks!!
        callbacks.onResults("Risposta")
        callbacks.onResults("Risposta ripetuta")

        assertEquals(1, advanceCount)
        assertEquals("Risposta", manager.state.value.finalText)
    }

    @Test
    fun cancellationIgnoresLateCallbacksAndResetsState() {
        val driver = FakeDriver()
        val manager = SpeechRecognitionManager(driver)
        var finalResult: String? = null

        assertTrue(manager.startListening { finalResult = it })
        val callbacks = driver.callbacks!!
        manager.cancel()
        callbacks.onResults("Risultato tardivo")

        assertEquals(RecognitionPhase.IDLE, manager.state.value.phase)
        assertEquals("", manager.state.value.finalText)
        assertNull(finalResult)
        assertEquals(1, driver.cancelCalls)
    }

    @Test
    fun unavailableServiceOrPermissionIsReported() {
        val unavailable = SpeechRecognitionManager(FakeDriver(available = false))
        assertFalse(unavailable.startListening {})
        assertEquals(RecognitionPhase.ERROR, unavailable.state.value.phase)

        val noPermission = SpeechRecognitionManager(FakeDriver(permissionGranted = false))
        assertFalse(noPermission.startListening {})
        assertEquals("Permesso microfono non concesso.", noPermission.state.value.error)
    }

    @Test
    fun stopAndReleaseManageDriverLifecycle() {
        val driver = FakeDriver()
        val manager = SpeechRecognitionManager(driver)

        assertTrue(manager.startListening {})
        manager.stopListening()
        assertEquals(RecognitionPhase.PROCESSING, manager.state.value.phase)
        assertEquals(1, driver.stopCalls)

        manager.release()
        assertTrue(driver.destroyed)
        assertFalse(manager.startListening {})
    }
}
