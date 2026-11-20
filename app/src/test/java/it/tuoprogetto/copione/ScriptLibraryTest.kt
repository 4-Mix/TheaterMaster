package it.tuoprogetto.copione

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ScriptLibraryTest {

    private lateinit var dir: File
    private lateinit var lib: ScriptLibrary

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("copioni-test").toFile()
        lib = ScriptLibrary(dir)
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun inizialmenteVuota() {
        assertTrue(lib.list().isEmpty())
    }

    @Test
    fun salvaERileggeIlTesto() {
        val saved = lib.save("Amleto", "AMLETO: Essere o non essere.", "1 personaggio", now = 100)
        assertEquals("AMLETO: Essere o non essere.", lib.readText(saved.id))
        val list = lib.list()
        assertEquals(1, list.size)
        assertEquals("Amleto", list[0].title)
        assertEquals("1 personaggio", list[0].summary)
        assertEquals(100L, list[0].addedAt)
        assertNull(list[0].lastCharacter)
    }

    @Test
    fun restaSalvatoAnchePiuTardi() {
        // Una nuova istanza sulla stessa cartella (come alla riapertura dell'app) vede gli stessi copioni
        val saved = lib.save("Amleto", "AMLETO: Ciao.", "", now = 1)
        val reopened = ScriptLibrary(dir)
        assertEquals(listOf(saved.id), reopened.list().map { it.id })
        assertEquals("AMLETO: Ciao.", reopened.readText(saved.id))
    }

    @Test
    fun loStessoTestoNonSiDuplica() {
        val first = lib.save("Prima", "A: uno", "", now = 10)
        val again = lib.save("Altro nome", "A: uno", "", now = 20)
        assertEquals(first.id, again.id)
        assertEquals(1, lib.list().size)
        assertEquals("Prima", lib.list()[0].title)
        assertEquals(20L, lib.list()[0].openedAt)
    }

    @Test
    fun copioniDiversiRestanoSeparatiEOrdinatiPerUltimaApertura() {
        val a = lib.save("A", "A: uno", "", now = 10)
        val b = lib.save("B", "B: due", "", now = 20)
        assertEquals(listOf(b.id, a.id), lib.list().map { it.id })
        lib.markOpened(a.id, null, now = 30)
        assertEquals(listOf(a.id, b.id), lib.list().map { it.id })
    }

    @Test
    fun ricordaLUltimoPersonaggio() {
        val s = lib.save("A", "LAURA: ciao", "", now = 1)
        lib.markOpened(s.id, "LAURA", now = 2)
        assertEquals("LAURA", lib.list()[0].lastCharacter)
        // aprirlo senza indicare un personaggio non cancella quello ricordato
        lib.markOpened(s.id, null, now = 3)
        assertEquals("LAURA", lib.list()[0].lastCharacter)
    }

    @Test
    fun eliminaTestoEDati() {
        val s = lib.save("A", "A: uno", "", now = 1)
        assertTrue(lib.delete(s.id))
        assertTrue(lib.list().isEmpty())
        assertNull(lib.readText(s.id))
        assertEquals(0, dir.listFiles()!!.size)
        assertFalse(lib.delete(s.id))
    }

    @Test
    fun accentiEPunteggiaturaSpecialeSopravvivono() {
        val title = "L'attrice è già qui – scena 1: «Perché?»"
        val text = "#SCENA 1 - Perché#\nLAURA: Sì, è già qui… (sorride)\n"
        val s = lib.save(title, text, "1 personaggio · 2 righe", now = 1)
        val back = ScriptLibrary(dir).list()[0]
        assertEquals(title, back.title)
        assertEquals(text, ScriptLibrary(dir).readText(s.id))
    }

    @Test
    fun unFileDiDatiRovinatoVieneIgnorato() {
        val good = lib.save("Buono", "A: uno", "", now = 1)
        File(dir, "rotto.meta").writeText("questo non è un file valido")
        File(dir, "senzatesto.meta").writeText("id=senzatesto\ntitle=X\naddedAt=1\nopenedAt=1\nhash=h")
        assertEquals(listOf(good.id), lib.list().map { it.id })
    }

    @Test
    fun unNomeFileFuoriDallaCartellaNonSiApre() {
        File(dir.parentFile, "segreto.txt").writeText("non toccare")
        assertNull(lib.readText("../segreto"))
        assertFalse(lib.delete("../segreto"))
        assertTrue(File(dir.parentFile, "segreto.txt").exists())
        File(dir.parentFile, "segreto.txt").delete()
    }

    @Test
    fun titoloVuotoDiventaCopione() {
        assertEquals("Copione", lib.save("   ", "A: uno", "", now = 1).title)
    }

    @Test
    fun readTextDiUnIdSconosciuto() {
        assertNull(lib.readText("non-esiste"))
        assertNull(lib.markOpened("non-esiste", "X"))
    }
}
