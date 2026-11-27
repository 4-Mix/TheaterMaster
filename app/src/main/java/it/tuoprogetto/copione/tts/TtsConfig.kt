package it.tuoprogetto.copione.tts

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser

/** I servizi vocali che l'app sa usare. ANDROID è la voce installata sul telefono (nessuna chiave). */
enum class ProviderId(val key: String, val label: String) {
    ANDROID("android", "Voce del telefono"),
    AZURE("azure", "Azure"),
    ELEVENLABS("elevenlabs", "ElevenLabs");

    companion object {
        fun fromKey(key: String?): ProviderId? =
            values().firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }
    }
}

enum class VoiceGender { FEMALE, MALE, UNKNOWN }

/** Una voce di un servizio cloud. `id` è quello che il servizio vuole (es. it-IT-ElsaNeural). */
data class CloudVoice(val id: String, val label: String, val gender: VoiceGender = VoiceGender.UNKNOWN)

data class AzureSettings(
    val key: String,
    val region: String,
    val outputFormat: String,
    val voices: List<CloudVoice>
)

data class ElevenLabsSettings(
    val apiKey: String,
    val model: String,
    val outputFormat: String,
    val stability: Double,
    val similarityBoost: Double,
    val style: Double,
    val languageCode: String?,
    val voices: List<CloudVoice>
)

/** Il contenuto del file di configurazione, già controllato. */
data class TtsConfig(
    /** Il servizio da usare per primo. */
    val provider: ProviderId,
    /** Se il servizio cloud non risponde, si legge con la voce del telefono invece di fermarsi. */
    val fallbackToAndroid: Boolean,
    /** Velocità di lettura (1.0 = normale). */
    val speed: Double,
    /** Spazio massimo per l'audio già generato, in MB. */
    val cacheMaxMb: Int,
    val azure: AzureSettings?,
    val elevenLabs: ElevenLabsSettings?
) {
    fun isConfigured(id: ProviderId): Boolean = when (id) {
        ProviderId.ANDROID -> true
        ProviderId.AZURE -> azure != null
        ProviderId.ELEVENLABS -> elevenLabs != null
    }

    /** I servizi cloud che hanno la chiave compilata nel file. */
    val cloudProviders: List<ProviderId>
        get() = listOf(ProviderId.AZURE, ProviderId.ELEVENLABS).filter { isConfigured(it) }
}

/** Errore nel file di configurazione: il messaggio è pensato per essere letto dall'utente. */
class ConfigException(message: String) : Exception(message)

/**
 * Legge il file `tts-config.json`. Accetta i commenti (`// ...`), perché il file lo scrive una persona.
 * Le virgole finali prima di } o ] invece non sono ammesse. Vedi `tts-config.example.json` per un esempio completo.
 */
object TtsConfigParser {

    val AZURE_FORMATS = setOf(
        "audio-16khz-32kbitrate-mono-mp3", "audio-16khz-64kbitrate-mono-mp3",
        "audio-16khz-128kbitrate-mono-mp3", "audio-24khz-48kbitrate-mono-mp3",
        "audio-24khz-96kbitrate-mono-mp3", "audio-24khz-160kbitrate-mono-mp3",
        "audio-48khz-96kbitrate-mono-mp3", "audio-48khz-192kbitrate-mono-mp3"
    )
    val ELEVENLABS_FORMATS = setOf(
        "mp3_22050_32", "mp3_24000_48", "mp3_44100_32", "mp3_44100_64",
        "mp3_44100_96", "mp3_44100_128", "mp3_44100_192"
    )

    const val DEFAULT_AZURE_FORMAT = "audio-24khz-48kbitrate-mono-mp3"
    const val DEFAULT_ELEVENLABS_FORMAT = "mp3_44100_64"
    const val DEFAULT_ELEVENLABS_MODEL = "eleven_multilingual_v2"
    const val DEFAULT_CACHE_MB = 200

    fun parse(text: String): TtsConfig {
        val root: JsonObject = try {
            val el = JsonParser.parseString(text)
            if (!el.isJsonObject) throw ConfigException("Il file deve contenere un oggetto JSON tra { e }.")
            el.asJsonObject
        } catch (e: ConfigException) {
            throw e
        } catch (e: JsonParseException) {
            throw ConfigException("Il file non è un JSON valido: ${e.message?.lineSequence()?.firstOrNull() ?: "errore di sintassi"}")
        } catch (e: IllegalStateException) {
            throw ConfigException("Il file non è un JSON valido.")
        }

        val providerKey = optString(root, "provider")
        val provider = if (providerKey == null) ProviderId.AZURE else
            ProviderId.fromKey(providerKey)
                ?: throw ConfigException("\"provider\" deve essere \"azure\", \"elevenlabs\" oppure \"android\" (trovato: \"$providerKey\").")

        val speed = (optNumber(root, "speed") ?: 1.0).coerceIn(0.5, 2.0)
        val cacheMb = (optNumber(root, "cacheMaxMb") ?: DEFAULT_CACHE_MB.toDouble()).toInt().coerceIn(10, 5000)
        val fallback = optBool(root, "fallbackToAndroid") ?: true

        val azure = optObject(root, "azure")?.let { parseAzure(it) }
        val eleven = (optObject(root, "elevenlabs") ?: optObject(root, "elevenLabs"))?.let { parseElevenLabs(it) }

        if (provider == ProviderId.AZURE && azure == null) {
            throw ConfigException("Hai scelto \"azure\" ma nella sezione \"azure\" mancano la chiave (key) o la regione (region).")
        }
        if (provider == ProviderId.ELEVENLABS && eleven == null) {
            throw ConfigException("Hai scelto \"elevenlabs\" ma nella sezione \"elevenlabs\" manca la chiave (apiKey).")
        }

        return TtsConfig(provider, fallback, speed, cacheMb, azure, eleven)
    }

    private fun parseAzure(o: JsonObject): AzureSettings? {
        val key = optString(o, "key")
        if (isPlaceholder(key)) return null
        val region = optString(o, "region")?.trim()?.lowercase()
        if (region.isNullOrEmpty() || isPlaceholder(region)) {
            throw ConfigException("Azure: manca la regione (region), per esempio \"westeurope\".")
        }
        if (!Regex("[a-z0-9]+").matches(region)) {
            throw ConfigException("Azure: la regione va scritta senza spazi e in minuscolo, per esempio \"westeurope\" (trovato: \"$region\").")
        }
        val format = optString(o, "outputFormat") ?: DEFAULT_AZURE_FORMAT
        if (format !in AZURE_FORMATS) {
            throw ConfigException("Azure: outputFormat \"$format\" non valido. Servono formati mp3, per esempio \"$DEFAULT_AZURE_FORMAT\".")
        }
        return AzureSettings(key!!.trim(), region, format, parseVoices(o, "Azure"))
    }

    private fun parseElevenLabs(o: JsonObject): ElevenLabsSettings? {
        val key = optString(o, "apiKey")
        if (isPlaceholder(key)) return null
        val format = optString(o, "outputFormat") ?: DEFAULT_ELEVENLABS_FORMAT
        if (format !in ELEVENLABS_FORMATS) {
            throw ConfigException("ElevenLabs: outputFormat \"$format\" non valido. Servono formati mp3, per esempio \"$DEFAULT_ELEVENLABS_FORMAT\".")
        }
        val language = optString(o, "languageCode")?.trim()?.takeIf { it.isNotEmpty() }
        return ElevenLabsSettings(
            apiKey = key!!.trim(),
            model = optString(o, "model")?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_ELEVENLABS_MODEL,
            outputFormat = format,
            stability = (optNumber(o, "stability") ?: 0.5).coerceIn(0.0, 1.0),
            similarityBoost = (optNumber(o, "similarityBoost") ?: 0.75).coerceIn(0.0, 1.0),
            style = (optNumber(o, "style") ?: 0.0).coerceIn(0.0, 1.0),
            languageCode = language,
            voices = parseVoices(o, "ElevenLabs")
        )
    }

    /** "voices" è facoltativo: se manca, l'app chiede l'elenco direttamente al servizio. */
    private fun parseVoices(o: JsonObject, service: String): List<CloudVoice> {
        val el = o.get("voices") ?: return emptyList()
        if (el.isJsonNull) return emptyList()
        if (!el.isJsonArray) throw ConfigException("$service: \"voices\" deve essere un elenco [ ... ].")
        return el.asJsonArray.mapIndexed { i, v ->
            if (!v.isJsonObject) throw ConfigException("$service: la voce numero ${i + 1} deve essere un oggetto { \"id\": ..., \"label\": ..., \"gender\": ... }.")
            val vo = v.asJsonObject
            val id = optString(vo, "id")?.trim()
            if (id.isNullOrEmpty() || isPlaceholder(id)) {
                throw ConfigException("$service: la voce numero ${i + 1} non ha l'\"id\".")
            }
            CloudVoice(id, optString(vo, "label")?.trim()?.takeIf { it.isNotEmpty() } ?: id, parseGender(optString(vo, "gender")))
        }
    }

    fun parseGender(s: String?): VoiceGender = when (s?.trim()?.lowercase()) {
        "donna", "female", "f", "femmina" -> VoiceGender.FEMALE
        "uomo", "male", "m", "maschio" -> VoiceGender.MALE
        else -> VoiceGender.UNKNOWN
    }

    /** Un valore ancora da compilare (copiato dall'esempio) vale come "non configurato". */
    private fun isPlaceholder(s: String?): Boolean =
        s == null || s.isBlank() || s.contains("INSERISCI", ignoreCase = true)

    /** Per mostrare una chiave senza svelarla: "sk_…a1". */
    fun maskKey(key: String): String =
        if (key.length <= 8) "••••" else key.take(3) + "…" + key.takeLast(2)

    // ---- lettura dei campi, con messaggi chiari se il tipo è sbagliato

    private fun optString(o: JsonObject, name: String): String? {
        val el: JsonElement = o.get(name) ?: return null
        if (el.isJsonNull) return null
        if (!el.isJsonPrimitive) throw ConfigException("\"$name\" deve essere un testo.")
        return el.asString
    }

    private fun optNumber(o: JsonObject, name: String): Double? {
        val el = o.get(name) ?: return null
        if (el.isJsonNull) return null
        return try {
            if (!el.isJsonPrimitive) throw NumberFormatException()
            el.asDouble
        } catch (e: NumberFormatException) {
            throw ConfigException("\"$name\" deve essere un numero.")
        }
    }

    private fun optBool(o: JsonObject, name: String): Boolean? {
        val el = o.get(name) ?: return null
        if (el.isJsonNull) return null
        if (!el.isJsonPrimitive || !el.asJsonPrimitive.isBoolean) throw ConfigException("\"$name\" deve essere true oppure false.")
        return el.asBoolean
    }

    private fun optObject(o: JsonObject, name: String): JsonObject? {
        val el = o.get(name) ?: return null
        if (el.isJsonNull) return null
        if (!el.isJsonObject) throw ConfigException("\"$name\" deve essere una sezione { ... }.")
        return el.asJsonObject
    }
}
