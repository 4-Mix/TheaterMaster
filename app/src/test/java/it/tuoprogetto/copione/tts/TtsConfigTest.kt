package it.tuoprogetto.copione.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TtsConfigTest {

    private fun fails(json: String, contains: String) {
        try {
            TtsConfigParser.parse(json)
            fail("doveva dare errore: $contains")
        } catch (e: ConfigException) {
            assertTrue("messaggio: ${e.message}", e.message!!.contains(contains, ignoreCase = true))
        }
    }

    @Test
    fun configurazioneCompleta() {
        val c = TtsConfigParser.parse("""
            {
              "provider": "elevenlabs", "fallbackToAndroid": false, "speed": 1.1, "cacheMaxMb": 50,
              "azure": { "key": "abc123", "region": "WestEurope", "voices": [
                 { "id": "it-IT-ElsaNeural", "label": "Elsa", "gender": "donna" },
                 { "id": "it-IT-DiegoNeural", "gender": "male" } ] },
              "elevenlabs": { "apiKey": "xyz", "stability": 0.3, "similarityBoost": 0.9, "style": 0.2, "languageCode": "it" }
            }""")
        assertEquals(ProviderId.ELEVENLABS, c.provider)
        assertFalse(c.fallbackToAndroid)
        assertEquals(1.1, c.speed, 0.0001)
        assertEquals(50, c.cacheMaxMb)
        assertEquals("westeurope", c.azure!!.region)           // minuscolo
        assertEquals(TtsConfigParser.DEFAULT_AZURE_FORMAT, c.azure!!.outputFormat)
        assertEquals(listOf("Elsa", "it-IT-DiegoNeural"), c.azure!!.voices.map { it.label })
        assertEquals(listOf(VoiceGender.FEMALE, VoiceGender.MALE), c.azure!!.voices.map { it.gender })
        assertEquals(0.3, c.elevenLabs!!.stability, 0.0001)
        assertEquals("it", c.elevenLabs!!.languageCode)
        assertEquals(TtsConfigParser.DEFAULT_ELEVENLABS_MODEL, c.elevenLabs!!.model)
        assertEquals(listOf(ProviderId.AZURE, ProviderId.ELEVENLABS), c.cloudProviders)
    }

    @Test
    fun valoriPredefiniti() {
        val c = TtsConfigParser.parse("""{ "azure": { "key": "k", "region": "westeurope" } }""")
        assertEquals(ProviderId.AZURE, c.provider)
        assertTrue(c.fallbackToAndroid)
        assertEquals(1.0, c.speed, 0.0)
        assertEquals(200, c.cacheMaxMb)
        assertTrue(c.azure!!.voices.isEmpty())                   // l'elenco si chiede al servizio
        assertNull(c.elevenLabs)
    }

    @Test
    fun iCommentiSonoAmmessi() {
        val c = TtsConfigParser.parse("""
            // la mia configurazione
            {
              "provider": "azure", // servizio
              "azure": { "key": "k", "region": "westeurope" }
            }""")
        assertNotNull(c.azure)
    }

    @Test
    fun sezioniNonCompilateContanoComeAssenti() {
        val c = TtsConfigParser.parse("""
            { "provider": "azure",
              "azure": { "key": "k", "region": "westeurope" },
              "elevenlabs": { "apiKey": "INSERISCI_LA_TUA_CHIAVE" } }""")
        assertNull(c.elevenLabs)
        assertEquals(listOf(ProviderId.AZURE), c.cloudProviders)
    }

    @Test
    fun androidNonServonoChiavi() {
        val c = TtsConfigParser.parse("""{ "provider": "android" }""")
        assertEquals(ProviderId.ANDROID, c.provider)
        assertTrue(c.cloudProviders.isEmpty())
    }

    @Test
    fun servizioScelto_senzaChiave_daErrore() {
        fails("""{ "provider": "azure", "azure": { "key": "INSERISCI_QUI", "region": "westeurope" } }""", "azure")
        fails("""{ "provider": "elevenlabs" }""", "elevenlabs")
    }

    @Test
    fun erroriChiari() {
        fails("non è json {", "JSON")
        fails("[1,2]", "oggetto")
        fails("""{ "provider": "google" }""", "provider")
        fails("""{ "azure": { "key": "k" } }""", "regione")
        fails("""{ "azure": { "key": "k", "region": "west europe" } }""", "regione")
        fails("""{ "azure": { "key": "k", "region": "westeurope", "outputFormat": "wav" } }""", "outputFormat")
        fails("""{ "elevenlabs": { "apiKey": "k", "outputFormat": "pcm_16000" } }""", "outputFormat")
        fails("""{ "speed": "veloce", "azure": { "key": "k", "region": "r" } }""", "numero")
        fails("""{ "fallbackToAndroid": "si", "azure": { "key": "k", "region": "r" } }""", "true")
        fails("""{ "azure": { "key": "k", "region": "westeurope", "voices": "tutte" } }""", "elenco")
        fails("""{ "azure": { "key": "k", "region": "westeurope", "voices": [ { "label": "x" } ] } }""", "id")
        fails("""{ "azure": "k" }""", "sezione")
    }

    @Test
    fun valoriFuoriScalaVengonoLimitati() {
        val c = TtsConfigParser.parse("""{ "speed": 9, "cacheMaxMb": 1,
            "elevenlabs": { "apiKey": "k", "stability": 4 } }""".replace("{ \"speed\"", "{ \"provider\": \"elevenlabs\", \"speed\""))
        assertEquals(2.0, c.speed, 0.0)
        assertEquals(10, c.cacheMaxMb)
        assertEquals(1.0, c.elevenLabs!!.stability, 0.0)
    }

    @Test
    fun chiaveMascherata() {
        assertEquals("••••", TtsConfigParser.maskKey("corta"))
        assertEquals("sk_…a1", TtsConfigParser.maskKey("sk_1234567890a1"))
    }

    @Test
    fun alias_ElevenLabsConMaiuscola() {
        assertNotNull(TtsConfigParser.parse("""{ "provider": "elevenlabs", "elevenLabs": { "apiKey": "k" } }""").elevenLabs)
    }
}
