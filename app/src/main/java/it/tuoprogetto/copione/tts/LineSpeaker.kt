package it.tuoprogetto.copione.tts

import kotlinx.coroutines.CancellationException
import java.io.File

/** La voce del telefono (il TextToSpeech di Android). */
interface PhoneVoice {
    suspend fun speak(text: String, pitch: Float, voiceName: String?)
    fun stop()
}

/** Riproduce un file audio e ritorna quando è finito. */
interface AudioSink {
    suspend fun play(file: File)
    fun stop()
}

/**
 * Legge una battuta con la voce giusta: cloud se è attivo e funziona, altrimenti la voce del telefono.
 * Se il servizio cloud ha un problema (niente rete, chiave sbagliata, crediti finiti) smette di
 * chiamarlo per un minuto, così la prova non si blocca ad aspettare a ogni battuta, e avvisa una volta.
 */
class LineSpeaker(
    private val phone: PhoneVoice,
    private val audio: AudioSink,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val pauseAfterFailureMs: Long = 60_000
) {
    @Volatile var cloud: CloudSynthesizer? = null
    @Volatile var fallbackToPhone: Boolean = true

    /** Chiamata quando il cloud non funziona e si passa alla voce del telefono (o si ferma tutto). */
    @Volatile var onProblem: ((TtsException) -> Unit)? = null

    @Volatile private var pausedUntil = 0L
    @Volatile private var lastFailure: TtsException? = null

    /** Il servizio cloud si può chiamare adesso? (Se no, si usa solo ciò che è già in cache.) */
    fun cloudUsable(): Boolean = cloud != null && now() >= pausedUntil

    /** Dopo aver cambiato configurazione o chiave si riprova subito. */
    fun resetFailure() {
        pausedUntil = 0L
        lastFailure = null
    }

    /**
     * @param cloudVoiceId la voce cloud del personaggio; null = usa direttamente la voce del telefono.
     * @throws TtsException solo se il cloud non funziona e il ripiego sul telefono è disattivato.
     */
    suspend fun speak(text: String, pitch: Float, phoneVoiceName: String?, cloudVoiceId: String?) {
        val c = cloud
        if (c != null && cloudVoiceId != null) {
            var file: File? = null
            try {
                file = if (now() < pausedUntil) c.cached(text, cloudVoiceId) else c.fetch(text, cloudVoiceId)
                if (file == null) {
                    // servizio in pausa e frase non in cache
                    val why = lastFailure ?: TtsException(TtsErrorKind.NETWORK, "Servizio cloud non disponibile.")
                    if (!fallbackToPhone) throw why
                }
            } catch (e: TtsException) {
                fail(e)
                if (!fallbackToPhone) throw e
            }

            if (file != null) {
                try {
                    audio.play(file)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // file rovinato o lettore in errore: si toglie dalla cache e si ripiega
                    c.invalidate(text, cloudVoiceId)
                    val problem = TtsException(TtsErrorKind.SERVER, "Non riesco a riprodurre l'audio generato.")
                    onProblem?.invoke(problem)
                    if (!fallbackToPhone) throw problem
                }
            }
        }
        phone.speak(text, pitch, phoneVoiceName)
    }

    private fun fail(e: TtsException) {
        if (e.kind.isSystemic) {
            val firstTime = now() >= pausedUntil
            pausedUntil = now() + pauseAfterFailureMs
            lastFailure = e
            if (firstTime) onProblem?.invoke(e)
        } else {
            onProblem?.invoke(e)
        }
    }

    fun stop() {
        audio.stop()
        phone.stop()
    }
}
