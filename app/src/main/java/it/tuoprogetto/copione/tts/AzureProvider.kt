package it.tuoprogetto.copione.tts

import com.google.gson.JsonParser
import java.util.Locale

/**
 * Azure AI Speech (voci neurali, per esempio it-IT-ElsaNeural).
 * Documentazione: https://learn.microsoft.com/azure/ai-services/speech-service/rest-text-to-speech
 */
class AzureProvider(
    private val settings: AzureSettings,
    private val http: HttpTransport,
    private val endpoint: String = "https://${settings.region}.tts.speech.microsoft.com"
) : TtsProvider {

    override val id = ProviderId.AZURE
    override val maxChars = 8000

    override fun fingerprint(speed: Double) =
        "azure|${settings.outputFormat}|${String.format(Locale.ROOT, "%.2f", speed)}"

    private fun headers(): Map<String, String> = mapOf(
        "Ocp-Apim-Subscription-Key" to settings.key,
        "User-Agent" to "ImparaIlCopione"
    )

    override fun synthesize(request: SpeechRequest): ByteArray {
        val ssml = buildSsml(request.text, request.voiceId, request.speed)
        val response = http.send(
            "POST",
            "$endpoint/cognitiveservices/v1",
            headers() + mapOf(
                "Content-Type" to "application/ssml+xml; charset=utf-8",
                "X-Microsoft-OutputFormat" to settings.outputFormat
            ),
            ssml.toByteArray(Charsets.UTF_8)
        )
        if (!response.ok) throw httpError("Azure", response.code, response.text)
        if (response.body.isEmpty()) throw TtsException(TtsErrorKind.SERVER, "Azure: risposta senza audio.")
        return response.body
    }

    override fun listVoices(): List<CloudVoice> {
        val response = http.send("GET", "$endpoint/cognitiveservices/voices/list", headers(), null)
        if (!response.ok) throw httpError("Azure", response.code, response.text)
        return parseVoices(response.text)
    }

    companion object {
        /**
         * SSML con la voce scelta. Il testo viene "ripulito" dai caratteri che l'XML non ammette
         * (il testo estratto dai PDF ne contiene a volte) e dai simboli che l'XML interpreterebbe.
         */
        fun buildSsml(text: String, voiceId: String, speed: Double): String {
            val body = escapeXml(text)
            val inner = if (kotlin.math.abs(speed - 1.0) < 0.005) body else
                "<prosody rate=\"${String.format(Locale.ROOT, "%.2f", speed)}\">$body</prosody>"
            return "<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/synthesis\" xml:lang=\"it-IT\">" +
                "<voice name=\"${escapeXml(voiceId)}\">$inner</voice></speak>"
        }

        fun escapeXml(s: String): String {
            val out = StringBuilder(s.length + 16)
            var i = 0
            while (i < s.length) {
                val cp = s.codePointAt(i)
                i += Character.charCount(cp)
                val valid = cp == 0x9 || cp == 0xA || cp == 0xD ||
                    (cp in 0x20..0xD7FF) || (cp in 0xE000..0xFFFD) || (cp in 0x10000..0x10FFFF)
                if (!valid) continue
                when (cp) {
                    '&'.code -> out.append("&amp;")
                    '<'.code -> out.append("&lt;")
                    '>'.code -> out.append("&gt;")
                    '"'.code -> out.append("&quot;")
                    '\''.code -> out.append("&apos;")
                    else -> out.appendCodePoint(cp)
                }
            }
            return out.toString()
        }

        /** Voci italiane (anche quelle multilingua che sanno parlare italiano), dalla risposta di /voices/list. */
        fun parseVoices(json: String): List<CloudVoice> {
            val root = try {
                JsonParser.parseString(json)
            } catch (e: Exception) {
                throw TtsException(TtsErrorKind.SERVER, "Azure: elenco voci illeggibile.")
            }
            if (!root.isJsonArray) throw TtsException(TtsErrorKind.SERVER, "Azure: elenco voci inatteso.")

            val result = mutableListOf<CloudVoice>()
            for (el in root.asJsonArray) {
                if (!el.isJsonObject) continue
                val o = el.asJsonObject
                fun str(k: String) = o.get(k)?.takeIf { it.isJsonPrimitive }?.asString
                val short = str("ShortName") ?: continue
                val locale = str("Locale") ?: ""
                val status = str("Status")
                if (status != null && status.equals("Deprecated", ignoreCase = true)) continue

                val primary = locale.startsWith("it-", ignoreCase = true)
                val secondary = o.get("SecondaryLocaleList")
                    ?.takeIf { it.isJsonArray }?.asJsonArray
                    ?.any { it.isJsonPrimitive && it.asString.equals("it-IT", ignoreCase = true) } == true
                if (!primary && !secondary) continue

                val name = str("LocalName") ?: str("DisplayName") ?: short
                val gender = when (str("Gender")?.lowercase()) {
                    "female" -> VoiceGender.FEMALE
                    "male" -> VoiceGender.MALE
                    else -> VoiceGender.UNKNOWN
                }
                result += CloudVoice(short, if (primary) name else "$name (multilingua)", gender)
            }
            // prima le voci italiane vere, poi le multilingua; ognuna in ordine di nome
            return result.sortedWith(compareBy({ it.label.endsWith("(multilingua)") }, { it.label }))
        }
    }
}
