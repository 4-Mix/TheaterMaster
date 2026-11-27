package it.tuoprogetto.copione

import it.tuoprogetto.copione.tts.CloudVoice
import it.tuoprogetto.copione.tts.ProviderId

/** Cosa si pagherebbe preparando in anticipo il copione: serve a chiedere conferma. */
data class CloudEstimate(val lines: Int, val characters: Int, val alreadyCached: Int)

/** Avanzamento della preparazione di tutte le battute. */
data class CloudPrep(val done: Int, val total: Int, val running: Boolean, val error: String? = null)

/** Tutto ciò che la schermata deve sapere sulle voci cloud. */
data class CloudState(
    /** Il file di configurazione c'è, è valido e ha almeno un servizio con la chiave. */
    val configured: Boolean = false,
    /** Il problema trovato leggendo il file (da mostrare così com'è). */
    val configError: String? = null,
    /** I servizi cloud con la chiave compilata. */
    val providers: List<ProviderId> = emptyList(),
    /** Il servizio in uso; ANDROID = voce del telefono. */
    val active: ProviderId = ProviderId.ANDROID,
    val keyHint: String? = null,
    val voices: List<CloudVoice> = emptyList(),
    val voicesLoading: Boolean = false,
    /** La voce assegnata in automatico a ogni personaggio (se non ne hai scelta una tu). */
    val auto: Map<String, String> = emptyMap(),
    /** Un avviso per l'utente, per esempio "crediti finiti: uso la voce del telefono". */
    val notice: String? = null,
    val cacheBytes: Long = 0L,
    val cacheFiles: Int = 0,
    val estimate: CloudEstimate? = null,
    val prep: CloudPrep? = null
) {
    val usingCloud: Boolean get() = active != ProviderId.ANDROID
}
