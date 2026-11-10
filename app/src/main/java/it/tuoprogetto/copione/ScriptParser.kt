package it.tuoprogetto.copione

/**
 * Un pezzo di una battuta: o parlato, o azione (testo tra parentesi).
 */
sealed class Segment {
    data class Speech(val text: String) : Segment()
    data class Action(val text: String) : Segment()
}

/**
 * Una battuta di un personaggio.
 * Se character == null, è una didascalia fuori battuta, es. "(Entra Marco)".
 */
data class ScriptLine(
    val index: Int,
    val character: String?,
    val segments: List<Segment>
) {
    /** Solo il testo da pronunciare, senza le azioni. */
    val spokenText: String
        get() = segments.filterIsInstance<Segment.Speech>()
            .joinToString(" ") { it.text.trim() }
            .replace(Regex("\\s+"), " ")
            .trim()

    val actions: List<String>
        get() = segments.filterIsInstance<Segment.Action>().map { it.text.trim() }
}

/**
 * Una scena: le righe da startLine (incluso) a endLine (escluso) della lista `lines`.
 */
data class Scene(val title: String, val startLine: Int, val endLine: Int) {
    val size: Int
        get() = endLine - startLine
}

data class Script(
    val lines: List<ScriptLine>,
    val scenes: List<Scene> = listOf(Scene("Tutto il copione", 0, lines.size))
) {
    val characters: List<String>
        get() = lines.mapNotNull { it.character }.distinct()

    /** Indici (nella lista `lines`) delle righe che fanno parte delle scene scelte, in ordine. */
    fun activeIndices(selectedScenes: Set<Int>): List<Int> =
        scenes.withIndex()
            .filter { it.index in selectedScenes }
            .flatMap { (it.value.startLine until it.value.endLine).toList() }
}

object ScriptParser {

    // NOME: testo   (il nome non può contenere parentesi, due punti o #; deve essere in MAIUSCOLO)
    private val lineStart = Regex("""^\s*([^:()#\n]{1,40}?)\s*:\s*(.*)$""")
    private val parenthesis = Regex("""\(([^)]*)\)""")

    // Scena segnata con i cancelletti: "#SCENA 1 - INTRO#"
    // Il testo eventualmente scritto dopo il secondo # viene trattato come una riga normale.
    private val hashHeading = Regex("""^#\s*([^#]+?)\s*#(.*)$""")

    // Numeri ammessi dopo ATTO / SCENA: 1, 2 ... oppure I, II, III ... oppure primo, seconda ...
    private const val NUM =
        """(?:\d+|[IVXLC]+|(?i:primo|secondo|terzo|quarto|quinto|unico|prima|seconda|terza|quarta|quinta|sesta|settima|ottava|nona|decima|unica))"""

    // Altre forme senza cancelletti: "SCENA 2", "Scena II: La cucina", "ATTO I - SCENA 1", "[Atto primo]"
    private val sceneHeading = Regex(
        """^[\s\[(\-–—=*#_]*(?:(?i:atto|act)\s+$NUM\b(?:[\s,.:;\-–—]*(?i:scena|scene|quadro)\s+$NUM\b)?|(?i:scena|scene|quadro)\s+$NUM\b)"""
    )

    fun parse(raw: String): Script {
        // Ogni elemento: Pair(personaggio o null, testo grezzo accumulato)
        val blocks = mutableListOf<Pair<String?, StringBuilder>>()
        // Ogni elemento: Pair(titolo della scena, indice della prima riga della scena)
        val headings = mutableListOf<Pair<String, Int>>()

        for (rawLine in raw.lines()) {
            var line = rawLine.trim()
            if (line.isEmpty()) continue

            // Prima di tutto controllo se è l'intestazione di una scena
            val hash = hashHeading.matchEntire(line)
            if (hash != null) {
                addHeading(headings, cleanTitle(hash.groupValues[1]), blocks.size, merge = false)
                line = hash.groupValues[2].trim()
                if (line.isEmpty()) continue
            } else {
                val title = headingTitle(line)
                if (title != null) {
                    addHeading(headings, title, blocks.size, merge = true)
                    continue
                }
            }

            val match = lineStart.matchEntire(line)?.takeIf { isCharacterName(it.groupValues[1]) }

            // Una battuta non può continuare attraverso l'inizio di una nuova scena
            val canContinue = blocks.isNotEmpty() &&
                (headings.isEmpty() || headings.last().second < blocks.size)

            when {
                match != null -> {
                    val name = normalizeName(match.groupValues[1])
                    blocks += name to StringBuilder(match.groupValues[2])
                }
                // Riga senza "NOME:" che inizia con "(" => didascalia a sé
                line.startsWith("(") &&
                    (!canContinue || (blocks.last().first != null && !blocks.last().second.isOpenParenthesis())) -> {
                    blocks += null to StringBuilder(line)
                }
                // Altrimenti è la continuazione della battuta precedente (le righe vanno a capo nel PDF)
                canContinue -> blocks.last().second.append(' ').append(line)
                else -> blocks += null to StringBuilder(line)
            }
        }

        val lines = blocks.mapIndexed { i, (character, text) ->
            ScriptLine(index = i, character = character, segments = splitSegments(text.toString()))
        }
        return Script(lines, buildScenes(headings, lines))
    }

    /** Un nome di personaggio è scritto tutto in MAIUSCOLO e contiene almeno una lettera. */
    private fun isCharacterName(name: String): Boolean =
        name.any { it.isLetter() } && name == name.uppercase()

    private fun addHeading(
        headings: MutableList<Pair<String, Int>>,
        title: String,
        position: Int,
        merge: Boolean
    ) {
        val last = headings.lastOrNull()
        if (merge && last != null && last.second == position) {
            // Due intestazioni di fila ("ATTO I" e poi "SCENA 1"): le unisco
            headings[headings.lastIndex] = "${last.first} – $title" to position
        } else {
            headings += title to position
        }
    }

    private fun cleanTitle(s: String) = s.trim(' ', '-', '–', '—', ':', '.')

    /** Se la riga è l'intestazione di una scena (senza #) ritorna il titolo, altrimenti null. */
    private fun headingTitle(line: String): String? {
        if (line.length > 80 || !sceneHeading.containsMatchIn(line)) return null
        return line.trim(' ', '[', ']', '-', '–', '—', '=', '*', '#', '_')
    }

    /** Trasforma le intestazioni trovate in una lista di scene. */
    private fun buildScenes(headings: List<Pair<String, Int>>, lines: List<ScriptLine>): List<Scene> {
        val total = lines.size
        if (headings.isEmpty()) return listOf(Scene("Tutto il copione", 0, total))

        val scenes = mutableListOf<Scene>()

        // Quello che sta prima della prima intestazione diventa la scena "Inizio",
        // ma solo se contiene davvero delle battute (non il frontespizio).
        val firstStart = headings.first().second
        if (firstStart > 0 && lines.subList(0, firstStart).any { it.character != null }) {
            scenes += Scene("Inizio", 0, firstStart)
        }

        headings.forEachIndexed { i, (title, start) ->
            val end = if (i + 1 < headings.size) headings[i + 1].second else total
            if (end > start) scenes += Scene(title, start, end)
        }

        return if (scenes.isEmpty()) listOf(Scene("Tutto il copione", 0, total)) else scenes
    }

    /** True se nel testo c'è una parentesi aperta non ancora chiusa. */
    private fun StringBuilder.isOpenParenthesis(): Boolean =
        count { it == '(' } > count { it == ')' }

    private fun normalizeName(name: String) = name.trim().uppercase()

    /** Divide "Ciao (sorride) come stai?" in [Speech, Action, Speech]. */
    internal fun splitSegments(text: String): List<Segment> {
        val result = mutableListOf<Segment>()
        var cursor = 0
        for (m in parenthesis.findAll(text)) {
            val before = text.substring(cursor, m.range.first).trim()
            if (before.isNotEmpty()) result += Segment.Speech(before)
            val action = m.groupValues[1].trim()
            if (action.isNotEmpty()) result += Segment.Action(action)
            cursor = m.range.last + 1
        }
        val tail = text.substring(cursor).trim()
        if (tail.isNotEmpty()) result += Segment.Speech(tail)
        return result
    }
}
