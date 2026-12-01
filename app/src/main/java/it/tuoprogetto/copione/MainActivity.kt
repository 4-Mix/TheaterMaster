package it.tuoprogetto.copione

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import it.tuoprogetto.copione.tts.CloudVoice
import it.tuoprogetto.copione.tts.ProviderId
import it.tuoprogetto.copione.tts.VoiceGender
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val vm: RehearsalViewModel = viewModel()
                val state by vm.state.collectAsState()
                var showVoices by rememberSaveable { mutableStateOf(false) }
                var showCloud by rememberSaveable { mutableStateOf(false) }
                val microphonePermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) vm.setMicrophoneMode(true) else vm.onMicrophonePermissionDenied()
                }

                // Il tasto indietro del telefono: prova -> scelta personaggio -> elenco copioni
                BackHandler(enabled = state.script != null && !showVoices) { vm.back() }

                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        when {
                            showCloud && state.script == null -> CloudScreen(state, vm) { showCloud = false }
                            state.script == null -> LibraryScreen(state, vm) { showCloud = true }
                            state.myCharacter == null -> CharacterScreen(state, vm)
                            showVoices -> VoicesScreen(state, vm) { showVoices = false }
                            else -> RehearsalScreen(
                                state,
                                vm,
                                onOpenVoices = {
                                    vm.cancelRecognition()
                                    showVoices = true
                                },
                                onRequestMicrophonePermission = {
                                    if (vm.canUseSpeechRecognition()) {
                                        microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO)
                                    } else {
                                        vm.setMicrophoneMode(true)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 1. I miei copioni

@Composable
fun LibraryScreen(state: UiState, vm: RehearsalViewModel, onOpenCloud: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFile(uri)
    }
    var toDelete by remember { mutableStateOf<SavedScript?>(null) }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("I miei copioni", style = MaterialTheme.typography.headlineMedium)
        Text(
            "I copioni che aggiungi restano salvati nella memoria del telefono.",
            modifier = Modifier.padding(vertical = 8.dp)
        )

        if (state.loading) {
            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            Button(
                onClick = { picker.launch(arrayOf("application/pdf", "text/plain")) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Aggiungi un copione (PDF)")
            }
        }

        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp))
        }

        TextButton(onClick = onOpenCloud) {
            Text(if (state.cloud.usingCloud) "Voci: ${state.cloud.active.label}" else "Voci realistiche (cloud)")
        }

        Spacer(Modifier.height(4.dp))

        if (state.library.isEmpty() && !state.loading) {
            Text("Nessun copione salvato: aggiungi il primo dal PDF.")
        }

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.library, key = { it.id }) { saved ->
                Card(
                    Modifier.fillMaxWidth().clickable(enabled = !state.loading) { vm.openSaved(saved.id) }
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(saved.title, fontWeight = FontWeight.Bold)
                            if (saved.summary.isNotEmpty()) {
                                Text(saved.summary, style = MaterialTheme.typography.bodySmall)
                            }
                            val last = saved.lastCharacter?.let { " · ultimo personaggio: $it" } ?: ""
                            Text(
                                "Aperto il ${dateFormat.format(Date(saved.openedAt))}$last",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        TextButton(onClick = { toDelete = saved }) { Text("Elimina") }
                    }
                }
            }
        }
    }

    toDelete?.let { saved ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Eliminare il copione?") },
            text = { Text("«${saved.title}» verrà tolto dalla memoria del telefono. Potrai aggiungerlo di nuovo dal PDF.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteSaved(saved.id)
                    toDelete = null
                }) { Text("Elimina") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Annulla") } }
        )
    }
}

// ---------------------------------------------------------------- 2. Scegli personaggio

@Composable
fun CharacterScreen(state: UiState, vm: RehearsalViewModel) {
    val script = state.script ?: return
    // Ordino per numero di battute: i personaggi "veri" stanno in alto,
    // eventuali errori di lettura (nomi strani con poche battute) in fondo.
    val counts = script.lines.groupingBy { it.character }.eachCount()
    val characters = script.characters.sortedByDescending { counts[it] ?: 0 }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(state.scriptTitle, style = MaterialTheme.typography.titleMedium)
        Text("Chi sei?", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 4.dp))
        val scenesInfo = if (script.scenes.size > 1) " e ${script.scenes.size} scene" else ""
        Text(
            "Trovati ${characters.size} personaggi, ${script.lines.size} righe$scenesInfo.",
            modifier = Modifier.padding(vertical = 8.dp)
        )

        state.lastCharacter?.let { last ->
            Button(onClick = { vm.selectCharacter(last) }, modifier = Modifier.fillMaxWidth()) {
                Text("Riprendi come $last")
            }
            Spacer(Modifier.height(8.dp))
        }

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(characters) { name ->
                Card(Modifier.fillMaxWidth().clickable { vm.selectCharacter(name) }) {
                    Row(
                        Modifier.padding(16.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(name, fontWeight = FontWeight.Bold)
                        Text("${counts[name]} battute")
                    }
                }
            }
        }
        TextButton(onClick = vm::closeScript) { Text("Torna ai miei copioni") }
    }
}

// ---------------------------------------------------------------- 3. Prova

/** Una riga della lista: o il titolo di una scena, o una battuta (indice nella lista del copione). */
private sealed class ScriptRow {
    data class Header(val title: String) : ScriptRow()
    data class Line(val index: Int) : ScriptRow()
}

/** Costruisce la lista da mostrare: solo le scene scelte, ognuna col suo titolo. */
private fun buildRows(script: Script, selected: Set<Int>): List<ScriptRow> {
    val rows = mutableListOf<ScriptRow>()
    script.scenes.forEachIndexed { sceneIndex, scene ->
        if (sceneIndex in selected) {
            if (script.scenes.size > 1) rows.add(ScriptRow.Header(scene.title))
            for (i in scene.startLine until scene.endLine) rows.add(ScriptRow.Line(i))
        }
    }
    return rows
}

/** Una riga di riepilogo, es. "Training medio · Autoplay normale". */
private fun modeSummary(s: UiState): String {
    val mode = when (s.studyMode) {
        StudyMode.MOSTRA -> "Battute visibili"
        StudyMode.NASCONDI -> "Battute nascoste"
        StudyMode.TRAINING -> "Training ${s.trainingLevel.label.lowercase()}"
    }
    val auto = if (s.autoplay && !s.microphoneMode) " · Autoplay ${s.autoSpeed.label.lowercase()}" else ""
    val microphone = if (s.microphoneMode) " · Prova con microfono" else ""
    return mode + auto + microphone
}

@Composable
fun RehearsalScreen(
    state: UiState,
    vm: RehearsalViewModel,
    onOpenVoices: () -> Unit,
    onRequestMicrophonePermission: () -> Unit
) {
    val script = state.script ?: return
    val listState = rememberLazyListState()
    var showScenes by rememberSaveable { mutableStateOf(false) }
    var showMode by rememberSaveable { mutableStateOf(false) }

    val rows = remember(script, state.selectedScenes) { buildRows(script, state.selectedScenes) }
    val maskColor = MaterialTheme.colorScheme.primary

    // Tengo la battuta corrente in vista
    LaunchedEffect(state.currentIndex, rows) {
        val pos = rows.indexOfFirst { it is ScriptRow.Line && it.index == state.currentIndex }
        if (pos >= 0) listState.animateScrollToItem(pos + 3)
    }

    if (showScenes) {
        ScenesDialog(
            script = script,
            mine = state.myCharacter,
            selected = state.selectedScenes,
            onConfirm = {
                vm.setScenes(it)
                showScenes = false
            },
            onDismiss = { showScenes = false }
        )
    }

    if (showMode) {
        ModeDialog(state, vm, onRequestMicrophonePermission) { showMode = false }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = { RehearsalActionBar(state, vm) }
    ) { contentPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(contentPadding),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Sei: ${state.myCharacter}", fontWeight = FontWeight.Bold)
                    TextButton(onClick = vm::changeCharacter) { Text("Cambia") }
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (script.scenes.size > 1) {
                        ToolbarButton("Scene ${state.selectedScenes.size}/${script.scenes.size}", Modifier.weight(1f)) {
                            showScenes = true
                        }
                    }
                    ToolbarButton("Voci", Modifier.weight(1f), onOpenVoices)
                    ToolbarButton("Modalità", Modifier.weight(1f)) { showMode = true }
                }
            }
            item {
                Text(
                    modeSummary(state),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
            items(rows) { row ->
                when (row) {
                    is ScriptRow.Header -> Text(
                        row.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 10.dp, start = 4.dp)
                    )

                    is ScriptRow.Line -> {
                        val i = row.index
                        val line = script.lines[i]
                        val isMine = line.character == state.myCharacter
                        val isCurrent = i == state.currentIndex
                        val upcoming = isMine && i >= state.currentIndex && !(isCurrent && state.hintShown)
                        val hidden = upcoming && state.studyMode == StudyMode.NASCONDI
                        val masked: Set<Int> =
                            if (upcoming && state.studyMode == StudyMode.TRAINING) {
                                Training.maskedIndices(
                                    Training.speechWords(line.segments),
                                    state.trainingLevel,
                                    Training.lineSeed(state.maskSeed, line.index)
                                )
                            } else {
                                emptySet()
                            }
                        val color = when {
                            isCurrent -> MaterialTheme.colorScheme.primaryContainer
                            isMine -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                        Card(
                            colors = CardDefaults.cardColors(containerColor = color),
                            modifier = Modifier.fillMaxWidth().clickable { vm.jumpTo(i) }
                        ) {
                            Text(
                                text = lineText(line, hidden, masked, state.trainingLevel.showInitial, maskColor),
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    state.cloud.notice?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                    if (state.microphoneMode && state.recognition.phase == RecognitionPhase.WAITING_FOR_TTS) {
                        Text("Attendo che termini la battuta precedente…", style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.microphoneMode && !state.waitingForMe && state.recognition.finalText.isNotBlank()) {
                        Text(
                            "Ultima battuta riconosciuta: ${state.recognition.finalText}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    if (state.waitingForMe) {
                        Text("Tocca a te!", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        if (state.microphoneMode) {
                            val recognition = state.recognition
                            Text(
                                when (recognition.phase) {
                                    RecognitionPhase.WAITING_FOR_TTS -> "Attendo che termini la battuta precedente…"
                                    RecognitionPhase.LISTENING -> "● Ascolto la tua battuta"
                                    RecognitionPhase.PROCESSING -> "Elaboro il riconoscimento…"
                                    RecognitionPhase.COMPLETED -> if (
                                        state.lineVerificationEnabled && !state.lineVerification.autoAdvanced
                                    ) {
                                        "Trascrizione pronta: verifica il risultato o riprova."
                                    } else {
                                        "Battuta riconosciuta."
                                    }
                                    RecognitionPhase.ERROR -> when {
                                        recognition.retrying -> "Rilevato silenzio: riavvio ascolto…"
                                        recognition.recoverable ->
                                            "Ascolto in pausa; i suggerimenti continuano. Puoi riattivare il microfono."
                                        else -> "Riconoscimento non riuscito."
                                    }
                                    RecognitionPhase.IDLE -> "Riconoscimento in attesa."
                                },
                                color = if (recognition.phase == RecognitionPhase.LISTENING) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                            if (recognition.phase == RecognitionPhase.LISTENING) {
                                Text(
                                    if (state.progressiveHint.speechActive) "Voce rilevata" else "In attesa della tua battuta",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            if (state.lineVerificationEnabled) {
                                state.lineVerification.previewTranscript.takeIf { it.isNotBlank() }?.let {
                                    Text("Trascrizione: $it", style = MaterialTheme.typography.bodyMedium)
                                }
                                state.lineVerification.result?.let { result ->
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            "${if (recognition.phase == RecognitionPhase.ERROR) "Corrispondenza parziale" else "Corrispondenza"}: ${result.scorePercent}% (soglia ${LineMatcher.DEFAULT_THRESHOLD_PERCENT}%)",
                                            fontWeight = FontWeight.Bold,
                                            color = if (result.scorePercent >= LineMatcher.DEFAULT_THRESHOLD_PERCENT) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.error
                                            }
                                        )
                                        result.differences.forEach { difference ->
                                            Text(
                                                when (difference.type) {
                                                    WordDifferenceType.MISSING -> "Mancante: ${difference.expectedWord}"
                                                    WordDifferenceType.ADDED -> "Aggiunta: ${difference.recognizedWord}"
                                                    WordDifferenceType.REPLACED ->
                                                        "Sostituita: ${difference.expectedWord} → ${difference.recognizedWord}"
                                                },
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }
                            } else {
                                recognition.partialText.takeIf { it.isNotBlank() }?.let {
                                    Text("In ascolto: $it", style = MaterialTheme.typography.bodyMedium)
                                }
                                recognition.finalText.takeIf { it.isNotBlank() }?.let {
                                    Text("Riconosciuto: $it", fontWeight = FontWeight.Medium)
                                }
                            }
                            recognition.error?.let {
                                Text(it, color = MaterialTheme.colorScheme.error)
                            }
                            state.progressiveHint.suggestion?.let { suggestion ->
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            if (state.progressiveHint.isAutomatic) {
                                                "Suggerimento progressivo · ${state.progressiveHint.level.label}"
                                            } else {
                                                "Suggerimento"
                                            },
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(suggestion)
                                    }
                                }
                            }
                            if (state.automaticHintsEnabled) {
                                Text(
                                    "I tempi dei suggerimenti sono una stima basata sugli eventi vocali del riconoscitore.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    if (state.autoWaitMillis > 0) {
                        AutoProgress(state.currentIndex, state.autoWaitMillis)
                    }
                }
            }
        }
    }
}

@Composable
private fun RehearsalActionBar(state: UiState, vm: RehearsalViewModel) {
    Surface(
        modifier = Modifier.fillMaxWidth().imePadding(),
        tonalElevation = 3.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.waitingForMe && state.microphoneMode) {
                val recognition = state.recognition
                when (recognition.phase) {
                    RecognitionPhase.LISTENING ->
                        OutlinedButton(onClick = vm::stopRecognition, modifier = Modifier.fillMaxWidth()) {
                            Text("Interrompi ascolto")
                        }
                    RecognitionPhase.PROCESSING ->
                        OutlinedButton(onClick = vm::cancelRecognition, modifier = Modifier.fillMaxWidth()) {
                            Text("Annulla ascolto")
                        }
                    RecognitionPhase.ERROR, RecognitionPhase.IDLE -> {
                        val canContinue = state.lineVerificationEnabled &&
                            state.lineVerification.transcript.isNotBlank()
                        if (canContinue) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = vm::continueRecognition,
                                    modifier = Modifier.weight(1f)
                                ) { Text("Continua") }
                                TextButton(
                                    onClick = vm::retryRecognition,
                                    modifier = Modifier.weight(1f)
                                ) { Text("Riprova") }
                            }
                        } else {
                            OutlinedButton(
                                onClick = vm::retryRecognition,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Riprova ascolto") }
                        }
                    }
                    RecognitionPhase.COMPLETED -> {
                        if (state.lineVerificationEnabled && !state.lineVerification.autoAdvanced) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = vm::continueRecognition,
                                    modifier = Modifier.weight(1f)
                                ) { Text("Continua") }
                                TextButton(
                                    onClick = vm::retryRecognition,
                                    modifier = Modifier.weight(1f)
                                ) { Text("Riprova") }
                            }
                        }
                    }
                    RecognitionPhase.WAITING_FOR_TTS -> Unit
                }
            }

            if (state.waitingForMe) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::userFinished, modifier = Modifier.weight(1f)) {
                        Text(
                            when {
                                state.microphoneMode && state.lineVerificationEnabled -> "Prosegui comunque"
                                state.microphoneMode -> "Avanti manualmente"
                                state.autoWaitMillis > 0 -> "Avanti subito"
                                else -> "Fatto, avanti"
                            }
                        )
                    }
                    OutlinedButton(onClick = vm::showHint, modifier = Modifier.weight(1f)) {
                        Text("Suggerimento")
                    }
                }
            } else if (state.playing) {
                OutlinedButton(onClick = vm::pause, modifier = Modifier.fillMaxWidth()) { Text("Pausa") }
            } else {
                Button(onClick = vm::start, modifier = Modifier.fillMaxWidth()) {
                    Text("Avvia / riprendi la prova")
                }
            }
        }
    }
}

/** Barra che si riempie nel tempo stimato per la tua battuta: quando è piena si passa alla successiva. */
@Composable
private fun AutoProgress(lineIndex: Int, durationMillis: Long) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(lineIndex, durationMillis) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis.toInt(), easing = LinearEasing))
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(progress = { progress.value }, modifier = Modifier.fillMaxWidth())
        val seconds = ((durationMillis + 500) / 1000).coerceAtLeast(1)
        Text(
            "Autoplay: passo alla battuta successiva tra circa $seconds s",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun ToolbarButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Text(text, maxLines = 1)
    }
}

private fun lineText(
    line: ScriptLine,
    hidden: Boolean,
    masked: Set<Int>,
    showInitial: Boolean,
    maskColor: Color
): AnnotatedString = buildAnnotatedString {
    if (line.character != null) {
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.character + ": ") }
    }
    if (hidden) {
        append("••••••••  (la tua battuta)")
        return@buildAnnotatedString
    }
    var wordIndex = 0 // posizione della parola nel parlato: la stessa usata da Training.maskedIndices
    line.segments.forEachIndexed { idx, seg ->
        if (idx > 0) append(" ")
        when (seg) {
            is Segment.Speech -> {
                Training.words(seg.text).forEachIndexed { k, word ->
                    if (k > 0) append(" ")
                    if (wordIndex in masked) {
                        withStyle(
                            SpanStyle(color = maskColor, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        ) { append(Training.maskWord(word, showInitial)) }
                    } else {
                        append(word)
                    }
                    wordIndex++
                }
            }

            is Segment.Action -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append("(${seg.text})")
            }
        }
    }
}

// ---------------------------------------------------------------- 4. Scelta delle scene

@Composable
fun ScenesDialog(
    script: Script,
    mine: String?,
    selected: Set<Int>,
    onConfirm: (Set<Int>) -> Unit,
    onDismiss: () -> Unit
) {
    var temp by remember { mutableStateOf(selected) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scegli le scene") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row {
                    TextButton(onClick = { temp = script.scenes.indices.toSet() }) { Text("Tutte") }
                    TextButton(onClick = { temp = emptySet() }) { Text("Nessuna") }
                }
                script.scenes.forEachIndexed { i, scene ->
                    val mineCount = script.lines
                        .subList(scene.startLine, scene.endLine)
                        .count { it.character == mine }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { temp = if (i in temp) temp - i else temp + i },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = i in temp,
                            onCheckedChange = { checked -> temp = if (checked) temp + i else temp - i }
                        )
                        Column {
                            Text(scene.title)
                            Text(
                                "${scene.size} righe, tue: $mineCount",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = temp.isNotEmpty(), onClick = { onConfirm(temp) }) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Annulla") }
        }
    )
}

// ---------------------------------------------------------------- 5. Modalità: training e autoplay

@Composable
fun ModeDialog(
    state: UiState,
    vm: RehearsalViewModel,
    onRequestMicrophonePermission: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Modalità di prova") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Le tue battute", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StudyMode.values().forEach { mode ->
                        ChoiceButton(mode.label, state.studyMode == mode, Modifier.weight(1f)) {
                            vm.setStudyMode(mode)
                        }
                    }
                }
                Text(state.studyMode.description, style = MaterialTheme.typography.bodySmall)

                if (state.studyMode == StudyMode.TRAINING) {
                    Text("Difficoltà", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TrainingLevel.values().forEach { level ->
                            ChoiceButton(level.label, state.trainingLevel == level, Modifier.weight(1f)) {
                                vm.setTrainingLevel(level)
                            }
                        }
                    }
                    Text(state.trainingLevel.description, style = MaterialTheme.typography.bodySmall)
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Autoplay", fontWeight = FontWeight.Bold)
                        Text(
                            "Quando tocca a te, passa da solo alla battuta successiva dopo il tempo " +
                                "necessario a dirla, calcolato dal testo.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(checked = state.autoplay, onCheckedChange = vm::setAutoplay)
                }
                if (state.microphoneMode) {
                    Text(
                        "Durante la prova con microfono, l'avanzamento temporizzato dell'autoplay è sospeso.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Text("Suggerimenti progressivi", fontWeight = FontWeight.Bold)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Mostra aiuto durante le pause")
                        Text(
                            "I suggerimenti sono solo visivi e non valutano la corrispondenza col copione.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = state.automaticHintsEnabled,
                        onCheckedChange = vm::setAutomaticHintsEnabled
                    )
                }
                HintTimingControl(
                    "Prima parola",
                    state.hintTimings.firstWordSeconds,
                    enabled = state.automaticHintsEnabled,
                    maxSeconds = state.hintTimings.firstWordsSeconds - 1
                ) { value ->
                    vm.setHintTimings(
                        state.hintTimings.copy(
                            firstWordSeconds = value.coerceIn(1, state.hintTimings.firstWordsSeconds - 1)
                        )
                    )
                }
                HintTimingControl(
                    "Prime parole",
                    state.hintTimings.firstWordsSeconds,
                    enabled = state.automaticHintsEnabled,
                    minSeconds = state.hintTimings.firstWordSeconds + 1,
                    maxSeconds = state.hintTimings.fullLineSeconds - 1
                ) { value ->
                    vm.setHintTimings(
                        state.hintTimings.copy(
                            firstWordsSeconds = value.coerceIn(
                                state.hintTimings.firstWordSeconds + 1,
                                state.hintTimings.fullLineSeconds - 1
                            )
                        )
                    )
                }
                HintTimingControl(
                    "Battuta completa",
                    state.hintTimings.fullLineSeconds,
                    enabled = state.automaticHintsEnabled,
                    minSeconds = state.hintTimings.firstWordsSeconds + 1
                ) { value ->
                    vm.setHintTimings(
                        state.hintTimings.copy(
                            fullLineSeconds = value.coerceIn(state.hintTimings.firstWordsSeconds + 1, 60)
                        )
                    )
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Prova con microfono", fontWeight = FontWeight.Bold)
                        Text(
                            "Dopo la battuta degli altri, ascolta la tua risposta e avanza quando viene riconosciuta.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = state.microphoneMode,
                        onCheckedChange = { enabled ->
                            if (enabled) onRequestMicrophonePermission() else vm.setMicrophoneMode(false)
                        }
                    )
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Allenamento · verifica battuta", fontWeight = FontWeight.Bold)
                        Text(
                            "Con il microfono, avanza automaticamente dal risultato finale se la corrispondenza è almeno ${LineMatcher.DEFAULT_THRESHOLD_PERCENT}%. Puoi sempre proseguire manualmente.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = state.lineVerificationEnabled,
                        onCheckedChange = vm::setLineVerificationEnabled
                    )
                }

                if (state.autoplay) {
                    Text("Ritmo", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AutoSpeed.values().forEach { speed ->
                            ChoiceButton(speed.label, state.autoSpeed == speed, Modifier.weight(1f)) {
                                vm.setAutoSpeed(speed)
                            }
                        }
                    }
                    Text(
                        "Calmo lascia più tempo, Veloce meno. Con \"Avanti subito\" puoi sempre andare più in fretta.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Chiudi") } }
    )
}

@Composable
private fun HintTimingControl(
    label: String,
    seconds: Int,
    enabled: Boolean,
    minSeconds: Int = 1,
    maxSeconds: Int = 60,
    onChange: (Int) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, modifier = Modifier.weight(1f))
        TextButton(
            onClick = { onChange((seconds - 1).coerceAtLeast(minSeconds)) },
            enabled = enabled && seconds > minSeconds
        ) { Text("−") }
        Text("$seconds s", modifier = Modifier.padding(horizontal = 4.dp))
        TextButton(
            onClick = { onChange((seconds + 1).coerceAtMost(maxSeconds)) },
            enabled = enabled && seconds < maxSeconds
        ) { Text("+") }
    }
}

// ---------------------------------------------------------------- 6. Voci dei personaggi

@Composable
fun VoicesScreen(state: UiState, vm: RehearsalViewModel, onBack: () -> Unit) {
    val script = state.script ?: return
    // La mia parte la dico io: servono le voci degli altri
    val others = script.characters.filter { it != state.myCharacter }

    BackHandler(onBack = onBack)

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Voci dei personaggi", style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onBack) { Text("Fatto") }
        }
        Text(
            if (state.cloud.usingCloud) {
                "Ogni personaggio ha una voce diversa, scelta in base a Donna/Uomo. " +
                    "Premi Ascolta per sentirla, oppure sceglierne un'altra."
            } else {
                "Donna e Uomo regolano il tono della voce. Se il telefono ha più voci italiane " +
                    "puoi anche sceglierne una: premi Ascolta per sentire come suona."
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(vertical = 8.dp)
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { CloudCard(state, vm) }
            items(others) { name -> VoiceRow(name, state, vm) }
        }
        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun VoiceRow(name: String, state: UiState, vm: RehearsalViewModel) {
    val setting = state.voices[name] ?: CharacterVoice(Gender.UOMO)
    var menuOpen by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, fontWeight = FontWeight.Bold)

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChoiceButton("Donna", setting.gender == Gender.DONNA) { vm.setGender(name, Gender.DONNA) }
                ChoiceButton("Uomo", setting.gender == Gender.UOMO) { vm.setGender(name, Gender.UOMO) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { vm.preview(name) }) { Text("Ascolta") }
            }

            if (state.cloud.usingCloud) {
                // Voce del servizio cloud: scelta a mano oppure assegnata in automatico
                val chosen = setting.cloudVoiceId
                val effective = chosen ?: state.cloud.auto[name]
                val current = state.cloud.voices.firstOrNull { it.id == effective }?.label ?: effective
                Box {
                    OutlinedButton(onClick = { menuOpen = true }) {
                        Text(
                            when {
                                current == null -> "Voce: automatica"
                                chosen == null -> "Voce: $current (automatica)"
                                else -> "Voce: $current"
                            }
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Automatica") },
                            onClick = {
                                vm.setCloudVoice(name, null)
                                menuOpen = false
                            }
                        )
                        state.cloud.voices.forEach { voice ->
                            DropdownMenuItem(
                                text = { Text(voiceLabel(voice)) },
                                onClick = {
                                    vm.setCloudVoice(name, voice.id)
                                    menuOpen = false
                                }
                            )
                        }
                    }
                }
            } else if (state.voiceOptions.size > 1) {
                // Se il telefono ha una sola voce italiana non c'è niente da scegliere
                val label = state.voiceOptions.firstOrNull { it.name == setting.voiceName }?.label
                    ?: "Automatica"
                Box {
                    OutlinedButton(onClick = { menuOpen = true }) { Text("Voce: $label") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Automatica") },
                            onClick = {
                                vm.setVoice(name, null)
                                menuOpen = false
                            }
                        )
                        state.voiceOptions.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    vm.setVoice(name, option.name)
                                    menuOpen = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Bottone "acceso" (pieno) se selezionato, altrimenti con solo il bordo. */
@Composable
private fun ChoiceButton(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val padding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
    if (selected) {
        Button(onClick = onClick, modifier = modifier, contentPadding = padding) { Text(text, maxLines = 1) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier, contentPadding = padding) { Text(text, maxLines = 1) }
    }
}

// ---------------------------------------------------------------- 7. Voci realistiche (cloud)

private fun voiceLabel(v: CloudVoice): String = when (v.gender) {
    VoiceGender.FEMALE -> "${v.label} (donna)"
    VoiceGender.MALE -> "${v.label} (uomo)"
    VoiceGender.UNKNOWN -> v.label
}

private fun formatSize(bytes: Long): String =
    if (bytes < 1024L * 1024L) "${bytes / 1024} KB" else String.format(java.util.Locale.ITALIAN, "%.1f MB", bytes / 1048576.0)

/** Raggiungibile dall'elenco dei copioni, così si può configurare prima di aprire un copione. */
@Composable
fun CloudScreen(state: UiState, vm: RehearsalViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Voci realistiche", style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onBack) { Text("Fatto") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CloudCard(state, vm)
            Text(
                "Le voci per ogni personaggio si scelgono dentro la prova, dal pulsante Voci.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun CloudCard(state: UiState, vm: RehearsalViewModel) {
    val cloud = state.cloud
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importTtsConfig(uri)
    }
    var confirmRemove by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refreshCloudInfo() }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Voci realistiche (cloud)", fontWeight = FontWeight.Bold)

            if (!cloud.configured) {
                Text(
                    "Per usare le voci di Azure o di ElevenLabs carica il file di configurazione con le tue chiavi " +
                        "(il modello è tts-config.example.json). Senza, l'app usa le voci del telefono.",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceButton("Telefono", cloud.active == ProviderId.ANDROID) { vm.selectProvider(ProviderId.ANDROID) }
                    cloud.providers.forEach { p ->
                        ChoiceButton(p.label, cloud.active == p) { vm.selectProvider(p) }
                    }
                }
                cloud.keyHint?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                if (cloud.usingCloud) {
                    if (cloud.voicesLoading) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.height(20.dp))
                            Text("Carico l'elenco delle voci…", style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${cloud.voices.size} voci disponibili",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { vm.refreshCloudVoices() }) { Text("Aggiorna") }
                        }
                    }

                    Text(
                        "Audio già generato: ${formatSize(cloud.cacheBytes)} (${cloud.cacheFiles} frasi). " +
                            "Resta sul telefono e funziona anche senza internet.",
                        style = MaterialTheme.typography.bodySmall
                    )

                    val prep = cloud.prep
                    if (prep != null && prep.running) {
                        LinearProgressIndicator(
                            progress = { if (prep.total == 0) 0f else prep.done.toFloat() / prep.total },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Genero le battute: ${prep.done} di ${prep.total}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { vm.cancelPrepare() }) { Text("Ferma") }
                        }
                    } else {
                        val prepError = prep?.error
                        if (prepError != null) {
                            Text(prepError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        } else if (prep != null) {
                            Text("Fatto: le battute sono pronte.", style = MaterialTheme.typography.bodySmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Si può preparare solo dentro una prova: servono il copione e il tuo personaggio
                            if (state.script != null && state.myCharacter != null) {
                                OutlinedButton(onClick = { vm.requestPrepare() }) { Text("Prepara le battute") }
                            }
                            TextButton(onClick = { vm.clearCloudCache() }) { Text("Svuota l'audio") }
                        }
                    }
                }
            }

            cloud.configError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            cloud.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) }) {
                    Text(if (cloud.configured) "Cambia il file" else "Carica configurazione")
                }
                if (cloud.configured) {
                    TextButton(onClick = { confirmRemove = true }) { Text("Rimuovi le chiavi") }
                }
            }
        }
    }

    cloud.estimate?.let { e ->
        AlertDialog(
            onDismissRequest = { vm.dismissPrepare() },
            title = { Text("Preparare le battute?") },
            text = {
                Text(
                    if (e.lines == 0) {
                        "Tutte le battute degli altri personaggi sono già pronte (${e.alreadyCached}): non serve generare nulla."
                    } else {
                        "Verranno generate ${e.lines} battute, circa ${e.characters} caratteri, con ${cloud.active.label}. " +
                            "I caratteri generati contano nel tuo piano o nei tuoi crediti. " +
                            "Le ${e.alreadyCached} già pronte non si pagano di nuovo."
                    }
                )
            },
            confirmButton = {
                if (e.lines == 0) {
                    TextButton(onClick = { vm.dismissPrepare() }) { Text("Ok") }
                } else {
                    TextButton(onClick = { vm.startPrepare() }) { Text("Genera") }
                }
            },
            dismissButton = {
                if (e.lines > 0) TextButton(onClick = { vm.dismissPrepare() }) { Text("Annulla") }
            }
        )
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Togliere le chiavi?") },
            text = { Text("Il file di configurazione verrà cancellato dal telefono e l'app userà le voci del telefono. L'audio già generato resta finché non lo svuoti.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.removeTtsConfig()
                    confirmRemove = false
                }) { Text("Rimuovi") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Annulla") } }
        )
    }
}
