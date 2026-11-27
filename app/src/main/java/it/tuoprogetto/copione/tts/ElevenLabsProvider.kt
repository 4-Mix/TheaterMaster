package it.tuoprogetto.copione.tts

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URLEncoder
import java.util.Locale

/**
 * ElevenLabs (voci molto espressive, modello multilingua).
 * Documentazione: https://elevenlabs.io/docs/api-reference/text-to-speech/convert
 */
class ElevenLabsProvider(
    private val settings: ElevenLabsSettings,
    private val http: HttpTransport,
    private val baseUrl: String = "https://api.elevenlabs.io"
) : TtsProvider {

    override val id = ProviderId.ELEVENLABS
    override val maxChars = 4500

    override fun fingerprint(speed: Double) =
        "elevenlabs|${settings.model}|${settings.outputFormat}|${settings.stability}|${settings.similarityBoost}|" +
            "${settings.style}|${settings.languageCode ?: ""}|${String.format(Locale.ROOT, "%.2f", clampSpeed(speed))}"

    private fun headers(): Map<String, String> = mapOf("xi-api-key" to settings.apiKey)

    override fun synthesize(request: SpeechRequest): ByteArray {
        val url = "$baseUrl/v1/text-to-speech/${URLEncoder.encode(request.voiceId, "UTF-8")}" +
            "?output_format=${settings.outputFormat}"
        val response = http.send(
            "POST", url,
            headers() + mapOf("Content-Type" to "application/json", "Accept" to "audio/mpeg"),
            buildBody(request).toByteArray(Charsets.UTF_8)
        )
        if (!response.ok) throw errorFor(response)
        if (response.body.isEmpty()) throw TtsException(TtsErrorKind.SERVER, "ElevenLabs: risposta senza audio.")
        return response.body
    }

    internal fun buildBody(request: SpeechRequest): String {
        val voiceSettings = JsonObject().apply {
            addProperty("stability", settings.stability)
            addProperty("similarity_boost", settings.similarityBoost)
            addProperty("style", settings.style)
            addProperty("speed", clampSpeed(request.speed))
        }
        return JsonObject().apply {
            addProperty("text", request.text)
            addProperty("model_id", settings.model)
            settings.languageCode?.let { addProperty("language_code", it) }
            add("voice_settings", voiceSettings)
        }.toString()
    }

    /** ElevenLabs accetta velocità tra 0.7 e 1.2. */
    private fun clampSpeed(speed: Double) = speed.coerceIn(0.7, 1.2)

    private fun errorFor(response: HttpResponse): TtsException {
        val (status, message) = jsonErrorFields(response.text)
        // I crediti finiti arrivano come errore 401 con status "quota_exceeded": non è una chiave sbagliata.
        if (status == "quota_exceeded" || response.code == 402) {
            return TtsException(TtsErrorKind.QUOTA, "ElevenLabs: crediti del mese finiti. ${message ?: ""}".trim())
        }
        if (status == "detected_unusual_activity") {
            return TtsException(TtsErrorKind.AUTH, "ElevenLabs: il piano gratuito è stato bloccato per attività insolita (VPN o rete condivisa?). ${message ?: ""}".trim())
        }
        if (status == "voice_not_found") {
            return TtsException(TtsErrorKind.CONFIG, "ElevenLabs: voce non trovata nel tuo account.")
        }
        return httpError("ElevenLabs", response.code, message ?: response.text)
    }

    override fun listVoices(): List<CloudVoice> {
        val all = mutableListOf<CloudVoice>()
        var token: String? = null
        repeat(5) {   // al massimo 500 voci
            val url = "$baseUrl/v2/voices?page_size=100" +
                (token?.let { "&next_page_token=" + URLEncoder.encode(it, "UTF-8") } ?: "")
            val response = http.send("GET", url, headers(), null)
            if (!response.ok) throw errorFor(response)
            val page = parseVoicesPage(response.text)
            all += page.first
            token = page.second
            if (token == null) return all.sortedBy { it.label.lowercase() }
        }
        return all.sortedBy { it.label.lowercase() }
    }

    companion object {
        /** Ritorna le voci della pagina e il token della pagina successiva (null se è l'ultima). */
        fun parseVoicesPage(json: String): Pair<List<CloudVoice>, String?> {
            val root = try {
                JsonParser.parseString(json)
            } catch (e: Exception) {
                throw TtsException(TtsErrorKind.SERVER, "ElevenLabs: elenco voci illeggibile.")
            }
            if (!root.isJsonObject) throw TtsException(TtsErrorKind.SERVER, "ElevenLabs: elenco voci inatteso.")
            val obj = root.asJsonObject
            val voices = obj.get("voices")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList<CloudVoice>() to null

            val list = voices.mapNotNull { el ->
                if (!el.isJsonObject) return@mapNotNull null
                val o = el.asJsonObject
                val id = o.get("voice_id")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                val name = o.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: id
                val labels = o.get("labels")?.takeIf { it.isJsonObject }?.asJsonObject
                val gender = TtsConfigParser.parseGender(labels?.get("gender")?.takeIf { it.isJsonPrimitive }?.asString)
                CloudVoice(id, name, gender)
            }
            val hasMore = obj.get("has_more")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
            val next = obj.get("next_page_token")?.takeIf { it.isJsonPrimitive }?.asString
            return list to (if (hasMore) next else null)
        }
    }
}
