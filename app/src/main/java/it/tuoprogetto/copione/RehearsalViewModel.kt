package it.tuoprogetto.copione

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Gender { DONNA, UOMO }

/** Impostazioni di voce di un personaggio. voiceName == null significa "automatica". */
data class CharacterVoice(val gender: Gender, val voiceName: String? = null)

data class UiState(
    val loading: Boolean = false,
    val error: String? = null,

    // ---- copioni salvati
    val library: List<SavedScript> = emptyList(),
    val currentScriptId: String? = null,
    val scriptTitle: String = "",
    /** L'ultimo personaggio con cui hai provato il copione aperto (per riprendere con un tocco). */
    val lastCharacter: String? = null,

    // ---- copione aperto
    val script: Script? = null,
    val myCharacter: String? = null,
    val currentIndex: Int = 0,
    val playing: Boolean = false,
    val waitingForMe: Boolean = false,
    val hintShown: Boolean = false,
    val selectedScenes: Set<Int> = emptySet(),

    // ---- modalità di studio
    val studyMode: StudyMode = StudyMode.NASCONDI,
    val trainingLevel: TrainingLevel = TrainingLevel.MEDIO,
    /** Cambia a ogni nuova prova: così le parole nascoste dal Training non sono sempre le stesse. */
    val maskSeed: Long = 1L,

    // ---- autoplay
    val autoplay: Boolean = false,
    val autoSpeed: AutoSpeed = AutoSpeed.NORMALE,
    /** Quanto dura l'attesa automatica in corso (0 = si aspetta il tocco). Serve alla barra di avanzamento. */
    val autoWaitMillis: Long = 0L,

    // ---- voci
    val voices: Map<String, CharacterVoice> = emptyMap(),
    val voiceOptions: List<VoiceOption> = emptyList()
)

class RehearsalViewModel(app: Application) : AndroidViewModel(app) {

    private val voicePrefs = app.getSharedPreferences("voci", Context.MODE_PRIVATE)
    private val settings = app.getSharedPreferences("impostazioni", Context.MODE_PRIVATE)

    // I copioni stanno nella memoria privata dell'app: restano finché non li elimini
    // (o disinstalli l'app / cancelli i suoi dati).
    private val library = ScriptLibrary(File(app.filesDir, "copioni"))

    private val _state = MutableStateFlow(
        UiState(
            studyMode = enumSetting("modo", StudyMode.values(), StudyMode.NASCONDI),
            trainingLevel = enumSetting("difficolta", TrainingLevel.values(), TrainingLevel.MEDIO),
            autoplay = settings.getBoolean("autoplay", false),
            autoSpeed = enumSetting("ritmo", AutoSpeed.values(), AutoSpeed.NORMALE)
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val player = SpeechPlayer(app)
    private var job: Job? = null
    private var autoJob: Job? = null
    private var userDone: CompletableDeferred<Unit>? = null

    // Toni di voce: ogni personaggio ne ha uno leggermente diverso, così si distinguono.
    private val womenPitches = listOf(1.15f, 1.3f, 1.05f, 1.22f)
    private val menPitches = listOf(0.85f, 0.75f, 0.95f, 0.8f)

    // Nomi che finiscono per "A" ma sono maschili
    private val maleNamesEndingInA = setOf("LUCA", "ANDREA", "NICOLA", "GIANLUCA", "ELIA", "MATTIA")

    init {
        refreshLibrary()
        // Chiedo al telefono quali voci italiane ha installate
        viewModelScope.launch {
            if (player.isReady()) {
                val options = player.italianVoices()
                _state.update { it.copy(voiceOptions = options) }
            }
        }
    }

    private fun <E : Enum<E>> enumSetting(key: String, values: Array<E>, default: E): E {
        val saved = settings.getString(key, null)
        return values.firstOrNull { it.name == saved } ?: default
    }

    // ---------- Copioni salvati ----------

    private fun refreshLibrary() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { library.list() }
            _state.update { it.copy(library = list) }
        }
    }

    private class Loaded(val saved: SavedScript, val text: String)

    /** Aggiunge un copione (PDF o testo), lo salva nella memoria del telefono e lo apre. */
    fun importFile(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val context = getApplication<Application>()
                val title = PdfTextExtractor.displayName(context, uri)
                val mime = context.contentResolver.getType(uri)
                val text = if (mime != null && mime.startsWith("text/")) {
                    PdfTextExtractor.readPlainText(context, uri)
                } else {
                    PdfTextExtractor.extract(context, uri)
                }

                val script = ScriptParser.parse(text)
                if (script.characters.isEmpty()) {
                    _state.update {
                        it.copy(
                            loading = false,
                            error = "Non ho trovato battute nel formato NOME: testo. " +
                                "Il PDF potrebbe essere una scansione (immagine) o usare un formato diverso."
                        )
                    }
                    return@launch
                }

                val saved = withContext(Dispatchers.IO) { library.save(title, text, summaryOf(script)) }
                openLoaded(saved, script)
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "Impossibile leggere il file: ${e.message}") }
            }
        }
    }

    /** Apre un copione già salvato. */
    fun openSaved(id: String) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val text = library.readText(id)
                    val saved = if (text != null) library.markOpened(id, null) else null
                    if (text != null && saved != null) Loaded(saved, text) else null
                }
                if (loaded == null) {
                    _state.update { it.copy(loading = false, error = "Questo copione non è più nella memoria del telefono.") }
                    refreshLibrary()
                    return@launch
                }
                openLoaded(loaded.saved, ScriptParser.parse(loaded.text))
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "Impossibile aprire il copione: ${e.message}") }
            }
        }
    }

    fun deleteSaved(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { library.delete(id) }
            refreshLibrary()
        }
    }

    private suspend fun openLoaded(saved: SavedScript, script: Script) {
        val list = withContext(Dispatchers.IO) { library.list() }
        _state.update {
            it.copy(
                loading = false,
                error = null,
                library = list,
                currentScriptId = saved.id,
                scriptTitle = saved.title,
                lastCharacter = saved.lastCharacter?.takeIf { name -> name in script.characters },
                script = script,
                myCharacter = null,
                currentIndex = 0,
                playing = false,
                waitingForMe = false,
                hintShown = false,
                autoWaitMillis = 0L,
                selectedScenes = script.scenes.indices.toSet(),
                voices = loadVoices(script.characters)
            )
        }
    }

    private fun summaryOf(script: Script): String {
        val parts = mutableListOf(
            plural(script.characters.size, "personaggio", "personaggi"),
            plural(script.lines.size, "riga", "righe")
        )
        if (script.scenes.size > 1) parts += plural(script.scenes.size, "scena", "scene")
        return parts.joinToString(" · ")
    }

    private fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

    // ---------- Scelte dell'utente ----------

    fun selectCharacter(name: String) {
        stopEverything()
        _state.update {
            it.copy(
                myCharacter = name,
                currentIndex = firstActiveIndex(it),
                playing = false,
                waitingForMe = false,
                hintShown = false,
                maskSeed = System.nanoTime()
            )
        }
        val id = _state.value.currentScriptId
        if (id != null) {
            viewModelScope.launch(Dispatchers.IO) { library.markOpened(id, name) }
        }
    }

    fun changeCharacter() {
        stopEverything()
        _state.update {
            it.copy(
                myCharacter = null,
                currentIndex = firstActiveIndex(it),
                playing = false,
                waitingForMe = false,
                autoWaitMillis = 0L
            )
        }
    }

    fun closeScript() {
        stopEverything()
        _state.update {
            it.copy(
                script = null,
                currentScriptId = null,
                scriptTitle = "",
                lastCharacter = null,
                myCharacter = null,
                currentIndex = 0,
                playing = false,
                waitingForMe = false,
                hintShown = false,
                autoWaitMillis = 0L,
                selectedScenes = emptySet(),
                voices = emptyMap(),
                error = null
            )
        }
        refreshLibrary()
    }

    /** Tasto "indietro": dalla prova alla scelta del personaggio, da lì all'elenco dei copioni. */
    fun back() {
        val s = _state.value
        when {
            s.myCharacter != null -> changeCharacter()
            s.script != null -> closeScript()
        }
    }

    fun showHint() = _state.update { it.copy(hintShown = true) }

    fun jumpTo(index: Int) {
        stopEverything()
        _state.update {
            it.copy(currentIndex = index, playing = false, waitingForMe = false, hintShown = false, autoWaitMillis = 0L)
        }
    }

    // ---------- Modalità di studio e autoplay ----------

    fun setStudyMode(mode: StudyMode) {
        settings.edit().putString("modo", mode.name).apply()
        _state.update { it.copy(studyMode = mode, hintShown = false) }
    }

    fun setTrainingLevel(level: TrainingLevel) {
        settings.edit().putString("difficolta", level.name).apply()
        _state.update { it.copy(trainingLevel = level, maskSeed = System.nanoTime()) }
    }

    fun setAutoplay(on: Boolean) {
        settings.edit().putBoolean("autoplay", on).apply()
        _state.update { it.copy(autoplay = on) }
        if (!on) {
            stopAutoTimer()
        } else {
            // Se in questo momento sto aspettando la mia battuta, il conto alla rovescia parte subito
            val s = _state.value
            val line = s.script?.lines?.getOrNull(s.currentIndex)
            if (s.playing && s.waitingForMe && line != null) startAutoTimer(line)
        }
    }

    fun setAutoSpeed(speed: AutoSpeed) {
        settings.edit().putString("ritmo", speed.name).apply()
        _state.update { it.copy(autoSpeed = speed) }
        val s = _state.value
        val line = s.script?.lines?.getOrNull(s.currentIndex)
        if (s.autoplay && s.playing && s.waitingForMe && line != null) startAutoTimer(line)
    }

    /** Fa partire il conto alla rovescia: allo scadere si passa alla battuta successiva. */
    private fun startAutoTimer(line: ScriptLine) {
        val done = userDone ?: return
        val wait = Pacing.estimateMillis(line, _state.value.autoSpeed)
        autoJob?.cancel()
        _state.update { it.copy(autoWaitMillis = wait) }
        autoJob = viewModelScope.launch {
            delay(wait)
            done.complete(Unit)
        }
    }

    private fun stopAutoTimer() {
        autoJob?.cancel()
        autoJob = null
        _state.update { it.copy(autoWaitMillis = 0L) }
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
                hintShown = false,
                autoWaitMillis = 0L,
                maskSeed = System.nanoTime()
            )
        }
    }

    private fun firstActiveIndex(s: UiState): Int =
        s.script?.activeIndices(s.selectedScenes)?.firstOrNull() ?: 0

    // ---------- Voci ----------

    fun setGender(character: String, gender: Gender) =
        updateVoice(character) { it.copy(gender = gender, voiceName = null) }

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
        val voice = _state.value.voices[character]
        val nice = character.lowercase().replaceFirstChar { it.uppercase() }
        job = viewModelScope.launch {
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
            val saved = voicePrefs.getString("g_$name", null)
            val gender = Gender.values().firstOrNull { it.name == saved } ?: guessGender(name)
            CharacterVoice(gender, voicePrefs.getString("v_$name", null))
        }

    private fun saveVoice(name: String, voice: CharacterVoice) {
        val editor = voicePrefs.edit()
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

        job?.cancel()
        job = viewModelScope.launch {
            if (!player.isReady()) {
                _state.update { it.copy(error = NO_VOICE_MESSAGE) }
                return@launch
            }
            // Una prova dall'inizio ha parole nascoste nuove; riprendere da una pausa no.
            val startFromTop = _state.value.currentIndex <= active.first()
            _state.update {
                it.copy(
                    playing = true,
                    error = null,
                    maskSeed = if (startFromTop) System.nanoTime() else it.maskSeed
                )
            }

            // Riparto dalla prima riga attiva che sta alla posizione corrente o dopo
            var pos = active.indexOfFirst { it >= _state.value.currentIndex }
            if (pos < 0) pos = 0

            while (pos < active.size) {
                val i = active[pos]
                val line = script.lines[i]
                val who: String? = line.character
                _state.update { it.copy(currentIndex = i, waitingForMe = false, hintShown = false, autoWaitMillis = 0L) }

                if (who == null) {
                    // Didascalia senza personaggio: piccola pausa, non la leggiamo
                    delay(700)
                } else if (who == mine) {
                    // Tocca a me: aspetto il tocco su "Fatto, avanti" oppure, con l'autoplay,
                    // che passi il tempo stimato dal testo della mia battuta.
                    val d = CompletableDeferred<Unit>()
                    userDone = d
                    _state.update { it.copy(waitingForMe = true) }
                    if (_state.value.autoplay) startAutoTimer(line)
                    d.await()
                    stopAutoTimer()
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
                it.copy(playing = false, waitingForMe = false, autoWaitMillis = 0L, currentIndex = active.first())
            }
        }
    }

    /** "Ho detto la mia battuta": si passa alla successiva. */
    fun userFinished() {
        userDone?.complete(Unit)
    }

    fun pause() {
        stopEverything()
        _state.update { it.copy(playing = false, waitingForMe = false, autoWaitMillis = 0L) }
    }

    private fun stopEverything() {
        job?.cancel()
        job = null
        autoJob?.cancel()
        autoJob = null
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
