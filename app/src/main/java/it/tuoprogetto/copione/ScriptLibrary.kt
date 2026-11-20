package it.tuoprogetto.copione

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID

/** Un copione salvato nella memoria del telefono. */
data class SavedScript(
    val id: String,
    val title: String,
    /** Riga di descrizione mostrata nell'elenco, es. "3 personaggi · 7 righe · 2 scene". */
    val summary: String,
    val addedAt: Long,
    val openedAt: Long,
    /** L'ultimo personaggio scelto per questo copione (per riprendere con un tocco). */
    val lastCharacter: String?,
    /** Impronta del testo: serve a non salvare due volte lo stesso copione. */
    val hash: String
)

/**
 * Archivio dei copioni nella memoria privata dell'app.
 *
 * Per ogni copione ci sono due file nella cartella: `<id>.txt` con il testo estratto dal PDF
 * e `<id>.meta` con titolo, date e ultimo personaggio. I copioni restano finché l'utente non li
 * elimina (o disinstalla l'app / cancella i dati dell'app). Non serve nessun permesso.
 *
 * Non dipende da Android: si può provare con un semplice test.
 */
class ScriptLibrary(private val dir: File) {

    init {
        dir.mkdirs()
    }

    /** I copioni salvati, il più recente (aperto per ultimo) per primo. */
    @Synchronized
    fun list(): List<SavedScript> =
        (dir.listFiles { f -> f.isFile && f.name.endsWith(META_EXT) } ?: emptyArray())
            .mapNotNull { readMeta(it) }
            .sortedByDescending { it.openedAt }

    /**
     * Salva il testo di un copione. Se lo stesso testo è già in archivio non lo duplica:
     * lo segna come aperto adesso e ritorna quello esistente.
     */
    @Synchronized
    fun save(title: String, text: String, summary: String, now: Long = System.currentTimeMillis()): SavedScript {
        val hash = sha256(text)
        val existing = list().firstOrNull { it.hash == hash }
        if (existing != null) {
            val updated = existing.copy(openedAt = now)
            writeMeta(updated)
            return updated
        }

        val id = UUID.randomUUID().toString()
        // Prima il testo, poi i dati: se qualcosa va storto a metà non resta un copione senza testo.
        textFile(id).writeText(text, Charsets.UTF_8)
        val saved = SavedScript(
            id = id,
            title = title.trim().ifEmpty { "Copione" },
            summary = summary,
            addedAt = now,
            openedAt = now,
            lastCharacter = null,
            hash = hash
        )
        writeMeta(saved)
        return saved
    }

    /** Il testo di un copione salvato, o null se non esiste. */
    @Synchronized
    fun readText(id: String): String? {
        if (!isValidId(id)) return null
        val f = textFile(id)
        return if (f.isFile) f.readText(Charsets.UTF_8) else null
    }

    /** Segna il copione come aperto adesso e ricorda il personaggio scelto (se indicato). */
    @Synchronized
    fun markOpened(id: String, character: String?, now: Long = System.currentTimeMillis()): SavedScript? {
        val current = list().firstOrNull { it.id == id } ?: return null
        val updated = current.copy(openedAt = now, lastCharacter = character ?: current.lastCharacter)
        writeMeta(updated)
        return updated
    }

    /** Elimina un copione. Ritorna true se c'era. */
    @Synchronized
    fun delete(id: String): Boolean {
        if (!isValidId(id)) return false
        val metaDeleted = metaFile(id).delete()
        val textDeleted = textFile(id).delete()
        return metaDeleted || textDeleted
    }

    // ---------------------------------------------------------------- dettagli

    private fun metaFile(id: String) = File(dir, id + META_EXT)
    private fun textFile(id: String) = File(dir, id + TEXT_EXT)

    // Gli id li generiamo noi (UUID): rifiuto tutto il resto, così nessun nome può uscire dalla cartella.
    private fun isValidId(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }

    private fun writeMeta(s: SavedScript) {
        val p = Properties()
        p.setProperty("id", s.id)
        p.setProperty("title", s.title)
        p.setProperty("summary", s.summary)
        p.setProperty("addedAt", s.addedAt.toString())
        p.setProperty("openedAt", s.openedAt.toString())
        p.setProperty("hash", s.hash)
        if (s.lastCharacter != null) p.setProperty("lastCharacter", s.lastCharacter)

        // Scrivo in un file temporaneo e poi lo rinomino: un'interruzione non lascia un file a metà.
        val target = metaFile(s.id)
        val tmp = File(dir, s.id + ".tmp")
        OutputStreamWriter(FileOutputStream(tmp), Charsets.UTF_8).use { p.store(it, null) }
        if (!tmp.renameTo(target)) {
            target.writeBytes(tmp.readBytes())
            tmp.delete()
        }
    }

    private fun readMeta(file: File): SavedScript? = try {
        val p = Properties()
        InputStreamReader(FileInputStream(file), Charsets.UTF_8).use { p.load(it) }
        val id = p.getProperty("id")
        if (id == null || !isValidId(id) || !textFile(id).isFile) {
            null // dati incompleti o testo mancante: lo ignoro
        } else {
            SavedScript(
                id = id,
                title = p.getProperty("title") ?: "Copione",
                summary = p.getProperty("summary") ?: "",
                addedAt = p.getProperty("addedAt")?.toLong() ?: 0L,
                openedAt = p.getProperty("openedAt")?.toLong() ?: 0L,
                lastCharacter = p.getProperty("lastCharacter"),
                hash = p.getProperty("hash") ?: ""
            )
        }
    } catch (e: Exception) {
        null
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val META_EXT = ".meta"
        const val TEXT_EXT = ".txt"
    }
}
