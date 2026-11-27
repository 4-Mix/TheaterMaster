package it.tuoprogetto.copione.tts

/** Spezza un testo troppo lungo per il servizio, preferibilmente a fine frase. */
object TextSplitter {
    fun split(text: String, maxChars: Int): List<String> {
        val t = text.trim()
        if (t.length <= maxChars) return listOf(t)

        val sentences = Regex("[^.!?…]+[.!?…]*\\s*").findAll(t).map { it.value }.toList().ifEmpty { listOf(t) }
        val out = mutableListOf<String>()
        var cur = StringBuilder()
        fun flush() { if (cur.isNotBlank()) out += cur.toString().trim(); cur = StringBuilder() }

        for (s in sentences) {
            if (s.length > maxChars) {
                flush()
                // frase enorme: la si taglia agli spazi
                var rest = s.trim()
                while (rest.length > maxChars) {
                    var cut = rest.lastIndexOf(' ', maxChars)
                    if (cut <= 0) cut = maxChars
                    out += rest.substring(0, cut).trim()
                    rest = rest.substring(cut).trim()
                }
                if (rest.isNotEmpty()) cur.append(rest).append(' ')
            } else if (cur.length + s.length > maxChars) {
                flush()
                cur.append(s)
            } else {
                cur.append(s)
            }
        }
        flush()
        return out
    }
}
