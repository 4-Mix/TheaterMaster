package it.tuoprogetto.copione

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PacingTest {

    @Test
    fun testoVuotoUsaIlMinimo() {
        assertEquals(Pacing.MIN_MS, Pacing.estimateMillis("", 0, AutoSpeed.NORMALE))
    }

    @Test
    fun calcoloSuUnaFraseCorta() {
        // 600 (respiro) + 3 parole * 430 + 350 (fine frase) = 2240
        assertEquals(2240L, Pacing.estimateMillis("Ciao a tutti.", 0, AutoSpeed.NORMALE))
    }

    @Test
    fun leVirgoleAggiungonoUnaPausa() {
        // 600 + 3 * 430 + 150 (virgola) + 350 = 2390
        assertEquals(2390L, Pacing.estimateMillis("Ciao, a tutti.", 0, AutoSpeed.NORMALE))
    }

    @Test
    fun ipuntiDiSospensioneContanoUnaVolta() {
        assertEquals(
            Pacing.estimateMillis("Ah.", 0, AutoSpeed.NORMALE),
            Pacing.estimateMillis("Ah...", 0, AutoSpeed.NORMALE)
        )
    }

    @Test
    fun ogniAzioneAggiungeUnSecondo() {
        val senza = Pacing.estimateMillis("Ciao a tutti.", 0, AutoSpeed.NORMALE)
        val con = Pacing.estimateMillis("Ciao a tutti.", 1, AutoSpeed.NORMALE)
        assertEquals(1000L, con - senza)
    }

    @Test
    fun unaBattutaSoloAzioneDuraAlmenoIlMinimo() {
        assertTrue(Pacing.estimateMillis("", 1, AutoSpeed.VELOCE) >= Pacing.MIN_MS)
    }

    @Test
    fun piuTestoPiuTempo() {
        val corta = Pacing.estimateMillis("Sì.", 0, AutoSpeed.NORMALE)
        val lunga = Pacing.estimateMillis(
            "Essere o non essere, questo è il problema: se sia più nobile tollerare le percosse.",
            0, AutoSpeed.NORMALE
        )
        assertTrue(lunga > corta)
    }

    @Test
    fun ilRitmoCambiaIlTempo() {
        val text = "Dormire, forse sognare. Ah, questo è il problema."
        val calmo = Pacing.estimateMillis(text, 0, AutoSpeed.CALMO)
        val normale = Pacing.estimateMillis(text, 0, AutoSpeed.NORMALE)
        val veloce = Pacing.estimateMillis(text, 0, AutoSpeed.VELOCE)
        assertTrue(calmo > normale)
        assertTrue(normale > veloce)
    }

    @Test
    fun usaIlTestoParlatoDellaRiga() {
        val line = ScriptParser.parse("LAURA: (si siede) Ciao a tutti.").lines[0]
        // stesse parole e pausa della frase corta + 1 azione
        assertEquals(3240L, Pacing.estimateMillis(line, AutoSpeed.NORMALE))
    }
}
