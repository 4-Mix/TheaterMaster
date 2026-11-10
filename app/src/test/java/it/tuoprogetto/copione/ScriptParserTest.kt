package it.tuoprogetto.copione

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScriptParserTest {

    private val sample = """
        MARCO: Ciao Giulia! (entra di corsa) Non ci credo.
        GIULIA: (si volta, sorpresa) Marco?
        Che ci fai qui?
        (Marco si siede)
        MARCO: Sono venuto a dirti la verità.
    """.trimIndent()

    @Test
    fun riconosceIPersonaggi() {
        val script = ScriptParser.parse(sample)
        assertEquals(listOf("MARCO", "GIULIA"), script.characters)
    }

    @Test
    fun separaParlatoEAzioni() {
        val line = ScriptParser.parse(sample).lines[0]
        assertEquals("Ciao Giulia! Non ci credo.", line.spokenText)
        assertEquals(listOf("entra di corsa"), line.actions)
    }

    @Test
    fun uneRigheDiContinuazione() {
        val line = ScriptParser.parse(sample).lines[1]
        assertEquals("Marco? Che ci fai qui?", line.spokenText)
        assertEquals(listOf("si volta, sorpresa"), line.actions)
    }

    @Test
    fun didascaliaSenzaPersonaggio() {
        val line = ScriptParser.parse(sample).lines[2]
        assertNull(line.character)
        assertEquals(listOf("Marco si siede"), line.actions)
    }
}
