package it.tuoprogetto.copione.tts

import com.google.gson.JsonParser

enum class TtsErrorKind {
    /** Niente rete, o il servizio non risponde. */
    NETWORK,
    /** Chiave sbagliata, scaduta o senza permessi. */
    AUTH,
    /** Crediti finiti o troppe richieste. */
    QUOTA,
    /** Questa richiesta in particolare è stata rifiutata (testo o parametri). */
    BAD_REQUEST,
    /** Il servizio ha un problema suo. */
    SERVER,
    /** Impostazioni sbagliate: regione, voce o indirizzo che non esistono. */
    CONFIG
}

/** Un problema col servizio vocale. Il messaggio è in italiano, pronto da mostrare. */
class TtsException(val kind: TtsErrorKind, message: String) : Exception(message)

/** Vale la pena riprovare subito? */
val TtsErrorKind.isTransient: Boolean get() = this == TtsErrorKind.NETWORK || this == TtsErrorKind.SERVER

/** Il problema riguarda il servizio intero (non solo questa frase): conviene smettere di chiamarlo per un po'. */
val TtsErrorKind.isSystemic: Boolean get() = this != TtsErrorKind.BAD_REQUEST

data class SpeechRequest(val text: String, val voiceId: String, val speed: Double = 1.0)

/**
 * Un servizio di sintesi vocale. Per aggiungerne uno basta scrivere una classe che implementa
 * queste tre funzioni e registrarla in TtsProviders.create().
 * I metodi sono bloccanti: l'app li chiama su un thread di rete.
 */
interface TtsProvider {
    val id: ProviderId

    /** Il testo più lungo che il servizio accetta in una sola richiesta; più lungo viene spezzato. */
    val maxChars: Int

    /** Cambia se cambiano le impostazioni che modificano l'audio: serve per non riusare audio vecchio dalla cache. */
    fun fingerprint(speed: Double): String

    /** Restituisce l'audio MP3. */
    fun synthesize(request: SpeechRequest): ByteArray

    /** Le voci italiane disponibili. */
    fun listVoices(): List<CloudVoice>
}

object TtsProviders {
    fun create(config: TtsConfig, id: ProviderId, http: HttpTransport): TtsProvider? = when (id) {
        ProviderId.AZURE -> config.azure?.let { AzureProvider(it, http) }
        ProviderId.ELEVENLABS -> config.elevenLabs?.let { ElevenLabsProvider(it, http) }
        ProviderId.ANDROID -> null
    }
}

/** Gli errori HTTP comuni, tradotti. I servizi aggiungono i loro casi particolari prima di chiamarla. */
internal fun httpError(service: String, code: Int, bodyText: String): TtsException {
    val detail = bodyText.trim().replace(Regex("\\s+"), " ").take(160)
    val tail = if (detail.isEmpty()) "" else " ($detail)"
    return when {
        code == 401 || code == 403 ->
            TtsException(TtsErrorKind.AUTH, "$service: chiave non valida o senza permessi (errore $code)$tail")
        code == 402 || code == 429 ->
            TtsException(TtsErrorKind.QUOTA, "$service: crediti finiti o troppe richieste (errore $code)$tail")
        code == 404 ->
            TtsException(TtsErrorKind.CONFIG, "$service: voce o regione non trovata (errore 404). Controlla il file di configurazione.")
        code in 400..499 ->
            TtsException(TtsErrorKind.BAD_REQUEST, "$service: richiesta rifiutata (errore $code)$tail")
        else ->
            TtsException(TtsErrorKind.SERVER, "$service: il servizio ha un problema (errore $code)")
    }
}

/** Estrae `status` e `message` dal corpo degli errori JSON di ElevenLabs, se ci sono. */
internal fun jsonErrorFields(bodyText: String): Pair<String?, String?> {
    return try {
        val root = JsonParser.parseString(bodyText)
        if (!root.isJsonObject) return null to null
        val detail = root.asJsonObject.get("detail")
        if (detail != null && detail.isJsonObject) {
            val d = detail.asJsonObject
            val status = d.get("status")?.takeIf { it.isJsonPrimitive }?.asString
            val message = d.get("message")?.takeIf { it.isJsonPrimitive }?.asString
            status to message
        } else if (detail != null && detail.isJsonPrimitive) {
            null to detail.asString
        } else {
            null to null
        }
    } catch (e: Exception) {
        null to null
    }
}
