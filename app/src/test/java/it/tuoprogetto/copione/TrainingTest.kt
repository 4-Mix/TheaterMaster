package it.tuoprogetto.copione

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrainingTest {

    private val tenWords = listOf(
        "Questa", "sera", "ricordo", "tutte", "queste", "parole", "scritte", "sulla", "pagina", "bianca"
    )

    @Test
    fun leParoleCortePiuNonSiNascondonoMai() {
        val words = listOf("il", "cane", "è", "grande")
        // sono adatte solo "cane" (1) e "grande" (3)
        for (seed in 1L..30L) {
            val masked = Training.maskedIndices(words, TrainingLevel.DIFFICILE, seed)
            assertTrue(masked.all { it == 1 || it == 3 })
        }
    }

    @Test
    fun ilLivelloDecideQuanteParoleNascondere() {
        assertEquals(3, Training.maskedIndices(tenWords, TrainingLevel.FACILE, 7).size)   // 25% di 10, arrotondato
        assertEquals(5, Training.maskedIndices(tenWords, TrainingLevel.MEDIO, 7).size)
        assertEquals(8, Training.maskedIndices(tenWords, TrainingLevel.DIFFICILE, 7).size) // 75% di 10, arrotondato
    }

    @Test
    fun conLoStessoSemeIBuchiRestanoFermi() {
        assertEquals(
            Training.maskedIndices(tenWords, TrainingLevel.MEDIO, 42),
            Training.maskedIndices(tenWords, TrainingLevel.MEDIO, 42)
        )
    }

    @Test
    fun conSemiDiversiIBuchiCambiano() {
        val results = (1L..20L).map { Training.maskedIndices(tenWords, TrainingLevel.MEDIO, it) }.toSet()
        assertTrue(results.size > 1)
    }

    @Test
    fun almenoUnaParolaSeCenEUnaAdatta() {
        assertEquals(setOf(0), Training.maskedIndices(listOf("Ciao"), TrainingLevel.FACILE, 1))
    }

    @Test
    fun senzaParoleAdatteNonNascondeNiente() {
        assertTrue(Training.maskedIndices(listOf("a", "il", "è"), TrainingLevel.DIFFICILE, 1).isEmpty())
        assertTrue(Training.maskedIndices(emptyList(), TrainingLevel.MEDIO, 1).isEmpty())
    }

    @Test
    fun mascheraConIniziale() {
        assertEquals("p_______:", Training.maskWord("problema:", showInitial = true))
        assertEquals("d'___", Training.maskWord("d'una", showInitial = true))
        assertEquals("E_____...", Training.maskWord("Essere...", showInitial = true))
    }

    @Test
    fun mascheraSenzaIniziale() {
        assertEquals("________:", Training.maskWord("problema:", showInitial = false))
        assertEquals("¿____?", Training.maskWord("¿dove?", showInitial = false))
    }

    @Test
    fun laMascheraTienePariLaLunghezza() {
        for (w in listOf("problema:", "d'una", "Essere...", "«ciao»")) {
            assertEquals(w.length, Training.maskWord(w, true).length)
            assertEquals(w.length, Training.maskWord(w, false).length)
        }
    }

    @Test
    fun leParoleDaDireEscludonoLeAzioni() {
        val line = ScriptParser.parse("LAURA: Ciao (si siede) a tutti, amici.").lines[0]
        assertEquals(listOf("Ciao", "a", "tutti,", "amici."), Training.speechWords(line.segments))
    }

    @Test
    fun ilSemeCambiaDaRigaARiga() {
        assertTrue(Training.lineSeed(5, 1) != Training.lineSeed(5, 2))
        assertTrue(Training.lineSeed(5, 1) != Training.lineSeed(6, 1))
    }
}
