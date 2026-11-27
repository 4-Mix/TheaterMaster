package it.tuoprogetto.copione.tts

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Dato un testo e una voce restituisce il file audio: dalla cache se c'è già, altrimenti lo genera
 * con il servizio scelto e lo salva. Non scarica mai due volte la stessa frase, anche se la chiedono
 * insieme la lettura e il caricamento anticipato.
 */
class CloudSynthesizer(
    val provider: TtsProvider,
    private val cache: AudioCache,
    private val speed: Double = 1.0,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val retryDelayMs: Long = 600
) {
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun keyFor(text: String, voiceId: String): String =
        cache.key(listOf(provider.fingerprint(speed), voiceId, text.trim()))

    /** Il file già in cache, senza chiamare il servizio. */
    fun cached(text: String, voiceId: String): File? = cache.get(keyFor(text, voiceId))

    fun isCached(text: String, voiceId: String): Boolean = cache.contains(keyFor(text, voiceId))

    /** Toglie dalla cache una frase il cui file non si riesce a riprodurre. */
    fun invalidate(text: String, voiceId: String) = cache.remove(keyFor(text, voiceId))

    /**
     * Il file audio per questa frase. Una volta partita la richiesta al servizio non si interrompe
     * (l'hai già pagata): se nel frattempo la coroutine viene annullata, l'audio resta comunque in cache.
     */
    suspend fun fetch(text: String, voiceId: String): File {
        val key = keyFor(text, voiceId)
        cache.get(key)?.let { return it }

        val lock = locks.getOrPut(key) { Mutex() }
        try {
            return lock.withLock {
                cache.get(key) ?: withContext(io + NonCancellable) {
                    val bytes = generate(text.trim(), voiceId)
                    cache.put(key, bytes)
                }
            }
        } finally {
            locks.remove(key, lock)
        }
    }

    private suspend fun generate(text: String, voiceId: String): ByteArray {
        val pieces = TextSplitter.split(text, provider.maxChars)
        val out = java.io.ByteArrayOutputStream()
        for (piece in pieces) out.write(synthesizeWithRetry(SpeechRequest(piece, voiceId, speed)))
        return out.toByteArray()
    }

    private suspend fun synthesizeWithRetry(request: SpeechRequest): ByteArray {
        var attempt = 0
        while (true) {
            try {
                return provider.synthesize(request)
            } catch (e: TtsException) {
                attempt++
                if (!e.kind.isTransient || attempt >= 2) throw e
                delay(retryDelayMs)
            }
        }
    }
}
