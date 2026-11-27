package it.tuoprogetto.copione.tts

import java.io.File
import java.security.MessageDigest

/**
 * Le frasi già generate, salvate nella memoria del telefono: una frase si paga una volta sola,
 * e le prove successive funzionano anche senza internet.
 * Quando si supera lo spazio massimo si cancellano i file usati meno di recente.
 */
class AudioCache(
    private val dir: File,
    private val maxBytes: Long,
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    init { dir.mkdirs() }

    /** Il nome del file: un'impronta di tutto ciò che cambia l'audio (servizio, voce, impostazioni, testo). */
    fun key(parts: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        parts.forEach { md.update(it.toByteArray(Charsets.UTF_8)); md.update(0x01) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun fileFor(key: String) = File(dir, "$key.mp3")

    /** Il file in cache, o null. Lo segna come usato adesso. */
    @Synchronized
    fun get(key: String): File? {
        val f = fileFor(key)
        if (!f.isFile || f.length() == 0L) return null
        f.setLastModified(now())
        return f
    }

    /** Come get(), senza segnare l'uso (per i conteggi). */
    @Synchronized
    fun contains(key: String): Boolean = fileFor(key).let { it.isFile && it.length() > 0L }

    @Synchronized
    fun put(key: String, bytes: ByteArray): File {
        val target = fileFor(key)
        val tmp = File(dir, "$key.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw java.io.IOException("Non riesco a salvare l'audio.")
            }
        }
        target.setLastModified(now())
        evict(keep = target)
        return target
    }

    @Synchronized
    fun remove(key: String) { fileFor(key).delete() }

    @Synchronized
    fun sizeBytes(): Long = files().sumOf { it.length() }

    @Synchronized
    fun count(): Int = files().size

    @Synchronized
    fun clear() { files().forEach { it.delete() } }

    private fun files(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".mp3") }?.toList() ?: emptyList()

    private fun evict(keep: File) {
        var total = files().sumOf { it.length() }
        if (total <= maxBytes) return
        for (f in files().filter { it != keep }.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            total -= f.length()
            f.delete()
        }
    }
}
