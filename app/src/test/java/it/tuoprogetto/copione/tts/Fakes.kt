package it.tuoprogetto.copione.tts

import java.io.File
import java.nio.file.Files

class Recorded(val method: String, val url: String, val headers: Map<String, String>, val body: String?)

/** Un trasporto HTTP finto: registra le richieste e risponde con quello che decide il test. */
class FakeHttp(var handler: (Recorded) -> HttpResponse) : HttpTransport {
    val requests = java.util.concurrent.CopyOnWriteArrayList<Recorded>()
    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse {
        val r = Recorded(method, url, headers, body?.toString(Charsets.UTF_8))
        requests += r
        return handler(r)
    }
}

fun ok(bytes: ByteArray = byteArrayOf(1, 2, 3)) = HttpResponse(200, bytes)
fun err(code: Int, body: String = "") = HttpResponse(code, body.toByteArray())

fun tempDir(): File = Files.createTempDirectory("tts-test").toFile()

/** Un servizio finto che conta le chiamate. */
class FakeProvider(
    override val id: ProviderId = ProviderId.AZURE,
    override val maxChars: Int = 1000,
    var behaviour: (SpeechRequest) -> ByteArray = { it.text.toByteArray() }
) : TtsProvider {
    val calls = java.util.concurrent.CopyOnWriteArrayList<SpeechRequest>()
    override fun fingerprint(speed: Double) = "fake|$speed"
    override fun synthesize(request: SpeechRequest): ByteArray { calls += request; return behaviour(request) }
    override fun listVoices(): List<CloudVoice> = emptyList()
}
