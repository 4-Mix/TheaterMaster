package it.tuoprogetto.copione.tts

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress

/** Prova il vero trasporto HTTP e i due servizi contro un server locale che li imita. */
class HttpAndStoreTest {
    private lateinit var server: HttpServer
    private val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val dirs = mutableListOf<File>()
    private lateinit var base: String

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/cognitiveservices/v1") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            seen += "AZ ${ex.requestHeaders.getFirst("Ocp-Apim-Subscription-Key")} ${ex.requestHeaders.getFirst("X-Microsoft-OutputFormat")} $body"
            val ok = ex.requestHeaders.getFirst("Ocp-Apim-Subscription-Key") == "GOOD"
            val out = if (ok) byteArrayOf(0x49, 0x44, 0x33, 4, 0) else "denied".toByteArray()
            ex.sendResponseHeaders(if (ok) 200 else 401, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.createContext("/v1/text-to-speech/") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            seen += "EL ${ex.requestURI} ${ex.requestHeaders.getFirst("xi-api-key")} $body"
            val out = """{"detail":{"status":"quota_exceeded","message":"0 credits"}}""".toByteArray()
            if (ex.requestHeaders.getFirst("xi-api-key") == "GOOD") {
                val audio = byteArrayOf(1, 2, 3, 4)
                ex.sendResponseHeaders(200, audio.size.toLong()); ex.responseBody.use { it.write(audio) }
            } else {
                ex.sendResponseHeaders(401, out.size.toLong()); ex.responseBody.use { it.write(out) }
            }
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun stop() { server.stop(0); dirs.forEach { it.deleteRecursively() } }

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
        server.stop(0)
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
