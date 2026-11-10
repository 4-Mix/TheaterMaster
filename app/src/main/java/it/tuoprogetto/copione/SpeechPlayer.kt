package it.tuoprogetto.copione

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * Piccolo involucro attorno al TextToSpeech di Android.
 * speak() è una funzione "suspend": finisce quando la frase è stata letta tutta,
 * così nel ciclo di prova possiamo scrivere semplicemente: leggi, poi passa alla prossima.
 */
class SpeechPlayer(context: Context) {

    private val ready = CompletableDeferred<Boolean>()
    private val pending = ConcurrentHashMap<String, CancellableContinuation<Unit>>()
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale.ITALIAN)
                ready.complete(
                    result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED
                )
            } else {
                ready.complete(false)
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finish(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)

            @Deprecated("Richiesto dall'interfaccia")
            override fun onError(utteranceId: String?) = finish(utteranceId)
        })
    }

    private fun finish(id: String?) {
        if (id == null) return
        pending.remove(id)?.let { if (it.isActive) it.resume(Unit) }
    }

    /** True se la voce italiana è disponibile sul telefono. */
    suspend fun isReady(): Boolean = ready.await()

    /** Legge il testo e ritorna quando ha finito (o quando la coroutine viene annullata). */
    suspend fun speak(text: String, pitch: Float = 1.0f, rate: Float = 1.0f) {
        if (!ready.await()) return
        suspendCancellableCoroutine<Unit> { cont ->
            val id = UUID.randomUUID().toString()
            pending[id] = cont
            cont.invokeOnCancellation {
                pending.remove(id)
                tts?.stop()
            }
            tts?.setPitch(pitch)
            tts?.setSpeechRate(rate)
            val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
            if (result != TextToSpeech.SUCCESS) {
                pending.remove(id)
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
