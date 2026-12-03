package it.tuoprogetto.copione

import android.app.Application
import android.content.Context
import android.net.Uri
import it.tuoprogetto.copione.tts.AudioCache
import it.tuoprogetto.copione.tts.AudioSink
import it.tuoprogetto.copione.tts.CloudPlan
import it.tuoprogetto.copione.tts.CloudPlanner
import it.tuoprogetto.copione.tts.CloudSynthesizer
import it.tuoprogetto.copione.tts.ConfigException
import it.tuoprogetto.copione.tts.LineSpeaker
import it.tuoprogetto.copione.tts.MediaAudioSink
import it.tuoprogetto.copione.tts.PhoneVoice
import it.tuoprogetto.copione.tts.ProviderId
import it.tuoprogetto.copione.tts.TtsConfig
import it.tuoprogetto.copione.tts.TtsConfigParser
import it.tuoprogetto.copione.tts.TtsConfigStore
import it.tuoprogetto.copione.tts.TtsException
import it.tuoprogetto.copione.tts.TtsProvider
import it.tuoprogetto.copione.tts.TtsProviders
import it.tuoprogetto.copione.tts.TtsDefaults
import it.tuoprogetto.copione.tts.VoiceAssigner
import it.tuoprogetto.copione.tts.VoiceCatalog
import it.tuoprogetto.copione.tts.VoiceGender
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Gender { DONNA, UOMO }

/**
 * Impostazioni di voce di un personaggio. voiceName == null significa "automatica".
 * cloudVoiceId è la voce scelta a mano per il servizio cloud in uso (null = assegnata in automatico).
 */
data class CharacterVoice(val gender: Gender, val voiceName: String? = null, val cloudVoiceId: String? = null)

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
    val microphoneMode: Boolean = false,
    val recognition: RecognitionState = RecognitionState(),
    val lineVerificationEnabled: Boolean = true,
    val lineVerification: LineVerificationState = LineVerificationState(),
    val automaticHintsEnabled: Boolean = true,
    val hintTimings: HintTimings = HintTimings(),
    val progressiveHint: ProgressiveHintState = ProgressiveHintState(),

    // ---- voci
    val voices: Map<String, CharacterVoice> = emptyMap(),
    val voiceOptions: List<VoiceOption> = emptyList(),

    // ---- voci cloud (Azure / ElevenLabs)
    val cloud: CloudState = CloudState()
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
            autoSpeed = enumSetting("ritmo", AutoSpeed.values(), AutoSpeed.NORMALE),
            lineVerificationEnabled = settings.getBoolean(KEY_LINE_VERIFICATION, true),
            automaticHintsEnabled = settings.getBoolean("suggerimentiAutomatici", true),
            hintTimings = loadHintTimings()
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val player = SpeechPlayer(app)
    private val speechRecognition = SpeechRecognitionManager(app)
    private val progressiveHints = ProgressiveHintManager(viewModelScope)

    // Voci cloud. La configurazione (con le chiavi) e l'audio generato stanno in una cartella che
    // Android non include nei backup su Google.
    private val ttsDir = File(app.noBackupFilesDir, "tts")
    private val configStore = TtsConfigStore(ttsDir)
    private val voiceCatalog = VoiceCatalog(ttsDir)
    private val http = TtsDefaults.transport
    private var ttsConfig: TtsConfig? = null
    private var audioCache: AudioCache? = null
    private var prefetchJob: Job? = null
    private var prepJob: Job? = null
    private var voicesJob: Job? = null

    private val phoneVoice = object : PhoneVoice {
        override suspend fun speak(text: String, pitch: Float, voiceName: String?) {
            player.speak(text, pitch = pitch, voiceName = voiceName)
        }

        override fun stop() = player.stop()
    }
    private val audioSink: AudioSink = MediaAudioSink()
    private val speaker = LineSpeaker(phoneVoice, audioSink)

    private var job: Job? = null
    private var autoJob: Job? = null
    private var userDone: CompletableDeferred<Unit>? = null
    private var lineVerificationSession: LineVerificationSession? = null
    private var activeTurnId = 0L
    private var recognitionAttemptId = 0L
    private var recognitionRetryJob: Job? = null
    private var automaticRecognitionRetries = 0
    private var lowScoreAutoContinues = 0

    // Toni di voce: ogni personaggio ne ha uno leggermente diverso, così si distinguono.
    private val womenPitches = listOf(1.15f, 1.3f, 1.05f, 1.22f)
    private val menPitches = listOf(0.85f, 0.75f, 0.95f, 0.8f)

    // Nomi che finiscono per "A" ma sono maschili
    private val maleNamesEndingInA = setOf("LUCA", "ANDREA", "NICOLA", "GIANLUCA", "ELIA", "MATTIA")

    init {
        viewModelScope.launch {
            speechRecognition.state.collect { recognition ->
                _state.update { it.copy(recognition = recognition) }
            }
        }
        viewModelScope.launch {
            progressiveHints.state.collect { hint ->
                _state.update { it.copy(progressiveHint = hint) }
            }
        }
        speaker.onProblem = { e ->
            val suffix = if (speaker.fallbackToPhone) " Uso la voce del telefono." else ""
            _state.update { it.copy(cloud = it.cloud.copy(notice = (e.message ?: "Voce cloud non disponibile.") + suffix)) }
        }
        loadCloudConfig()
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

    private fun loadHintTimings(): HintTimings {
        val saved = HintTimings(
            firstWordSeconds = settings.getInt(KEY_HINT_FIRST_WORD, 4),
            firstWordsSeconds = settings.getInt(KEY_HINT_FIRST_WORDS, 8),
            fullLineSeconds = settings.getInt(KEY_HINT_FULL_LINE, 12)
        )
        return saved.takeIf { it.isValid() } ?: HintTimings()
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
                voices = loadVoices(script.characters, it.cloud.active),
                cloud = it.cloud.copy(estimate = null, prep = null)
            )
        }
        recomputeAuto()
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
                error = null,
                cloud = it.cloud.copy(estimate = null, prep = null, auto = emptyMap())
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

    fun showHint() {
        val s = _state.value
        val line = s.script?.lines?.getOrNull(s.currentIndex)
        if (s.microphoneMode && s.waitingForMe && line != null) {
            progressiveHints.showManualHint(activeTurnId)
        }
        _state.update { it.copy(hintShown = true) }
    }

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
            if (!s.microphoneMode && s.playing && s.waitingForMe && line != null) startAutoTimer(line)
        }
    }

    fun setAutoSpeed(speed: AutoSpeed) {
        settings.edit().putString("ritmo", speed.name).apply()
        _state.update { it.copy(autoSpeed = speed) }
        val s = _state.value
        val line = s.script?.lines?.getOrNull(s.currentIndex)
        if (s.autoplay && !s.microphoneMode && s.playing && s.waitingForMe && line != null) startAutoTimer(line)
    }

    fun setMicrophoneMode(enabled: Boolean) {
        if (!enabled) {
            preservePartialTranscript()
            cancelRecognitionRetry()
            recognitionAttemptId++
            speechRecognition.cancel()
            progressiveHints.cancel()
            _state.update { it.copy(microphoneMode = false) }
            val s = _state.value
            val line = s.script?.lines?.getOrNull(s.currentIndex)
            if (s.autoplay && s.playing && s.waitingForMe && line != null) startAutoTimer(line)
            return
        }

        if (!speechRecognition.isAvailable) {
            val message = "Il riconoscimento vocale non è disponibile su questo dispositivo."
            cancelRecognitionRetry()
            speechRecognition.reportError(message)
            progressiveHints.cancel()
            _state.update { it.copy(microphoneMode = false, error = message) }
            return
        }
        if (!speechRecognition.hasRecordAudioPermission) {
            val message = "Permesso microfono non concesso."
            cancelRecognitionRetry()
            speechRecognition.reportError(message)
            progressiveHints.cancel()
            _state.update { it.copy(microphoneMode = false, error = message) }
            return
        }

        _state.update { it.copy(microphoneMode = true, error = null) }
        stopAutoTimer()
        val s = _state.value
        if (s.playing && s.waitingForMe) {
            userDone?.let { startListeningForTurn(activeTurnId, it) }
        }
    }

    fun onMicrophonePermissionDenied() {
        val message = "Permesso microfono non concesso."
        cancelRecognitionRetry()
        recognitionAttemptId++
        speechRecognition.reportError(message)
        progressiveHints.cancel()
        _state.update { it.copy(microphoneMode = false, error = message) }
        val s = _state.value
        val line = s.script?.lines?.getOrNull(s.currentIndex)
        if (s.autoplay && s.playing && s.waitingForMe && line != null) startAutoTimer(line)
    }

    fun canUseSpeechRecognition(): Boolean = speechRecognition.isAvailable

    fun setAutomaticHintsEnabled(enabled: Boolean) {
        settings.edit().putBoolean("suggerimentiAutomatici", enabled).apply()
        _state.update { it.copy(automaticHintsEnabled = enabled) }
        updateCurrentHintSession()
    }

    fun setLineVerificationEnabled(enabled: Boolean) {
        settings.edit().putBoolean(KEY_LINE_VERIFICATION, enabled).apply()
        val s = _state.value
        val line = s.script?.lines?.getOrNull(s.currentIndex)
        lineVerificationSession = if (
            enabled && s.microphoneMode && s.waitingForMe && line != null
        ) {
            LineVerificationSession(line.spokenText)
        } else {
            null
        }
        _state.update {
            it.copy(
                lineVerificationEnabled = enabled,
                lineVerification = lineVerificationSession?.state ?: LineVerificationState()
            )
        }
    }

    fun setHintTimings(timings: HintTimings) {
        if (!timings.isValid()) {
            _state.update { it.copy(error = "Gli intervalli dei suggerimenti devono essere crescenti e positivi.") }
            return
        }
        settings.edit()
            .putInt(KEY_HINT_FIRST_WORD, timings.firstWordSeconds)
            .putInt(KEY_HINT_FIRST_WORDS, timings.firstWordsSeconds)
            .putInt(KEY_HINT_FULL_LINE, timings.fullLineSeconds)
            .apply()
        _state.update { it.copy(hintTimings = timings) }
        updateCurrentHintSession()
    }

    private fun updateCurrentHintSession() {
        val s = _state.value
        val line = s.script?.lines?.getOrNull(s.currentIndex) ?: return
        if (!s.waitingForMe || !s.microphoneMode) return
        progressiveHints.begin(
            activeTurnId,
            line.spokenText,
            s.automaticHintsEnabled,
            s.hintTimings
        )
    }

    fun retryRecognition() {
        repeatRecognition()
    }

    fun continueRecognition() {
        val recognitionPhase = speechRecognition.state.value.phase
        if (!_state.value.microphoneMode ||
            recognitionPhase == RecognitionPhase.LISTENING ||
            recognitionPhase == RecognitionPhase.PROCESSING
        ) return
        cancelRecognitionRetry()
        automaticRecognitionRetries = 0
        lowScoreAutoContinues = 0
        userDone?.let { startListeningForTurn(activeTurnId, it) }
    }

    fun repeatRecognition() {
        if (!_state.value.microphoneMode) return
        val done = userDone ?: return
        if (done.isCompleted) return
        cancelRecognitionRetry()
        recognitionAttemptId++
        automaticRecognitionRetries = 0
        lowScoreAutoContinues = 0
        lineVerificationSession?.repeatFromStart()?.let { verification ->
            _state.update { it.copy(lineVerification = verification) }
        }
        speechRecognition.cancel()
        progressiveHints.onRecognitionCancelled(activeTurnId)
        startListeningForTurn(activeTurnId, done)
    }

    fun cancelRecognition() {
        preservePartialTranscript()
        cancelRecognitionRetry()
        recognitionAttemptId++
        speechRecognition.cancel()
        progressiveHints.onRecognitionCancelled(activeTurnId)
    }

    private fun preservePartialTranscript() {
        val partial = speechRecognition.state.value.partialText
        if (partial.isBlank()) return
        lineVerificationSession?.recordIncomplete(partial)?.let { verification ->
            _state.update { it.copy(lineVerification = verification) }
        }
    }

    fun stopRecognition() {
        speechRecognition.stopListening()
    }

    /** Fa partire il conto alla rovescia: allo scadere si passa alla battuta successiva. */
    private fun startAutoTimer(line: ScriptLine) {
        if (_state.value.microphoneMode) return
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
        updateVoice(character) { it.copy(gender = gender, voiceName = null, cloudVoiceId = null) }

    fun setVoice(character: String, voiceName: String?) =
        updateVoice(character) { it.copy(voiceName = voiceName) }

    /** La voce cloud di un personaggio; null = lasciala scegliere all'app. */
    fun setCloudVoice(character: String, voiceId: String?) =
        updateVoice(character) { it.copy(cloudVoiceId = voiceId) }

    private fun updateVoice(character: String, change: (CharacterVoice) -> CharacterVoice) {
        val current = _state.value.voices[character] ?: CharacterVoice(guessGender(character))
        val updated = change(current)
        saveVoice(character, updated, _state.value.cloud.active)
        _state.update { it.copy(voices = it.voices + (character to updated)) }
        recomputeAuto()
    }

    /** Fa sentire la voce di un personaggio. */
    fun preview(character: String) {
        pause()
        val nice = character.lowercase().replaceFirstChar { it.uppercase() }
        job = viewModelScope.launch {
            if (cloudVoiceFor(character) == null && !player.isReady()) {
                _state.update { it.copy(error = NO_VOICE_MESSAGE) }
                return@launch
            }
            try {
                speakAs(character, "Ciao, sono $nice. Questa è la mia voce.")
            } catch (e: TtsException) {
                _state.update { it.copy(error = e.message) }
            }
        }
    }

    /** Legge una frase con la voce di quel personaggio: cloud se attivo, altrimenti la voce del telefono. */
    private suspend fun speakAs(character: String, text: String) {
        val voice = _state.value.voices[character]
        speaker.speak(text, pitchFor(character), voice?.voiceName, cloudVoiceFor(character))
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

    private fun loadVoices(characters: List<String>, active: ProviderId): Map<String, CharacterVoice> =
        characters.associateWith { name ->
            val saved = voicePrefs.getString("g_$name", null)
            val gender = Gender.values().firstOrNull { it.name == saved } ?: guessGender(name)
            CharacterVoice(
                gender,
                voicePrefs.getString("v_$name", null),
                // la voce cloud scelta si ricorda separatamente per ogni servizio
                if (active == ProviderId.ANDROID) null else voicePrefs.getString("c_${active.key}_$name", null)
            )
        }

    private fun saveVoice(name: String, voice: CharacterVoice, active: ProviderId) {
        val editor = voicePrefs.edit()
        editor.putString("g_$name", voice.gender.name)
        if (voice.voiceName == null) {
            editor.remove("v_$name")
        } else {
            editor.putString("v_$name", voice.voiceName)
        }
        if (active != ProviderId.ANDROID) {
            val key = "c_${active.key}_$name"
            if (voice.cloudVoiceId == null) editor.remove(key) else editor.putString(key, voice.cloudVoiceId)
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
            if (speaker.cloud == null && !player.isReady()) {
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
                _state.update {
                    it.copy(
                        currentIndex = i,
                        waitingForMe = false,
                        hintShown = false,
                        autoWaitMillis = 0L,
                        lineVerification = LineVerificationState()
                    )
                }

                // Mentre si legge o si aspetta, le prossime battute vengono preparate in anticipo
                if (who != null) prefetchAhead(script, active, pos, mine)

                if (who == null) {
                    // Didascalia senza personaggio: piccola pausa, non la leggiamo
                    delay(700)
                } else if (who == mine) {
                    // Tocca a me: aspetto il tocco su "Fatto, avanti" oppure, con l'autoplay,
                    // che passi il tempo stimato dal testo della mia battuta.
                    val d = CompletableDeferred<Unit>()
                    activeTurnId++
                    recognitionAttemptId++
                    cancelRecognitionRetry()
                    automaticRecognitionRetries = 0
                    lowScoreAutoContinues = 0
                    val turnId = activeTurnId
                    userDone = d
                    lineVerificationSession = if (
                        _state.value.microphoneMode && _state.value.lineVerificationEnabled
                    ) {
                        LineVerificationSession(line.spokenText)
                    } else {
                        null
                    }
                    _state.update {
                        it.copy(
                            waitingForMe = true,
                            lineVerification = lineVerificationSession?.state ?: LineVerificationState()
                        )
                    }
                    if (_state.value.microphoneMode) {
                        startListeningForTurn(turnId, d)
                    } else if (_state.value.autoplay) {
                        startAutoTimer(line)
                    }
                    d.await()
                    stopAutoTimer()
                } else if (line.spokenText.isNotBlank()) {
                    // Battuta di un altro: la legge la voce scelta per quel personaggio
                    try {
                        if (_state.value.microphoneMode) speechRecognition.waitingForTts()
                        speakAs(who, line.spokenText)
                    } catch (e: TtsException) {
                        // il servizio cloud non funziona e il ripiego sulla voce del telefono è disattivato
                        _state.update { it.copy(playing = false, waitingForMe = false, error = e.message) }
                        cancelRecognitionRetry()
                        recognitionAttemptId++
                        speechRecognition.cancel()
                        progressiveHints.cancel()
                        return@launch
                    }
                }
                pos++
            }
            cancelRecognitionRetry()
            recognitionAttemptId++
            automaticRecognitionRetries = 0
            speechRecognition.cancel()
            progressiveHints.cancel()
            lineVerificationSession = null
            _state.update {
                it.copy(
                    playing = false,
                    waitingForMe = false,
                    autoWaitMillis = 0L,
                    currentIndex = active.first(),
                    lineVerification = LineVerificationState()
                )
            }
            userDone = null
            activeTurnId++
        }
    }

    private fun startListeningForTurn(turnId: Long, done: CompletableDeferred<Unit>) {
        if (!_state.value.microphoneMode || activeTurnId != turnId || userDone !== done || done.isCompleted) return
        val phase = speechRecognition.state.value.phase
        if (phase == RecognitionPhase.LISTENING || phase == RecognitionPhase.PROCESSING) return
        cancelRecognitionRetry()
        val attemptId = ++recognitionAttemptId
        val current = _state.value
        val line = current.script?.lines?.getOrNull(current.currentIndex) ?: return
        if (current.lineVerificationEnabled && lineVerificationSession == null) {
            lineVerificationSession = LineVerificationSession(line.spokenText)
        }
        progressiveHints.begin(
            turnId,
            line.spokenText,
            current.automaticHintsEnabled,
            current.hintTimings
        )
        lineVerificationSession?.beginAttempt()?.let { verification ->
            _state.update { it.copy(lineVerification = verification) }
        }
        val started = speechRecognition.startListening(
            onEvent = { event ->
                if (!isCurrentRecognitionAttempt(turnId, done, attemptId)) return@startListening
                when (event) {
                    RecognitionEvent.Ready -> progressiveHints.onRecognizerReady(turnId)
                    RecognitionEvent.SpeechStarted -> progressiveHints.onSpeechStarted(turnId)
                    is RecognitionEvent.AudioLevel -> Unit
                    RecognitionEvent.SpeechEnded -> progressiveHints.onSpeechEnded(turnId)
                    is RecognitionEvent.PartialResult -> {
                        progressiveHints.onPartialResult(turnId, event.text)
                        lineVerificationSession?.updatePartial(event.text)?.let { verification ->
                            _state.update { it.copy(lineVerification = verification) }
                        }
                    }
                    is RecognitionEvent.FinalResult -> Unit
                    is RecognitionEvent.Failure -> {
                        progressiveHints.onRecognitionError(turnId)
                        lineVerificationSession?.recordIncomplete(
                            speechRecognition.state.value.partialText
                        )?.let { verification ->
                            _state.update { it.copy(lineVerification = verification) }
                        }
                        if (event.recoverable) {
                            scheduleRecognitionRetry(turnId, done, attemptId)
                        }
                    }
                }
            }
        ) {
            if (!isCurrentRecognitionAttempt(turnId, done, attemptId)) return@startListening
            cancelRecognitionRetry()
            stopAutoTimer()
            val verification = lineVerificationSession
            if (_state.value.lineVerificationEnabled && verification != null) {
                val accepted = verification.submitFinal(it)
                _state.update { state -> state.copy(lineVerification = verification.state) }
                if (accepted) {
                    progressiveHints.onRecognitionCompleted(turnId)
                    done.complete(Unit)
                } else {
                    progressiveHints.onRecognitionCancelled(turnId)
                    // Il riconoscitore spesso chiude l'ascolto alla prima pausa: se il testo è
                    // ancora incompleto, riprendo una volta da solo tenendo quanto già detto.
                    if (lowScoreAutoContinues < MAX_LOW_SCORE_AUTO_CONTINUES) {
                        lowScoreAutoContinues++
                        scheduleRecognitionRetry(turnId, done, attemptId)
                    }
                }
            } else {
                progressiveHints.onRecognitionCompleted(turnId)
                done.complete(Unit)
            }
        }
        if (!started && speechRecognition.state.value.phase == RecognitionPhase.ERROR) {
            progressiveHints.onRecognitionError(turnId)
        }
    }

    private fun isCurrentRecognitionAttempt(
        turnId: Long,
        done: CompletableDeferred<Unit>,
        attemptId: Long
    ): Boolean =
        activeTurnId == turnId &&
            recognitionAttemptId == attemptId &&
            userDone === done &&
            !done.isCompleted

    private fun scheduleRecognitionRetry(
        turnId: Long,
        done: CompletableDeferred<Unit>,
        failedAttemptId: Long
    ) {
        if (!isCurrentRecognitionAttempt(turnId, done, failedAttemptId)) return
        if (automaticRecognitionRetries >= MAX_AUTOMATIC_RECOGNITION_RETRIES) {
            speechRecognition.setRetrying(false)
            return
        }

        automaticRecognitionRetries++
        speechRecognition.setRetrying(true)
        recognitionRetryJob?.cancel()
        recognitionRetryJob = viewModelScope.launch {
            delay(MIN_RECOGNITION_RETRY_INTERVAL_MILLIS)
            if (!isCurrentRecognitionAttempt(turnId, done, failedAttemptId)) return@launch
            recognitionRetryJob = null
            speechRecognition.setRetrying(false)
            startListeningForTurn(turnId, done)
        }
    }

    private fun cancelRecognitionRetry() {
        recognitionRetryJob?.cancel()
        recognitionRetryJob = null
        speechRecognition.setRetrying(false)
    }

    /** "Ho detto la mia battuta": si passa alla successiva. */
    fun userFinished() {
        val done = userDone ?: return
        if (done.isCompleted) return
        lineVerificationSession?.advanceManually()?.let { advanced ->
            if (!advanced) return
            _state.update { it.copy(lineVerification = lineVerificationSession?.state ?: it.lineVerification) }
        }
        if (done.complete(Unit)) {
            cancelRecognitionRetry()
            recognitionAttemptId++
            speechRecognition.cancel()
            progressiveHints.cancel()
            stopAutoTimer()
        }
    }

    fun pause() {
        stopEverything()
        _state.update { it.copy(playing = false, waitingForMe = false, autoWaitMillis = 0L) }
    }

    private fun stopEverything() {
        activeTurnId++
        recognitionAttemptId++
        automaticRecognitionRetries = 0
        cancelRecognitionRetry()
        job?.cancel()
        job = null
        autoJob?.cancel()
        autoJob = null
        userDone = null
        lineVerificationSession = null
        prefetchJob?.cancel()
        prefetchJob = null
        speaker.stop()
        speechRecognition.cancel()
        progressiveHints.cancel()
    }

    override fun onCleared() {
        stopEverything()
        prepJob?.cancel()
        voicesJob?.cancel()
        speechRecognition.release()
        progressiveHints.cancel()
        player.shutdown()
    }

    // ---------- Voci cloud (Azure / ElevenLabs) ----------

    private fun loadCloudConfig() {
        when (val loaded = configStore.load()) {
            is TtsConfigStore.Loaded.Missing -> applyConfig(null, null)
            is TtsConfigStore.Loaded.Invalid -> applyConfig(null, loaded.message)
            is TtsConfigStore.Loaded.Ok -> applyConfig(loaded.config, null)
        }
    }

    /** Mette in uso una nuova configurazione (o nessuna, se cfg è null). */
    private fun applyConfig(cfg: TtsConfig?, error: String?) {
        ttsConfig = cfg
        voicesJob?.cancel()
        if (cfg == null || cfg.cloudProviders.isEmpty()) {
            speaker.cloud = null
            audioCache = null
            _state.update { s ->
                s.copy(
                    cloud = CloudState(configError = error),
                    voices = s.voices.mapValues { it.value.copy(cloudVoiceId = null) }
                )
            }
            return
        }
        val saved = ProviderId.fromKey(settings.getString("servizio", null))
        val first = saved?.takeIf { cfg.isConfigured(it) } ?: cfg.provider
        _state.update { it.copy(cloud = CloudState(configured = true, providers = cfg.cloudProviders)) }
        activateProvider(first)
    }

    private fun activateProvider(id: ProviderId) {
        val cfg = ttsConfig ?: return
        speaker.resetFailure()
        speaker.fallbackToPhone = cfg.fallbackToAndroid
        prefetchJob?.cancel()
        voicesJob?.cancel()

        val provider = if (id == ProviderId.ANDROID) null else TtsProviders.create(cfg, id, http)
        if (provider == null) {
            speaker.cloud = null
            _state.update { s ->
                s.copy(
                    cloud = s.cloud.copy(
                        active = ProviderId.ANDROID, keyHint = null, voices = emptyList(), voicesLoading = false,
                        auto = emptyMap(), notice = null, estimate = null, prep = null
                    ),
                    voices = s.voices.mapValues { it.value.copy(cloudVoiceId = null) }
                )
            }
            return
        }

        val cache = AudioCache(File(ttsDir, "audio"), cfg.cacheMaxMb * 1024L * 1024L)
        audioCache = cache
        speaker.cloud = CloudSynthesizer(provider, cache, cfg.speed)

        val fromFile = configuredVoices(cfg, id)
        val known = if (fromFile.isNotEmpty()) fromFile else voiceCatalog.read(id).orEmpty()
        _state.update { s ->
            s.copy(
                cloud = s.cloud.copy(
                    active = id, keyHint = keyHint(cfg, id), voices = known, voicesLoading = false,
                    notice = null, estimate = null, prep = null
                ),
                voices = s.script?.let { loadVoices(it.characters, id) } ?: s.voices
            )
        }
        recomputeAuto()
        refreshCloudInfo()
        if (known.isEmpty()) fetchVoices(provider, id)
    }

    private fun configuredVoices(cfg: TtsConfig, id: ProviderId) = when (id) {
        ProviderId.AZURE -> cfg.azure?.voices
        ProviderId.ELEVENLABS -> cfg.elevenLabs?.voices
        ProviderId.ANDROID -> null
    }.orEmpty()

    private fun keyHint(cfg: TtsConfig, id: ProviderId): String? = when (id) {
        ProviderId.AZURE -> cfg.azure?.let { "Azure, regione ${it.region}, chiave ${TtsConfigParser.maskKey(it.key)}" }
        ProviderId.ELEVENLABS -> cfg.elevenLabs?.let { "ElevenLabs, modello ${it.model}, chiave ${TtsConfigParser.maskKey(it.apiKey)}" }
        ProviderId.ANDROID -> null
    }

    /** Sceglie il servizio da usare (la voce del telefono o uno dei servizi con la chiave nel file). */
    fun selectProvider(id: ProviderId) {
        pause()
        settings.edit().putString("servizio", id.key).apply()
        activateProvider(id)
    }

    /** Chiede di nuovo l'elenco delle voci al servizio. */
    fun refreshCloudVoices() {
        val provider = speaker.cloud?.provider ?: return
        speaker.resetFailure()
        fetchVoices(provider, _state.value.cloud.active)
    }

    private fun fetchVoices(provider: TtsProvider, id: ProviderId) {
        voicesJob?.cancel()
        _state.update { it.copy(cloud = it.cloud.copy(voicesLoading = true, notice = null)) }
        voicesJob = viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { provider.listVoices().also { voiceCatalog.write(id, it) } }
                _state.update {
                    it.copy(
                        cloud = it.cloud.copy(
                            voices = list,
                            voicesLoading = false,
                            notice = if (list.isEmpty()) "Il servizio non ha restituito voci italiane." else null
                        )
                    )
                }
                recomputeAuto()
            } catch (e: TtsException) {
                _state.update { it.copy(cloud = it.cloud.copy(voicesLoading = false, notice = e.message)) }
            }
        }
    }

    /** Distribuisce le voci cloud ai personaggi: una diversa per ciascuno, rispettando donna/uomo. */
    private fun recomputeAuto() {
        _state.update { s ->
            val script = s.script
            if (script == null || !s.cloud.usingCloud) {
                s.copy(cloud = s.cloud.copy(auto = emptyMap()))
            } else {
                val chosen = s.voices.mapNotNull { (name, v) -> v.cloudVoiceId?.let { name to it } }.toMap()
                val genders = s.voices.mapValues { if (it.value.gender == Gender.DONNA) VoiceGender.FEMALE else VoiceGender.MALE }
                s.copy(cloud = s.cloud.copy(auto = VoiceAssigner.assign(script.characters, genders, s.cloud.voices, chosen)))
            }
        }
    }

    /** La voce cloud da usare per un personaggio; null se non si usa il cloud (o l'elenco voci non è ancora arrivato). */
    private fun cloudVoiceFor(character: String): String? {
        if (speaker.cloud == null) return null
        val s = _state.value
        return s.voices[character]?.cloudVoiceId ?: s.cloud.auto[character]
    }

    /** Scarica in anticipo le prossime battute degli altri, così non si aspetta la rete a ogni riga. */
    private fun prefetchAhead(script: Script, active: List<Int>, pos: Int, mine: String) {
        val c = speaker.cloud ?: return
        if (!speaker.cloudUsable()) return
        val window = active.subList(minOf(pos + 1, active.size), minOf(pos + 1 + PREFETCH_WINDOW, active.size))
            .map { script.lines[it] }
            .map { CloudPlanner.Line(it.character, it.spokenText) }
        val items = CloudPlanner.upcoming(window, 0, mine, PREFETCH_COUNT) { cloudVoiceFor(it) }
        if (items.isEmpty()) return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            for (item in items) {
                try {
                    c.fetch(item.text, item.voiceId)
                } catch (e: TtsException) {
                    break   // l'errore lo segnalerà la lettura vera e propria
                }
            }
        }
    }

    // ----- preparare tutto il copione in anticipo (e provarlo anche senza internet)

    private fun buildPlan(): CloudPlan? {
        val s = _state.value
        val script = s.script ?: return null
        val c = speaker.cloud ?: return null
        val lines = script.activeIndices(s.selectedScenes)
            .map { script.lines[it] }
            .map { CloudPlanner.Line(it.character, it.spokenText) }
        return CloudPlanner.plan(lines, s.myCharacter, { cloudVoiceFor(it) }, { text, voice -> c.isCached(text, voice) })
    }

    /** Prima di spendere: calcola quante frasi e quanti caratteri servono e lo mostra per conferma. */
    fun requestPrepare() {
        val plan = buildPlan() ?: return
        _state.update {
            it.copy(cloud = it.cloud.copy(estimate = CloudEstimate(plan.toGenerate.size, plan.characters, plan.alreadyCached), prep = null))
        }
    }

    fun dismissPrepare() = _state.update { it.copy(cloud = it.cloud.copy(estimate = null)) }

    fun startPrepare() {
        val c = speaker.cloud ?: return
        val plan = buildPlan() ?: return
        val total = plan.toGenerate.size
        _state.update { it.copy(cloud = it.cloud.copy(estimate = null, prep = CloudPrep(0, total, total > 0))) }
        if (total == 0) return
        prepJob?.cancel()
        prepJob = viewModelScope.launch {
            var done = 0
            try {
                for (item in plan.toGenerate) {
                    c.fetch(item.text, item.voiceId)
                    done++
                    _state.update { it.copy(cloud = it.cloud.copy(prep = CloudPrep(done, total, true))) }
                }
                _state.update { it.copy(cloud = it.cloud.copy(prep = CloudPrep(done, total, false))) }
            } catch (e: TtsException) {
                _state.update { it.copy(cloud = it.cloud.copy(prep = CloudPrep(done, total, false, e.message))) }
            }
            refreshCloudInfo()
        }
    }

    fun cancelPrepare() {
        prepJob?.cancel()
        _state.update { it.copy(cloud = it.cloud.copy(prep = null)) }
        refreshCloudInfo()
    }

    fun refreshCloudInfo() {
        val cache = audioCache
        viewModelScope.launch {
            val (bytes, files) = withContext(Dispatchers.IO) { (cache?.sizeBytes() ?: 0L) to (cache?.count() ?: 0) }
            _state.update { it.copy(cloud = it.cloud.copy(cacheBytes = bytes, cacheFiles = files)) }
        }
    }

    /** Cancella l'audio generato: le battute verranno generate di nuovo (e pagate di nuovo) alla prossima prova. */
    fun clearCloudCache() {
        val cache = audioCache ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { cache.clear() }
            refreshCloudInfo()
        }
    }

    fun dismissCloudNotice() = _state.update { it.copy(cloud = it.cloud.copy(notice = null)) }

    // ----- il file di configurazione

    /** Carica il file con le chiavi. Se non è valido il file precedente resta in uso. */
    fun importTtsConfig(uri: Uri) {
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    val stream = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw ConfigException("Non riesco ad aprire il file.")
                    stream.bufferedReader(Charsets.UTF_8).use { readLimited(it, TtsConfigStore.MAX_CHARS) }
                }
                val cfg = withContext(Dispatchers.IO) { configStore.save(text).also { voiceCatalog.clear() } }
                pause()
                settings.edit().remove("servizio").apply()
                applyConfig(cfg, null)
                _state.update { it.copy(cloud = it.cloud.copy(notice = "Configurazione caricata.")) }
            } catch (e: ConfigException) {
                _state.update { it.copy(cloud = it.cloud.copy(configError = e.message)) }
            } catch (e: Exception) {
                _state.update { it.copy(cloud = it.cloud.copy(configError = "Non riesco a leggere il file.")) }
            }
        }
    }

    private fun readLimited(reader: java.io.Reader, max: Int): String {
        val sb = StringBuilder()
        val buf = CharArray(4096)
        while (sb.length <= max) {
            val n = reader.read(buf)
            if (n < 0) break
            sb.append(buf, 0, n)
        }
        return sb.toString()
    }

    /** Toglie le chiavi dal telefono. L'audio già generato resta finché non lo svuoti. */
    fun removeTtsConfig() {
        pause()
        configStore.clear()
        voiceCatalog.clear()
        settings.edit().remove("servizio").apply()
        applyConfig(null, null)
    }

    private companion object {
        const val MAX_AUTOMATIC_RECOGNITION_RETRIES = 3
        const val MAX_LOW_SCORE_AUTO_CONTINUES = 1
        const val MIN_RECOGNITION_RETRY_INTERVAL_MILLIS = 1_000L

        /** Quante battute degli altri si preparano in anticipo, e in quante righe seguenti si cercano. */
        const val PREFETCH_COUNT = 3
        const val PREFETCH_WINDOW = 30
        const val KEY_HINT_FIRST_WORD = "suggerimentoPrimaParolaSecondi"
        const val KEY_HINT_FIRST_WORDS = "suggerimentoPrimeParoleSecondi"
        const val KEY_HINT_FULL_LINE = "suggerimentoBattutaCompletaSecondi"
        const val KEY_LINE_VERIFICATION = "allenamentoVerificaBattuta"

        const val NO_VOICE_MESSAGE = "Voce italiana non disponibile. Installala da Impostazioni > " +
            "Gestione generale > Sintesi vocale."
    }
}