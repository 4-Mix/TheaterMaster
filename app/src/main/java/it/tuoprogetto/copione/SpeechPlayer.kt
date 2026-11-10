package it.tuoprogetto.copione

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** Una voce italiana installata sul telefono. `label` è il nome mostrato all'utente. */
data class VoiceOption(val name: String, val label: String)

/**
 * Piccolo involucro attorno al TextToSpeech di Android.
 * speak() è una funzione "suspend": finisce quando la frase è stata letta tutta,
 * così nel ciclo di prova possiamo scrivere semplicemente: leggi, poi passa alla prossima.
 */
class SpeechPlayer(context: Context) {

    private val ready = CompletableDeferred<Boolean>()
    private val pending = ConcurrentHashMap<String, CancellableContinuation<Unit>>()
    private var tts: TextToSpeech? = null

    // La voce italiana scelta di default dal telefono
    private var defaultVoice: Voice? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale.ITALIAN)
                val ok = result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
                if (ok) defaultVoice = tts?.voice
                ready.complete(ok)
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

    /**
     * Le voci italiane installate. Android non dice se una voce è maschile o femminile,
     * per questo le chiamiamo "Voce 1", "Voce 2"... e l'utente le prova con "Ascolta".
     */
    fun italianVoices(): List<VoiceOption> {
        val engine = tts ?: return emptyList()
        val all: Set<Voice>? = try {
            engine.voices
        } catch (e: Exception) {
            null
        }
        if (all == null) return emptyList()

        return all
            .filter { it.locale.language == "it" }
            .sortedBy { it.name }
            .mapIndexed { i, v ->
                val online = if (v.isNetworkConnectionRequired) " (online)" else ""
                VoiceOption(v.name, "Voce ${i + 1}$online")
            }
    }

    /** Imposta la voce indicata; se è null o non esiste più usa quella di default. */
    private fun applyVoice(voiceName: String?) {
        val engine = tts ?: return
        var wanted: Voice? = null
        if (voiceName != null) {
            wanted = try {
                engine.voices?.firstOrNull { it.name == voiceName }
            } catch (e: Exception) {
                null
            }
        }
        val target = wanted ?: defaultVoice
        if (target != null) engine.setVoice(target)
    }

    /**
     * Legge il testo e ritorna quando ha finito (o quando la coroutine viene annullata).
     * pitch: tono (1.0 normale, più alto = voce più acuta).
     * voiceName: nome tecnico della voce, oppure null per quella di default.
     */
    suspend fun speak(
        text: String,
        pitch: Float = 1.0f,
        rate: Float = 1.0f,
        voiceName: String? = null
    ) {
        if (!ready.await()) return
        suspendCancellableCoroutine<Unit> { cont ->
            val id = UUID.randomUUID().toString()
            pending[id] = cont
            cont.invokeOnCancellation {
                pending.remove(id)
                tts?.stop()
            }
            applyVoice(voiceName)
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
