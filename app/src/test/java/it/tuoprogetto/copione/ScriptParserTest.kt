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

    private val withScenes = """
        Titolo dell'opera
        ATTO I - SCENA 1
        MARCO: Ciao.
        GIULIA: Ciao a te.
        SCENA 2: La cucina
        MARCO: Hai fame?
        GIULIA: Sì.
        SCENA III
        MARCO: Basta.
    """.trimIndent()

    // Estratto reale: scene segnate con #SCENA X - TITOLO#
    private val real = """
        #SCENA 1 - INTRO#CERTA

        ANGUS: Essere o non essere... questo è il problema: se sia più nobile tollerare le percosse. Dormire! Sognare, forse. Ah...

        WILLIAM: Ahhh!!!

        COCUZZA: Ma questo attore è un vero cane!

        WILLIAM: Hai davvero ragione. Angus, non ci siamo, per la miseria! Siamo uomini, Amleto è un uomo! L'hai forse dimenticato?

        #SCENA 2 - PROVE#

        ANGUS: Dove ho sbagliato, Will?
        WILLIAM: Ma dal principio alla fine, santo Dio!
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

    // ---------- Nomi in MAIUSCOLO ----------

    @Test
    fun unaFraseConDuePuntiNonDiventaUnPersonaggio() {
        // Il PDF può andare a capo proprio dopo i due punti: "problema:" non è un personaggio
        val script = ScriptParser.parse("ANGUS: Questo è il\nproblema: se sia più nobile\nWILLIAM: Ahhh!")
        assertEquals(listOf("ANGUS", "WILLIAM"), script.characters)
        assertEquals("Questo è il problema: se sia più nobile", script.lines[0].spokenText)
    }

    @Test
    fun nomiConNumeroEPunteggiatura() {
        val script = ScriptParser.parse("SOLDATO 1: Alt!\nDON G.: Chi va là?")
        assertEquals(listOf("SOLDATO 1", "DON G."), script.characters)
    }

    // ---------- Scene ----------

    @Test
    fun senzaIntestazioniUnaSolaScena() {
        val script = ScriptParser.parse(sample)
        assertEquals(1, script.scenes.size)
        assertEquals("Tutto il copione", script.scenes[0].title)
        assertEquals(script.lines.size, script.scenes[0].endLine)
    }

    @Test
    fun riconosceLeScene() {
        val script = ScriptParser.parse(withScenes)
        assertEquals(
            listOf("ATTO I - SCENA 1", "SCENA 2: La cucina", "SCENA III"),
            script.scenes.map { it.title }
        )
        // Le intestazioni non diventano battute e i personaggi restano due
        assertEquals(listOf("MARCO", "GIULIA"), script.characters)
    }

    @Test
    fun frontespizioNonDiventaUnaScena() {
        val script = ScriptParser.parse(withScenes)
        // "Titolo dell'opera" è prima della prima scena e non ha battute: nessuna scena "Inizio"
        assertEquals(3, script.scenes.size)
    }

    @Test
    fun indiciAttiviDiUnaScena() {
        val script = ScriptParser.parse(withScenes)
        // La scena 2 (indice 1) contiene le righe 3 e 4
        assertEquals(listOf(3, 4), script.activeIndices(setOf(1)))
        // Scene 1 e 3 (indici 0 e 2), in ordine
        assertEquals(listOf(1, 2, 5), script.activeIndices(setOf(2, 0)))
    }

    @Test
    fun unisceAttoEScenaSuRigheSeparate() {
        val script = ScriptParser.parse("ATTO I\nSCENA 1\nMARCO: Ciao.")
        assertEquals(1, script.scenes.size)
        assertEquals("ATTO I – SCENA 1", script.scenes[0].title)
    }

    @Test
    fun unaBattutaChePartePerAttoNonEUnaScena() {
        val script = ScriptParser.parse("MARCO: Ciao.\nAtto di coraggio, davvero.")
        assertEquals(1, script.scenes.size)
        assertEquals("Ciao. Atto di coraggio, davvero.", script.lines[0].spokenText)
    }

    // ---------- Scene con i cancelletti ----------

    @Test
    fun sceneConICancelletti() {
        val script = ScriptParser.parse(real)
        assertEquals(listOf("SCENA 1 - INTRO", "SCENA 2 - PROVE"), script.scenes.map { it.title })
        assertEquals(listOf("ANGUS", "WILLIAM", "COCUZZA"), script.characters)
    }

    @Test
    fun testoDopoIlSecondoCancelletto() {
        val script = ScriptParser.parse(real)
        // "CERTA" è attaccato a "#SCENA 1 - INTRO#": diventa una riga senza personaggio
        assertNull(script.lines[0].character)
        assertEquals("CERTA", script.lines[0].segments.filterIsInstance<Segment.Speech>().single().text)
    }

    @Test
    fun leBattuteDelleScenePartonoDallaGiustaRiga() {
        val script = ScriptParser.parse(real)
        val (s1, s2) = script.scenes
        // Scena 1: CERTA + 4 battute = 5 righe; scena 2: 2 battute
        assertEquals(5, s1.size)
        assertEquals(2, s2.size)
        assertEquals("ANGUS", script.lines[s2.startLine].character)
        assertEquals("Dove ho sbagliato, Will?", script.lines[s2.startLine].spokenText)
    }

    @Test
    fun unaBattutaNonContinuaAttraversoUnaScena() {
        val script = ScriptParser.parse("ANGUS: Ciao.\n#SCENA 2 - B#\nsenza nome")
        assertEquals(2, script.scenes.size)
        // "senza nome" non si attacca alla battuta di ANGUS della scena precedente
        assertEquals("Ciao.", script.lines[0].spokenText)
        assertNull(script.lines[1].character)
    }
}
