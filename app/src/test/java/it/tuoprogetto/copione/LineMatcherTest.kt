package it.tuoprogetto.copione

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LineMatcherTest {

    @Test
    fun finalTranscriptAtOrAboveThresholdAdvancesAutomaticallyOnlyOnce() {
        val session = LineVerificationSession("uno due tre quattro cinque sei sette otto nove dieci")

        assertTrue(session.submitFinal("uno due tre quattro cinque sei sette otto nove diverso"))
        assertEquals(90, session.state.result?.scorePercent)
        assertTrue(session.state.autoAdvanced)
        assertFalse(session.submitFinal("uno due tre quattro cinque sei sette otto nove dieci"))
        assertFalse(session.advanceManually())
    }

    @Test
    fun exactEightyFivePercentMeetsTheDefaultThreshold() {
        val expected = "uno due tre quattro cinque sei sette otto nove dieci " +
            "undici dodici tredici quattordici quindici sedici diciassette diciotto diciannove venti"
        val session = LineVerificationSession(expected)

        assertTrue(
            session.submitFinal(
                "uno due tre quattro cinque sei sette otto nove dieci " +
                    "undici dodici tredici quattordici quindici sedici diciassette altro altro altro"
            )
        )
        assertEquals(85, session.state.result?.scorePercent)
    }

    @Test
    fun percentageBelowThresholdIsNotRoundedUpToAnAutomaticPass() {
        val expected = "uno due tre quattro cinque sei sette otto nove dieci undici dodici tredici"
        val session = LineVerificationSession(expected)

        assertFalse(
            session.submitFinal(
                "uno due tre quattro cinque sei sette otto nove dieci undici sbagliato errato"
            )
        )
        assertEquals(84, session.state.result?.scorePercent)
    }

    @Test
    fun transcriptBelowThresholdDoesNotAdvanceAndReportsWordDifferences() {
        val session = LineVerificationSession("uno due tre quattro cinque sei sette otto nove dieci")

        assertFalse(session.submitFinal("uno due tre quattro cinque sei sette otto parole frase"))
        assertEquals(80, session.state.result?.scorePercent)
        assertFalse(session.state.advanced)
        assertEquals(2, session.state.result?.differences?.size)
        assertTrue(session.state.result?.differences?.all {
            it.type == WordDifferenceType.REPLACED
        } == true)
    }

    @Test
    fun actorCanRepeatAfterLowScoreAndPassOnTheNextAttempt() {
        val session = LineVerificationSession("uno due tre quattro cinque sei sette otto nove dieci")
        assertFalse(session.submitFinal("uno due tre quattro cinque sei sette parole frase dieci"))
        assertEquals(80, session.state.result?.scorePercent)
        assertFalse(session.state.advanced)

        session.repeatFromStart()

        assertEquals("", session.state.transcript)
        assertEquals("", session.state.partialTranscript)
        assertEquals("", session.state.previewTranscript)
        assertNull(session.state.result)
        assertTrue(session.submitFinal("uno due tre quattro cinque sei sette otto nove dieci"))
        assertEquals(100, session.state.result?.scorePercent)
        assertEquals("uno due tre quattro cinque sei sette otto nove dieci", session.state.transcript)
        assertTrue(session.state.autoAdvanced)
    }

    @Test
    fun manualAdvanceRemainsAvailableAfterLowScoreAndIsIdempotent() {
        val session = LineVerificationSession("uno due tre quattro cinque")
        assertFalse(session.submitFinal("uno due tre parole cinque"))

        assertTrue(session.advanceManually())
        assertTrue(session.state.manuallyAdvanced)
        assertFalse(session.submitFinal("uno due tre quattro cinque"))
        assertFalse(session.advanceManually())
    }

    @Test
    fun incompleteRecognitionIsRetainedAndCanBeContinued() {
        val session = LineVerificationSession("uno due tre quattro cinque sei sette otto nove dieci")
        session.recordIncomplete("uno due tre")
        session.beginAttempt()
        session.updatePartial("quattro cinque")
        assertEquals("uno due tre quattro cinque", session.state.previewTranscript)

        assertTrue(session.submitFinal("quattro cinque sei sette otto nove dieci"))
        assertEquals("uno due tre quattro cinque sei sette otto nove dieci", session.state.transcript)
        assertEquals(100, session.state.result?.scorePercent)
    }

    @Test
    fun incompleteRecognitionNeverAutoAdvancesWithoutAFinalResult() {
        val expected = "uno due tre quattro cinque"
        val session = LineVerificationSession(expected)

        session.recordIncomplete(expected)

        assertEquals(100, session.state.result?.scorePercent)
        assertFalse(session.state.advanced)
        assertFalse(session.state.autoAdvanced)
    }

    @Test
    fun scoreIgnoresPunctuationAndAccentDifferences() {
        val result = LineMatcher.compare("Perché, amore!", "perche amore")

        assertEquals(100, result.scorePercent)
        assertTrue(result.differences.isEmpty())
    }

    @Test
    fun reportsMissingAndAddedWords() {
        val missing = LineMatcher.compare("uno due tre", "uno tre")
        val added = LineMatcher.compare("uno tre", "uno due tre")

        assertTrue(missing.differences.any { it.type == WordDifferenceType.MISSING })
        assertTrue(added.differences.any { it.type == WordDifferenceType.ADDED })
    }
}
