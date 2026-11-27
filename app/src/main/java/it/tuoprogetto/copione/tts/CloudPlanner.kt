package it.tuoprogetto.copione.tts

/** Una frase da generare con una certa voce. */
data class CloudItem(val text: String, val voiceId: String)

data class CloudPlan(
    /** Le frasi ancora da generare (senza doppioni). */
    val toGenerate: List<CloudItem>,
    /** Quante sono già pronte in cache. */
    val alreadyCached: Int
) {
    val characters: Int get() = toGenerate.sumOf { it.text.trim().length }
}

/**
 * Decide quali frasi servono, per due scopi: preparare in anticipo tutto il copione (con il conto dei
 * caratteri, che è ciò che si paga) e caricare in anticipo le prossime battute durante la prova.
 */
object CloudPlanner {

    /** Una riga del copione, ridotta all'essenziale. */
    data class Line(val character: String?, val spokenText: String)

    fun plan(
        lines: List<Line>,
        mine: String?,
        voiceFor: (String) -> String?,
        isCached: (String, String) -> Boolean
    ): CloudPlan {
        val seen = HashSet<CloudItem>()
        val todo = ArrayList<CloudItem>()
        var cached = 0
        for (l in lines) {
            val who = l.character ?: continue
            if (who == mine || l.spokenText.isBlank()) continue
            val voice = voiceFor(who) ?: continue
            val item = CloudItem(l.spokenText.trim(), voice)
            if (!seen.add(item)) continue
            if (isCached(item.text, item.voiceId)) cached++ else todo += item
        }
        return CloudPlan(todo, cached)
    }

    /** Le prossime `count` battute di altri personaggi dopo la posizione `fromPos` della lista di righe attive. */
    fun upcoming(
        lines: List<Line>,
        fromPos: Int,
        mine: String?,
        count: Int,
        voiceFor: (String) -> String?
    ): List<CloudItem> {
        val out = ArrayList<CloudItem>()
        var i = fromPos
        while (i < lines.size && out.size < count) {
            val l = lines[i++]
            val who = l.character ?: continue
            if (who == mine || l.spokenText.isBlank()) continue
            val voice = voiceFor(who) ?: continue
            val item = CloudItem(l.spokenText.trim(), voice)
            if (item !in out) out += item
        }
        return out
    }
}
