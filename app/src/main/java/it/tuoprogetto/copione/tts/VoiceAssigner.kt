package it.tuoprogetto.copione.tts

/**
 * Assegna una voce diversa a ogni personaggio, rispettando il genere (donna/uomo) quando il servizio lo dice.
 * Le scelte fatte a mano dall'utente restano com'erano; le altre voci si distribuiscono in modo che
 * due personaggi non abbiano la stessa voce finché ce ne sono altre libere.
 */
object VoiceAssigner {

    fun assign(
        characters: List<String>,
        genders: Map<String, VoiceGender>,
        pool: List<CloudVoice>,
        chosen: Map<String, String>
    ): Map<String, String> {
        if (pool.isEmpty()) return chosen.filterKeys { it in characters }

        val result = LinkedHashMap<String, String>()
        val used = HashMap<String, Int>()      // quante volte ogni voce è già in uso
        characters.forEach { c ->
            val id = chosen[c]
            if (id != null) { result[c] = id; used[id] = (used[id] ?: 0) + 1 }
        }

        for (c in characters) {
            if (c in result) continue
            val wanted = genders[c] ?: VoiceGender.UNKNOWN
            val sameGender = pool.filter { it.gender == wanted }
            val candidates = when {
                wanted != VoiceGender.UNKNOWN && sameGender.isNotEmpty() -> sameGender
                else -> pool
            }
            // la voce meno usata; a parità, la prima dell'elenco
            val pick = candidates.minByOrNull { used[it.id] ?: 0 } ?: continue
            result[c] = pick.id
            used[pick.id] = (used[pick.id] ?: 0) + 1
        }
        return result
    }
}
