package it.tuoprogetto.copione

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Gender { DONNA, UOMO }

/** Impostazioni di voce di un personaggio. voiceName == null significa "automatica". */
data class CharacterVoice(val gender: Gender, val voiceName: String? = null)

data class UiState(
    val loading: Boolean = false,
    val error: String? = null,
    val script: Script? = null,
    val myCharacter: String? = null,
    val currentIndex: Int = 0,
    val playing: Boolean = false,
    val waitingForMe: Boolean = false,
    val hideMine: Boolean = true,
    val hintShown: Boolean = false,
    /** Indici delle scene scelte per la prova. */
    val selectedScenes: Set<Int> = emptySet(),
    /** Impostazioni di voce per ogni personaggio. */
    val voices: Map<String, CharacterVoice> = emptyMap(),
    /** Voci italiane installate sul telefono. */
    val voiceOptions: List<VoiceOption> = emptyList()
)

class RehearsalViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val player = SpeechPlayer(app)
    private val prefs = app.getSharedPreferences("voci", Context.MODE_PRIVATE)
    private var job: Job? = null
    private var previewJob: Job? = null
    private var userDone: CompletableDeferred<Unit>? = null

    // Toni di voce: ogni personaggio ne ha uno leggermente diverso, così si distinguono.
    private val womenPitches = listOf(1.15f, 1.3f, 1.05f, 1.22f)
    private val menPitches = listOf(0.85f, 0.75f, 0.95f, 0.8f)

    // Nomi che finiscono per "A" ma sono maschili
    private val maleNamesEndingInA = setOf("LUCA", "ANDREA", "NICOLA", "GIANLUCA", "ELIA", "MATTIA")

    init {
        // Chiedo al telefono quali voci italiane ha installate
        viewModelScope.launch {
            if (player.isReady()) {
                val options = player.italianVoices()
                _state.update { it.copy(voiceOptions = options) }
            }
        }
    }

    // ---------- Caricamento PDF ----------

    fun loadPdf(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val text = PdfTextExtractor.extract(getApplication(), uri)
                val script = ScriptParser.parse(text)
                if (script.characters.isEmpty()) {
                    _state.update {
                        it.copy(
                            loading = false,
                            error = "Non ho trovato battute nel formato PERSONAGGIO: testo. " +
                                "Il PDF potrebbe essere una scansione (immagine) o usare un formato diverso."
                        )
                    }
                } else {
                    val allScenes = script.scenes.indices.toSet()
                    val voices = loadVoices(script.characters)
                    _state.update {
                        UiState(
                            script = script,
                            selectedScenes = allScenes,
                            voices = voices,
                            voiceOptions = it.voiceOptions
                        )
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "Impossibile leggere il PDF: ${e.message}") }
            }
        }
    }

    // ---------- Scelte dell'utente ----------

    fun selectCharacter(name: String) {
        _state.update { it.copy(myCharacter = name, currentIndex = firstActiveIndex(it)) }
    }

    fun changeCharacter() {
        stopEverything()
        _state.update {
            it.copy(
                myCharacter = null,
                currentIndex = firstActiveIndex(it),
                playing = false,
                waitingForMe = false
            )
        }
    }

    fun closeScript() {
        stopEverything()
        _state.update { UiState(voiceOptions = it.voiceOptions) }
    }

    fun setHideMine(value: Boolean) = _state.update { it.copy(hideMine = value) }

    fun showHint() = _state.update { it.copy(hintShown = true) }

    fun jumpTo(index: Int) {
        stopEverything()
        _state.update { it.copy(currentIndex = index, playing = false, waitingForMe = false, hintShown = false) }
    }

    // ---------- Scene ----------

    /** Sceglie quali scene provare. Deve essercene almeno una. */
    fun setScenes(selected: Set<Int>) {
        if (selected.isEmpty()) return
        stopEverything()
        _state.update {
            val script = it.script
            val first = script?.activeIndices(selected)?.firstOrNull() ?: 0
            it.copy(
                selectedScenes = selected,
                currentIndex = first,
                playing = false,
                waitingForMe = false,
                hintShown = false
            )
        }
    }

    private fun firstActiveIndex(s: UiState): Int =
        s.script?.activeIndices(s.selectedScenes)?.firstOrNull() ?: 0

    // ---------- Voci ----------

    fun setGender(character: String, gender: Gender) =
        updateVoice(character) { it.copy(gender = gender) }

    fun setVoice(character: String, voiceName: String?) =
        updateVoice(character) { it.copy(voiceName = voiceName) }

    private fun updateVoice(character: String, change: (CharacterVoice) -> CharacterVoice) {
        val current = _state.value.voices[character] ?: CharacterVoice(guessGender(character))
        val updated = change(current)
        saveVoice(character, updated)
        _state.update { it.copy(voices = it.voices + (character to updated)) }
    }

    /** Fa sentire la voce di un personaggio. */
    fun preview(character: String) {
        pause()
        previewJob?.cancel()
        val voice = _state.value.voices[character]
        val nice = character.lowercase().replaceFirstChar { it.uppercase() }
        previewJob = viewModelScope.launch {
            if (!player.isReady()) {
                _state.update { it.copy(error = NO_VOICE_MESSAGE) }
                return@launch
            }
            player.speak(
                "Ciao, sono $nice. Questa è la mia voce.",
                pitch = pitchFor(character),
                voiceName = voice?.voiceName
            )
        }
    }

    private fun pitchFor(character: String): Float {
        val s = _state.value
        val idx = (s.script?.characters?.indexOf(character) ?: 0).coerceAtLeast(0)
        return when (s.voices[character]?.gender ?: guessGender(character)) {
            Gender.DONNA -> womenPitches[idx % womenPitches.size]
            Gender.UOMO -> menPitches[idx % menPitches.size]
        }
    }

    /** Un'ipotesi iniziale: i nomi italiani che finiscono per "A" sono di solito femminili. */
    private fun guessGender(name: String): Gender {
        val first = name.trim().substringBefore(' ')
        return if (first.endsWith("A") && first !in maleNamesEndingInA) Gender.DONNA else Gender.UOMO
    }

    private fun loadVoices(characters: List<String>): Map<String, CharacterVoice> =
        characters.associateWith { name ->
            val saved = prefs.getString("g_$name", null)
            val gender = Gender.values().firstOrNull { it.name == saved } ?: guessGender(name)
            CharacterVoice(gender, prefs.getString("v_$name", null))
        }

    private fun saveVoice(name: String, voice: CharacterVoice) {
        val editor = prefs.edit()
        editor.putString("g_$name", voice.gender.name)
        if (voice.voiceName == null) {
            editor.remove("v_$name")
        } else {
            editor.putString("v_$name", voice.voiceName)
        }
        editor.apply()
    }

    // ---------- Prova a battute ----------

    fun start() {
        val current = _state.value
        val script = current.script ?: return
        val mine = current.myCharacter ?: return
        val active = script.activeIndices(current.selectedScenes)
        if (active.isEmpty()) return

        previewJob?.cancel()
        job?.cancel()
        job = viewModelScope.launch {
            if (!player.isReady()) {
                _state.update { it.copy(error = NO_VOICE_MESSAGE) }
                return@launch
            }
            _state.update { it.copy(playing = true, error = null) }

            // Riparto dalla prima riga attiva che sta alla posizione corrente o dopo
            var pos = active.indexOfFirst { it >= _state.value.currentIndex }
            if (pos < 0) pos = 0

            while (pos < active.size) {
                val i = active[pos]
                val line = script.lines[i]
                val who: String? = line.character
                _state.update { it.copy(currentIndex = i, waitingForMe = false, hintShown = false) }

                if (who == null) {
                    // Didascalia senza personaggio: piccola pausa, non la leggiamo
                    delay(700)
                } else if (who == mine) {
                    // Tocca a me: aspetto che io dica "fatto"
                    val d = CompletableDeferred<Unit>()
                    userDone = d
                    _state.update { it.copy(waitingForMe = true) }
                    d.await()
                } else if (line.spokenText.isNotBlank()) {
                    // Battuta di un altro: la legge la voce scelta per quel personaggio
                    val voice = _state.value.voices[who]
                    player.speak(
                        line.spokenText,
                        pitch = pitchFor(who),
                        voiceName = voice?.voiceName
                    )
                }
                pos++
            }
            _state.update {
                it.copy(playing = false, waitingForMe = false, currentIndex = active.first())
            }
        }
    }

    /** "Ho detto la mia battuta": si passa alla successiva. */
    fun userFinished() {
        userDone?.complete(Unit)
    }

    fun pause() {
        stopEverything()
        _state.update { it.copy(playing = false, waitingForMe = false) }
    }

    private fun stopEverything() {
        job?.cancel()
        job = null
        previewJob?.cancel()
        previewJob = null
        userDone = null
        player.stop()
    }

    override fun onCleared() {
        stopEverything()
        player.shutdown()
    }

    private companion object {
        const val NO_VOICE_MESSAGE = "Voce italiana non disponibile. Installala da Impostazioni > " +
            "Gestione generale > Sintesi vocale."
    }
}
