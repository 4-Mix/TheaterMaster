package it.tuoprogetto.copione.tts

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File

/** Prova il vero trasporto HTTP e i due servizi contro un server locale che li imita. */
class HttpAndStoreTest {
    private lateinit var server: MockWebServer
    private var serverStopped = false
    private val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val dirs = mutableListOf<File>()
    private lateinit var base: String

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                return when {
                    request.path == "/cognitiveservices/v1" -> {
                        val key = request.getHeader("Ocp-Apim-Subscription-Key")
                        seen += "AZ $key ${request.getHeader("X-Microsoft-OutputFormat")} $body"
                        val output = if (key == "GOOD") {
                            byteArrayOf(0x49, 0x44, 0x33, 4, 0)
                        } else {
                            "denied".toByteArray()
                        }
                        MockResponse()
                            .setResponseCode(if (key == "GOOD") 200 else 401)
                            .setBody(Buffer().write(output))
                    }

                    request.path?.startsWith("/v1/text-to-speech/") == true -> {
                        val key = request.getHeader("xi-api-key")
                        seen += "EL ${request.path} $key $body"
                        if (key == "GOOD") {
                            MockResponse().setResponseCode(200).setBody(Buffer().write(byteArrayOf(1, 2, 3, 4)))
                        } else {
                            MockResponse()
                                .setResponseCode(401)
                                .setBody("""{"detail":{"status":"quota_exceeded","message":"0 credits"}}""")
                        }
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        base = server.url("/").toString().removeSuffix("/")
    }

    @After
    fun stop() {
        if (!serverStopped) server.shutdown()
        dirs.forEach { it.deleteRecursively() }
    }

    @Test
    fun azure_conServerVero() {
        val p = AzureProvider(AzureSettings("GOOD", "westeurope", "audio-24khz-48kbitrate-mono-mp3", emptyList()), UrlConnectionTransport(), base)
        val audio = p.synthesize(SpeechRequest("Ciao & ciao", "it-IT-ElsaNeural"))
        assertEquals(5, audio.size)
        assertTrue(seen[0], seen[0].startsWith("AZ GOOD audio-24khz-48kbitrate-mono-mp3 <speak"))
        assertTrue(seen[0].contains("Ciao &amp; ciao"))

        val bad = AzureProvider(AzureSettings("BAD", "westeurope", "audio-24khz-48kbitrate-mono-mp3", emptyList()), UrlConnectionTransport(), base)
        try { bad.synthesize(SpeechRequest("x", "v")); fail() } catch (e: TtsException) {
            assertEquals(TtsErrorKind.AUTH, e.kind); assertTrue(e.message!!.contains("401"))
        }
    }

    @Test
    fun elevenlabs_conServerVero() {
        fun settings(key: String) = ElevenLabsSettings(key, "eleven_multilingual_v2", "mp3_44100_64", 0.5, 0.75, 0.0, null, emptyList())
        val audio = ElevenLabsProvider(settings("GOOD"), UrlConnectionTransport(), base).synthesize(SpeechRequest("Ciao", "abc"))
        assertEquals(4, audio.size)
        assertTrue(seen[0], seen[0].startsWith("EL /v1/text-to-speech/abc?output_format=mp3_44100_64 GOOD {"))
        try { ElevenLabsProvider(settings("BAD"), UrlConnectionTransport(), base).synthesize(SpeechRequest("x", "abc")); fail() }
        catch (e: TtsException) { assertEquals(TtsErrorKind.QUOTA, e.kind) }
    }

    @Test
    fun serverIrraggiungibile_eNetworkError() {
        server.shutdown()
        serverStopped = true
        try { UrlConnectionTransport(500, 500).send("GET", "$base/x", emptyMap(), null); fail() }
        catch (e: TtsException) { assertEquals(TtsErrorKind.NETWORK, e.kind) }
        try { UrlConnectionTransport().send("GET", "non un indirizzo", emptyMap(), null); fail() }
        catch (e: Exception) { assertTrue(e is TtsException || e is java.net.MalformedURLException) }
    }

    @Test
    fun archivioDellaConfigurazione() {
        val dir = tempDir().also { dirs += it }
        val store = TtsConfigStore(dir)
        assertTrue(store.load() is TtsConfigStore.Loaded.Missing)

        val c = store.save("""{ "azure": { "key": "k", "region": "westeurope" } }""")
        assertEquals(ProviderId.AZURE, c.provider)
        assertEquals(ProviderId.AZURE, (store.load() as TtsConfigStore.Loaded.Ok).config.provider)

        // un file sbagliato non cancella quello buono
        try { store.save("{ rotto"); fail() } catch (e: ConfigException) { /* giusto */ }
        assertTrue(store.load() is TtsConfigStore.Loaded.Ok)
        // il BOM che a volte aggiungono gli editor di Windows non dà fastidio
        store.save("﻿" + """{ "provider": "android" }""")
        assertEquals(ProviderId.ANDROID, (store.load() as TtsConfigStore.Loaded.Ok).config.provider)

        File(dir, TtsConfigStore.FILE_NAME).writeText("{ guasto")
        assertTrue(store.load() is TtsConfigStore.Loaded.Invalid)
        store.clear()
        assertTrue(store.load() is TtsConfigStore.Loaded.Missing)
        try { store.save("x".repeat(TtsConfigStore.MAX_CHARS + 1)); fail() } catch (e: ConfigException) { /* troppo grande */ }
    }

    @Test
    fun elencoVociSalvato() {
        val dir = tempDir().also { dirs += it }
        val cat = VoiceCatalog(dir)
        assertNull(cat.read(ProviderId.AZURE))
        val voices = listOf(CloudVoice("it-IT-ElsaNeural", "Elsa", VoiceGender.FEMALE), CloudVoice("x", "X"))
        cat.write(ProviderId.AZURE, voices)
        assertEquals(voices, cat.read(ProviderId.AZURE))
        assertNull(cat.read(ProviderId.ELEVENLABS))
        cat.clear(); assertNull(cat.read(ProviderId.AZURE))
    }
}
