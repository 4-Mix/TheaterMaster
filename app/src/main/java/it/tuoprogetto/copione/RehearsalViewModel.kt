package it.tuoprogetto.copione

import android.app.Application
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

data class UiState(
    val loading: Boolean = false,
    val error: String? = null,
    val script: Script? = null,
    val myCharacter: String? = null,
    val currentIndex: Int = 0,
    val playing: Boolean = false,
    val waitingForMe: Boolean = false,
    val hideMine: Boolean = true,
    val hintShown: Boolean = false
)

class RehearsalViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val player = SpeechPlayer(app)
    private var job: Job? = null
    private var userDone: CompletableDeferred<Unit>? = null

    // Un tono di voce diverso per ogni personaggio, così si distinguono.
    private val pitches = listOf(1.0f, 0.75f, 1.25f, 0.9f, 1.15f, 0.85f, 1.35f)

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
                    _state.value = UiState(script = script)
                }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "Impossibile leggere il PDF: ${e.message}") }
            }
        }
    }

    // ---------- Scelte dell'utente ----------

    fun selectCharacter(name: String) {
        _state.update { it.copy(myCharacter = name, currentIndex = 0) }
    }

    fun changeCharacter() {
        stopEverything()
        _state.update { it.copy(myCharacter = null, currentIndex = 0, playing = false, waitingForMe = false) }
    }

    fun closeScript() {
        stopEverything()
        _state.value = UiState()
    }

    fun setHideMine(value: Boolean) = _state.update { it.copy(hideMine = value) }

    fun showHint() = _state.update { it.copy(hintShown = true) }

    fun jumpTo(index: Int) {
        stopEverything()
        _state.update { it.copy(currentIndex = index, playing = false, waitingForMe = false, hintShown = false) }
    }

    // ---------- Prova a battute ----------

    fun start() {
        val current = _state.value
        val script = current.script ?: return
        val mine = current.myCharacter ?: return

        job?.cancel()
        job = viewModelScope.launch {
            if (!player.isReady()) {
                _state.update {
                    it.copy(
                        error = "Voce italiana non disponibile. Installala da Impostazioni > " +
                            "Gestione generale > Sintesi vocale."
                    )
                }
                return@launch
            }
            _state.update { it.copy(playing = true, error = null) }

            var i = _state.value.currentIndex
            if (i >= script.lines.size) i = 0

            while (i < script.lines.size) {
                val line = script.lines[i]
                _state.update { it.copy(currentIndex = i, waitingForMe = false, hintShown = false) }

                when {
                    // Didascalia senza personaggio: piccola pausa, non la leggiamo
                    line.character == null -> delay(700)

                    // Tocca a me: aspetto che io dica "fatto"
                    line.character == mine -> {
                        val d = CompletableDeferred<Unit>()
                        userDone = d
                        _state.update { it.copy(waitingForMe = true) }
                        d.await()
                    }

                    // Battuta di un altro: la legge la voce
                    line.spokenText.isNotBlank() -> {
                        val idx = script.characters.indexOf(line.character)
                        player.speak(line.spokenText, pitch = pitches[idx % pitches.size])
                    }
                }
                i++
            }
            _state.update { it.copy(playing = false, waitingForMe = false, currentIndex = 0) }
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
        userDone = null
        player.stop()
    }

    override fun onCleared() {
        stopEverything()
        player.shutdown()
    }
}
