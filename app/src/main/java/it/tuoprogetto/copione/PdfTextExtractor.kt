package it.tuoprogetto.copione

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Estrae il testo da un PDF scelto dall'utente.
 * Funziona solo con PDF che contengono testo vero (non scansioni/immagini).
 */
object PdfTextExtractor {

    suspend fun extract(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(context.applicationContext)

        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("File non apribile")

        val raw = stream.use { input ->
            PDDocument.load(input).use { doc ->
                PDFTextStripper().apply { sortByPosition = true }.getText(doc)
            }
        }
        clean(raw)
    }

    /** Toglie le righe che sono solo numeri di pagina e i caratteri di cambio pagina. */
    internal fun clean(raw: String): String =
        raw.replace("\u000C", "\n")
            .lines()
            .filterNot { it.trim().matches(Regex("""\d{1,4}""")) }
            .joinToString("\n")
}
