package it.tuoprogetto.copione

import kotlin.math.max
import kotlin.math.roundToLong

/** Ritmo dell'autoplay: moltiplica il tempo stimato per la battuta. */
enum class AutoSpeed(val label: String, val factor: Double) {
    CALMO("Calmo", 1.35),
    NORMALE("Normale", 1.0),
    VELOCE("Veloce", 0.75)
}

/**
 * Calcola quanto tempo serve per dire una battuta, così l'autoplay può passare alla successiva
 * da solo mentre tocca a te.
 *
 * Il tempo dipende dal testo: ogni parola, una pausa a fine frase e una più breve alle virgole,
 * un po' di tempo per ogni azione tra parentesi e un respiro iniziale.
 */
object Pacing {
    /** Circa 140 parole al minuto: un ritmo da prova, più calmo del parlato veloce. */
    const val MS_PER_WORD = 430.0
    const val SENTENCE_PAUSE_MS = 350.0
    const val COMMA_PAUSE_MS = 150.0
    const val ACTION_MS = 1000.0
    const val LEAD_IN_MS = 600.0
    const val MIN_MS = 1500L

    private val sentenceEnd = Regex("[.!?…]+")
    private val smallPause = Regex("[,;:]")
    private val whitespace = Regex("\\s+")

    fun estimateMillis(spokenText: String, actionCount: Int, speed: AutoSpeed): Long {
        val words = spokenText.split(whitespace).count { w -> w.any { it.isLetterOrDigit() } }
        // "..." conta come una sola pausa, non tre
        val sentences = sentenceEnd.findAll(spokenText).count()
        val commas = smallPause.findAll(spokenText).count()

        val base = LEAD_IN_MS +
            words * MS_PER_WORD +
            sentences * SENTENCE_PAUSE_MS +
            commas * COMMA_PAUSE_MS +
            actionCount * ACTION_MS

        return max(MIN_MS, (base * speed.factor).roundToLong())
    }

    fun estimateMillis(line: ScriptLine, speed: AutoSpeed): Long =
        estimateMillis(line.spokenText, line.actions.size, speed)
}
