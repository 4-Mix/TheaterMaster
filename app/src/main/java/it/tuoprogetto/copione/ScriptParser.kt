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

data class Script(val lines: List<ScriptLine>) {
    val characters: List<String>
        get() = lines.mapNotNull { it.character }.distinct()
}

object ScriptParser {

    // NOME: testo   (il nome non può contenere parentesi né due punti)
    private val lineStart = Regex("""^\s*([^:()\n]{1,40}?)\s*:\s*(.*)$""")
    private val parenthesis = Regex("""\(([^)]*)\)""")

    fun parse(raw: String): Script {
        // Ogni elemento: Pair(personaggio o null, testo grezzo accumulato)
        val blocks = mutableListOf<Pair<String?, StringBuilder>>()

        for (rawLine in raw.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val match = lineStart.matchEntire(line)
            when {
                match != null -> {
                    val name = normalizeName(match.groupValues[1])
                    blocks += name to StringBuilder(match.groupValues[2])
                }
                // Riga senza "NOME:" che inizia con "(" => didascalia a sé
                line.startsWith("(") && (blocks.isEmpty() || blocks.last().first != null && !blocks.last().second.isOpenParenthesis()) -> {
                    blocks += null to StringBuilder(line)
                }
                // Altrimenti è la continuazione della battuta precedente
                blocks.isNotEmpty() -> blocks.last().second.append(' ').append(line)
                else -> blocks += null to StringBuilder(line)
            }
        }

        val lines = blocks.mapIndexed { i, (character, text) ->
            ScriptLine(index = i, character = character, segments = splitSegments(text.toString()))
        }
        return Script(lines)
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
