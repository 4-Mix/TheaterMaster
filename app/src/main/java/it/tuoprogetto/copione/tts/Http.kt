package it.tuoprogetto.copione.tts

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpResponse(val code: Int, val body: ByteArray) {
    val ok: Boolean get() = code in 200..299
    val text: String get() = String(body, Charsets.UTF_8)
}

/** Una richiesta HTTP bloccante. È un'interfaccia così i test possono usarne una finta. */
interface HttpTransport {
    /** Chiamala fuori dal thread principale. Se la rete non c'è lancia TtsException(NETWORK). */
    fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse
}

/** Il trasporto usato dall'app. È qui, e non dentro il ViewModel, solo perché i test possano sostituirlo. */
object TtsDefaults {
    @Volatile var transport: HttpTransport = UrlConnectionTransport()
}

class UrlConnectionTransport(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 30_000
) : HttpTransport {

    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw TtsException(TtsErrorKind.CONFIG, "Indirizzo del servizio non valido.")
        }
        try {
            conn.requestMethod = method
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.instanceFollowRedirects = false
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            return HttpResponse(code, bytes)
        } catch (e: IOException) {
            throw TtsException(TtsErrorKind.NETWORK, "Servizio non raggiungibile: controlla la connessione a internet.")
        } finally {
            conn.disconnect()
        }
    }
}
