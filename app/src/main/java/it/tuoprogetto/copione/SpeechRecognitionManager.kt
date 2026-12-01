package it.tuoprogetto.copione

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RecognitionPhase {
    IDLE,
    WAITING_FOR_TTS,
    LISTENING,
    PROCESSING,
    COMPLETED,
    ERROR
}

data class RecognitionState(
    val phase: RecognitionPhase = RecognitionPhase.IDLE,
    val partialText: String = "",
    val finalText: String = "",
    val error: String? = null,
    val speechActive: Boolean = false,
    val recoverable: Boolean = false,
    val retrying: Boolean = false
)

sealed interface RecognitionEvent {
    data object Ready : RecognitionEvent
    data object SpeechStarted : RecognitionEvent
    data class AudioLevel(val rmsDb: Float) : RecognitionEvent
    data object SpeechEnded : RecognitionEvent
    data class PartialResult(val text: String) : RecognitionEvent
    data class FinalResult(val text: String) : RecognitionEvent
    data class Failure(val message: String, val recoverable: Boolean) : RecognitionEvent
}

internal interface RecognitionCallbacks {
    fun onReady()
    fun onSpeechStarted()
    fun onAudioLevel(rmsDb: Float)
    fun onPartial(text: String)
    fun onEndOfSpeech()
    fun onResults(text: String?)
    fun onError(message: String, recoverable: Boolean = false)
}

internal interface RecognitionDriver {
    val available: Boolean
    fun hasRecordAudioPermission(): Boolean
    fun start(callbacks: RecognitionCallbacks)
    fun stopListening()
    fun cancel()
    fun destroy()
}

class SpeechRecognitionManager internal constructor(
    private val driver: RecognitionDriver
) {
    constructor(context: Context) : this(AndroidRecognitionDriver(context.applicationContext))

    private val lock = Any()
    private val _state = MutableStateFlow(RecognitionState())
    private var sessionId = 0L
    private var completedSessionId: Long? = null
    private var released = false

    val state: StateFlow<RecognitionState> = _state.asStateFlow()
    val isAvailable: Boolean get() = driver.available
    val hasRecordAudioPermission: Boolean get() = driver.hasRecordAudioPermission()

    fun waitingForTts() {
        val cancel = synchronized(lock) {
            if (released) return
            sessionId++
            completedSessionId = null
            val active = _state.value.phase == RecognitionPhase.LISTENING ||
                _state.value.phase == RecognitionPhase.PROCESSING
            _state.value = _state.value.copy(
                phase = RecognitionPhase.WAITING_FOR_TTS,
                partialText = "",
                error = null,
                speechActive = false,
                recoverable = false,
                retrying = false
            )
            active
        }
        if (cancel) driver.cancel()
    }

    fun startListening(
        onEvent: (RecognitionEvent) -> Unit = {},
        onFinalResult: (String) -> Unit
    ): Boolean {
        val id = synchronized(lock) {
            if (released) return false
            if (_state.value.phase == RecognitionPhase.LISTENING ||
                _state.value.phase == RecognitionPhase.PROCESSING
            ) return false
            if (!driver.available) {
                _state.value = RecognitionState(
                    phase = RecognitionPhase.ERROR,
                    error = "Il riconoscimento vocale non è disponibile su questo dispositivo."
                )
                return false
            }
            if (!driver.hasRecordAudioPermission()) {
                _state.value = RecognitionState(
                    phase = RecognitionPhase.ERROR,
                    error = "Permesso microfono non concesso."
                )
                return false
            }
            sessionId++
            completedSessionId = null
            _state.value = _state.value.copy(
                phase = RecognitionPhase.LISTENING,
                partialText = "",
                finalText = "",
                error = null,
                speechActive = false,
                recoverable = false,
                retrying = false
            )
            sessionId
        }

        return try {
            driver.start(object : RecognitionCallbacks {
                override fun onReady() {
                    if (updateSpeechActive(id, false)) onEvent(RecognitionEvent.Ready)
                }

                override fun onSpeechStarted() {
                    if (updateSpeechActive(id, true)) onEvent(RecognitionEvent.SpeechStarted)
                }

                override fun onAudioLevel(rmsDb: Float) {
                    if (isSession(id)) onEvent(RecognitionEvent.AudioLevel(rmsDb))
                }

                override fun onPartial(text: String) {
                    val accepted = synchronized(lock) {
                        if (!isCurrent(id) || _state.value.phase != RecognitionPhase.LISTENING) {
                            false
                        } else {
                            _state.value = _state.value.copy(partialText = text, speechActive = true)
                            true
                        }
                    }
                    if (accepted) onEvent(RecognitionEvent.PartialResult(text))
                }

                override fun onEndOfSpeech() {
                    val accepted = synchronized(lock) {
                        if (isCurrent(id) && _state.value.phase == RecognitionPhase.LISTENING) {
                            _state.value = _state.value.copy(
                                phase = RecognitionPhase.PROCESSING,
                                speechActive = false
                            )
                            true
                        } else {
                            false
                        }
                    }
                    if (accepted) onEvent(RecognitionEvent.SpeechEnded)
                }

                override fun onResults(text: String?) {
                    val result = text?.trim().orEmpty()
                    if (result.isEmpty()) {
                        onError(
                            "Non ho riconosciuto la battuta. I suggerimenti restano attivi.",
                            recoverable = true
                        )
                    } else if (completeResult(id, result)) {
                        onEvent(RecognitionEvent.FinalResult(result))
                        onFinalResult(result)
                    }
                }

                override fun onError(message: String, recoverable: Boolean) {
                    if (completeError(id, message, recoverable)) {
                        onEvent(RecognitionEvent.Failure(message, recoverable))
                    }
                }
            })
            true
        } catch (e: Exception) {
            val message = e.message ?: "Impossibile avviare il riconoscimento vocale."
            if (completeError(id, message, recoverable = false)) {
                onEvent(RecognitionEvent.Failure(message, recoverable = false))
            }
            false
        }
    }

    fun stopListening() {
        val shouldStop = synchronized(lock) {
            if (released || _state.value.phase != RecognitionPhase.LISTENING) return
            _state.value = _state.value.copy(phase = RecognitionPhase.PROCESSING)
            true
        }
        if (shouldStop) {
            try {
                driver.stopListening()
            } catch (e: Exception) {
                reportError(e.message ?: "Impossibile interrompere il riconoscimento vocale.")
            }
        }
    }

    fun reportError(message: String) {
        val shouldCancel = synchronized(lock) {
            if (released) return
            val active = _state.value.phase == RecognitionPhase.LISTENING ||
                _state.value.phase == RecognitionPhase.PROCESSING
            sessionId++
            completedSessionId = null
            _state.value = RecognitionState(phase = RecognitionPhase.ERROR, error = message)
            active
        }
        if (shouldCancel) driver.cancel()
    }

    fun setRetrying(retrying: Boolean) {
        synchronized(lock) {
            if (released || _state.value.phase != RecognitionPhase.ERROR) return
            _state.value = _state.value.copy(retrying = retrying)
        }
    }

    fun cancel() {
        val shouldCancel = synchronized(lock) {
            if (released) return
            sessionId++
            completedSessionId = null
            _state.value = RecognitionState()
            true
        }
        if (shouldCancel) driver.cancel()
    }

    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            sessionId++
            completedSessionId = null
            _state.value = RecognitionState()
        }
        driver.cancel()
        driver.destroy()
    }

    private fun isCurrent(id: Long): Boolean =
        !released && sessionId == id && completedSessionId != id

    private fun isSession(id: Long): Boolean = synchronized(lock) {
        !released && sessionId == id
    }

    private fun updateSpeechActive(id: Long, active: Boolean): Boolean = synchronized(lock) {
        if (!isCurrent(id)) {
            false
        } else {
            _state.value = _state.value.copy(speechActive = active)
            true
        }
    }

    private fun completeResult(id: Long, text: String): Boolean = synchronized(lock) {
        if (!isCurrent(id)) {
            false
        } else {
            completedSessionId = id
            _state.value = _state.value.copy(
                phase = RecognitionPhase.COMPLETED,
                partialText = "",
                finalText = text,
                error = null,
                speechActive = false,
                recoverable = false,
                retrying = false
            )
            true
        }
    }

    private fun completeError(id: Long, message: String, recoverable: Boolean): Boolean = synchronized(lock) {
        if (!isCurrent(id)) {
            false
        } else {
            completedSessionId = id
            _state.value = _state.value.copy(
                phase = RecognitionPhase.ERROR,
                error = message,
                speechActive = false,
                recoverable = recoverable,
                retrying = false
            )
            true
        }
    }
}

private class AndroidRecognitionDriver(
    private val context: Context
) : RecognitionDriver {
    override val available: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context)

    private var recognizer: SpeechRecognizer? = null

    override fun hasRecordAudioPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun start(callbacks: RecognitionCallbacks) {
        recognizer?.destroy()
        recognizer = null
        if (!available) throw IllegalStateException("Riconoscimento vocale non disponibile.")
        val speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = speechRecognizer
        speechRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = callbacks.onReady()
            override fun onBeginningOfSpeech() = callbacks.onSpeechStarted()
            override fun onRmsChanged(rmsdB: Float) = callbacks.onAudioLevel(rmsdB)
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() = callbacks.onEndOfSpeech()
            override fun onError(error: Int) {
                try {
                    callbacks.onError(errorMessage(error), isRecoverableError(error))
                } finally {
                    dispose(speechRecognizer)
                }
            }
            override fun onResults(results: Bundle?) {
                try {
                    callbacks.onResults(
                        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    )
                } finally {
                    dispose(speechRecognizer)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.let(callbacks::onPartial)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "it-IT")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "it-IT")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        speechRecognizer.startListening(intent)
    }

    override fun stopListening() {
        recognizer?.stopListening()
    }

    override fun cancel() {
        val current = recognizer ?: return
        recognizer = null
        try {
            current.cancel()
        } finally {
            current.destroy()
        }
    }

    override fun destroy() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun dispose(speechRecognizer: SpeechRecognizer) {
        if (recognizer === speechRecognizer) recognizer = null
        speechRecognizer.destroy()
    }

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            "Rilevato silenzio o nessuna corrispondenza. I suggerimenti restano attivi."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Permesso microfono non concesso."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Riconoscimento vocale non raggiungibile. Controlla la connessione."
        else -> "Errore durante il riconoscimento vocale (codice $error)."
    }

    private fun isRecoverableError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_NO_MATCH ||
            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
}
