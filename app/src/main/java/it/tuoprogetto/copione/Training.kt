package it.tuoprogetto.copione

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/** Come vengono mostrate le tue battute durante la prova. */
enum class StudyMode(val label: String, val description: String) {
    MOSTRA("Mostra", "Le tue battute sono sempre visibili."),
    NASCONDI("Nascondi", "Le tue battute sono coperte finché non tocca a te."),
    TRAINING("Training", "Di ogni tua battuta restano nascoste solo alcune parole: devi ricordarle.")
}

/** Quante parole nascondere nel Training, e se lasciare l'iniziale come aiuto. */
enum class TrainingLevel(val label: String, val fraction: Double, val showInitial: Boolean, val description: String) {
    FACILE("Facile", 0.25, true, "Un quarto delle parole nascosto, con l'iniziale."),
    MEDIO("Medio", 0.5, true, "Metà delle parole nascosta, con l'iniziale."),
    DIFFICILE("Difficile", 0.75, false, "Tre quarti delle parole nascosto, senza iniziale.")
}

/**
 * Sceglie quali parole di una battuta nascondere.
 * La scelta dipende da un "seme": con lo stesso seme i buchi restano nello stesso posto
 * (utile perché lo schermo viene ridisegnato spesso), con un seme diverso cambiano a ogni prova.
 */
object Training {
    /** Le parole molto corte (il, di, è...) non si nascondono: non sono quelle difficili da ricordare. */
    const val MIN_LETTERS = 3

    private val whitespace = Regex("\\s+")

    /** Divide un testo in parole. Lo usano sia la scelta dei buchi sia il disegno della riga, così gli indici coincidono. */
    fun words(text: String): List<String> =
        text.trim().split(whitespace).filter { it.isNotEmpty() }

    /** Le parole da pronunciare, nell'ordine; le azioni tra parentesi sono escluse. */
    fun speechWords(segments: List<Segment>): List<String> =
        segments.filterIsInstance<Segment.Speech>().flatMap { words(it.text) }

    private fun letters(word: String) = word.count { it.isLetterOrDigit() }

    /** Seme per una riga: cambia da riga a riga, così non si nascondono sempre le stesse posizioni. */
    fun lineSeed(seed: Long, lineIndex: Int): Long = seed * 1_000_003L + lineIndex

    /** Indici (nella lista `words`) delle parole da nascondere. Almeno una, se ce n'è una adatta. */
    fun maskedIndices(words: List<String>, level: TrainingLevel, seed: Long): Set<Int> {
        val eligible = words.indices.filter { letters(words[it]) >= MIN_LETTERS }
        if (eligible.isEmpty()) return emptySet()
        val count = max(1, (eligible.size * level.fraction).roundToInt()).coerceAtMost(eligible.size)
        return eligible.shuffled(Random(seed)).take(count).toSet()
    }

    /** "problema:" diventa "p_______:" (con l'iniziale) o "________:" (senza). La punteggiatura resta. */
    fun maskWord(word: String, showInitial: Boolean): String {
        var initialPending = showInitial
        val out = StringBuilder()
        for (c in word) {
            if (c.isLetterOrDigit()) {
                if (initialPending) {
                    out.append(c)
                    initialPending = false
                } else {
                    out.append('_')
                }
            } else {
                out.append(c)
            }
        }
        return out.toString()
    }
}
