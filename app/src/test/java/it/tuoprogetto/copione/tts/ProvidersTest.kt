package it.tuoprogetto.copione.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProvidersTest {

    private val azureSettings = AzureSettings("AZKEY", "westeurope", "audio-24khz-48kbitrate-mono-mp3", emptyList())
    private val elSettings = ElevenLabsSettings("ELKEY", "eleven_multilingual_v2", "mp3_44100_64", 0.5, 0.75, 0.0, null, emptyList())

    private fun kind(block: () -> Unit): TtsErrorKind {
        try { block() } catch (e: TtsException) { return e.kind }
        fail("doveva lanciare TtsException")
        throw IllegalStateException()
    }

    // ---------------- Azure

    @Test
    fun azure_richiestaDiSintesi() {
        val http = FakeHttp { ok(byteArrayOf(9, 9)) }
        val bytes = AzureProvider(azureSettings, http).synthesize(SpeechRequest("Ciao a tutti.", "it-IT-ElsaNeural"))
        assertEquals(listOf<Byte>(9, 9), bytes.toList())
        val r = http.requests.single()
        assertEquals("POST", r.method)
        assertEquals("https://westeurope.tts.speech.microsoft.com/cognitiveservices/v1", r.url)
        assertEquals("AZKEY", r.headers["Ocp-Apim-Subscription-Key"])
        assertEquals("audio-24khz-48kbitrate-mono-mp3", r.headers["X-Microsoft-OutputFormat"])
        assertTrue(r.headers["Content-Type"]!!.startsWith("application/ssml+xml"))
        assertTrue(r.headers["User-Agent"]!!.isNotBlank())
        assertEquals(
            "<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/synthesis\" xml:lang=\"it-IT\">" +
                "<voice name=\"it-IT-ElsaNeural\">Ciao a tutti.</voice></speak>", r.body
        )
    }

    @Test
    fun azure_ssmlEscapeEVelocita() {
        val s = AzureProvider.buildSsml("Tom & \"Jerry\" <urlano>\u0000 ok", "it-IT-DiegoNeural", 1.25)
        assertTrue(s, s.contains("<prosody rate=\"1.25\">Tom &amp; &quot;Jerry&quot; &lt;urlano&gt; ok</prosody>"))
        assertTrue(AzureProvider.buildSsml("x", "v", 1.0).contains("<voice name=\"v\">x</voice>"))
        assertEquals("a😀b", AzureProvider.escapeXml("a😀b"))      // gli emoji restano
    }

    @Test
    fun azure_erroriTradotti() {
        fun k(code: Int) = kind { AzureProvider(azureSettings, FakeHttp { err(code, "boh") }).synthesize(SpeechRequest("x", "v")) }
        assertEquals(TtsErrorKind.AUTH, k(401))
        assertEquals(TtsErrorKind.AUTH, k(403))
        assertEquals(TtsErrorKind.QUOTA, k(429))
        assertEquals(TtsErrorKind.CONFIG, k(404))
        assertEquals(TtsErrorKind.BAD_REQUEST, k(400))
        assertEquals(TtsErrorKind.BAD_REQUEST, k(415))
        assertEquals(TtsErrorKind.SERVER, k(502))
        assertEquals(TtsErrorKind.SERVER, kind { AzureProvider(azureSettings, FakeHttp { ok(ByteArray(0)) }).synthesize(SpeechRequest("x", "v")) })
    }

    @Test
    fun azure_elencoVoci_soloItaliane() {
        val json = """[
          {"ShortName":"it-IT-ElsaNeural","LocalName":"Elsa","Locale":"it-IT","Gender":"Female","Status":"GA"},
          {"ShortName":"it-IT-DiegoNeural","LocalName":"Diego","Locale":"it-IT","Gender":"Male"},
          {"ShortName":"it-IT-VecchiaNeural","LocalName":"Vecchia","Locale":"it-IT","Gender":"Female","Status":"Deprecated"},
          {"ShortName":"en-US-AvaMultilingualNeural","LocalName":"Ava Multilingual","Locale":"en-US","Gender":"Female","SecondaryLocaleList":["it-IT","fr-FR"]},
          {"ShortName":"en-US-JennyNeural","LocalName":"Jenny","Locale":"en-US","Gender":"Female"},
          {"ShortName":"de-DE-KatjaNeural","Locale":"de-DE","Gender":"Female","SecondaryLocaleList":["en-US"]}
        ]"""
        val http = FakeHttp { ok(json.toByteArray()) }
        val voices = AzureProvider(azureSettings, http).listVoices()
        assertEquals("GET", http.requests.single().method)
        assertEquals("https://westeurope.tts.speech.microsoft.com/cognitiveservices/voices/list", http.requests.single().url)
        assertEquals("AZKEY", http.requests.single().headers["Ocp-Apim-Subscription-Key"])
        assertEquals(listOf("it-IT-DiegoNeural", "it-IT-ElsaNeural", "en-US-AvaMultilingualNeural"), voices.map { it.id })
        assertEquals(VoiceGender.MALE, voices[0].gender)
        assertEquals("Ava Multilingual (multilingua)", voices[2].label)
    }

    // ---------------- ElevenLabs

    @Test
    fun elevenlabs_richiestaDiSintesi() {
        val http = FakeHttp { ok() }
        ElevenLabsProvider(elSettings, http).synthesize(SpeechRequest("Ciao \"mondo\"", "VOICE 1", 1.0))
        val r = http.requests.single()
        assertEquals("https://api.elevenlabs.io/v1/text-to-speech/VOICE+1?output_format=mp3_44100_64", r.url)
        assertEquals("ELKEY", r.headers["xi-api-key"])
        assertEquals("application/json", r.headers["Content-Type"])
        val body = com.google.gson.JsonParser.parseString(r.body).asJsonObject
        assertEquals("Ciao \"mondo\"", body.get("text").asString)
        assertEquals("eleven_multilingual_v2", body.get("model_id").asString)
        assertEquals(0.75, body.getAsJsonObject("voice_settings").get("similarity_boost").asDouble, 0.0)
        assertEquals(1.0, body.getAsJsonObject("voice_settings").get("speed").asDouble, 0.0)
        assertTrue(!body.has("language_code"))
    }

    @Test
    fun elevenlabs_velocitaLimitataELingua() {
        val http = FakeHttp { ok() }
        val p = ElevenLabsProvider(elSettings.copy(languageCode = "it", model = "eleven_flash_v2_5"), http)
        p.synthesize(SpeechRequest("x", "v", 2.0))
        val body = com.google.gson.JsonParser.parseString(http.requests.single().body).asJsonObject
        assertEquals(1.2, body.getAsJsonObject("voice_settings").get("speed").asDouble, 0.0)
        assertEquals("it", body.get("language_code").asString)
    }

    @Test
    fun elevenlabs_erroriTradotti() {
        fun k(code: Int, body: String) = kind { ElevenLabsProvider(elSettings, FakeHttp { err(code, body) }).synthesize(SpeechRequest("x", "v")) }
        assertEquals(TtsErrorKind.AUTH, k(401, """{"detail":{"status":"invalid_api_key","message":"Invalid API key"}}"""))
        // i crediti finiti arrivano come 401 con status quota_exceeded
        assertEquals(TtsErrorKind.QUOTA, k(401, """{"detail":{"status":"quota_exceeded","message":"You have 0 credits remaining"}}"""))
        assertEquals(TtsErrorKind.QUOTA, k(429, """{"detail":{"status":"too_many_concurrent_requests"}}"""))
        assertEquals(TtsErrorKind.AUTH, k(401, """{"detail":{"status":"detected_unusual_activity","message":"Free Tier usage disabled"}}"""))
        assertEquals(TtsErrorKind.CONFIG, k(404, """{"detail":{"status":"voice_not_found"}}"""))
        assertEquals(TtsErrorKind.BAD_REQUEST, k(422, """{"detail":[{"msg":"bad"}]}"""))
        assertEquals(TtsErrorKind.SERVER, k(500, "boom"))
    }

    @Test
    fun elevenlabs_elencoVoci_conPagine() {
        val page1 = """{"voices":[{"voice_id":"b","name":"Bruno","labels":{"gender":"male"}},
            {"voice_id":"a","name":"Anna","labels":{"gender":"female"}}],"has_more":true,"next_page_token":"TOK 2"}"""
        val page2 = """{"voices":[{"voice_id":"c","name":"Chiara"}],"has_more":false,"next_page_token":null}"""
        val http = FakeHttp { if (it.url.contains("next_page_token")) ok(page2.toByteArray()) else ok(page1.toByteArray()) }
        val voices = ElevenLabsProvider(elSettings, http).listVoices()
        assertEquals(listOf("a", "b", "c"), voices.map { it.id })
        assertEquals(listOf(VoiceGender.FEMALE, VoiceGender.MALE, VoiceGender.UNKNOWN), voices.map { it.gender })
        assertEquals(2, http.requests.size)
        assertTrue(http.requests[1].url.endsWith("&next_page_token=TOK+2"))
        assertEquals("ELKEY", http.requests[0].headers["xi-api-key"])
    }

    @Test
    fun impronteDiverseSeCambiaLAudio() {
        val a = ElevenLabsProvider(elSettings, FakeHttp { ok() })
        val b = ElevenLabsProvider(elSettings.copy(stability = 0.9), FakeHttp { ok() })
        assertTrue(a.fingerprint(1.0) != b.fingerprint(1.0))
        assertTrue(a.fingerprint(1.0) != a.fingerprint(1.1))
        assertTrue(AzureProvider(azureSettings, FakeHttp { ok() }).fingerprint(1.0) != a.fingerprint(1.0))
    }

    @Test
    fun fabbrica() {
        val cfg = TtsConfigParser.parse("""{ "provider": "azure", "azure": { "key": "k", "region": "westeurope" } }""")
        assertEquals(ProviderId.AZURE, TtsProviders.create(cfg, ProviderId.AZURE, FakeHttp { ok() })!!.id)
        assertEquals(null, TtsProviders.create(cfg, ProviderId.ELEVENLABS, FakeHttp { ok() }))
        assertEquals(null, TtsProviders.create(cfg, ProviderId.ANDROID, FakeHttp { ok() }))
    }
}
