package it.tuoprogetto.copione

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val vm: RehearsalViewModel = viewModel()
                val state by vm.state.collectAsState()
                var showVoices by rememberSaveable { mutableStateOf(false) }

                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        when {
                            state.script == null -> ImportScreen(state, vm::loadPdf)
                            state.myCharacter == null -> CharacterScreen(state, vm)
                            showVoices -> VoicesScreen(state, vm) { showVoices = false }
                            else -> RehearsalScreen(state, vm) { showVoices = true }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 1. Importa PDF

@Composable
fun ImportScreen(state: UiState, onPdfPicked: (Uri) -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPdfPicked(uri)
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Impara il copione", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Carica il PDF del copione (formato PERSONAGGIO: battuta).",
            modifier = Modifier.padding(vertical = 16.dp)
        )
        if (state.loading) {
            CircularProgressIndicator()
        } else {
            Button(onClick = { picker.launch(arrayOf("application/pdf")) }) {
                Text("Scegli PDF")
            }
        }
        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 16.dp))
        }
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
        Text("Chi sei?", style = MaterialTheme.typography.headlineSmall)
        val scenesInfo = if (script.scenes.size > 1) " e ${script.scenes.size} scene" else ""
        Text(
            "Trovati ${characters.size} personaggi, ${script.lines.size} righe$scenesInfo.",
            modifier = Modifier.padding(vertical = 8.dp)
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(characters) { _, name ->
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
        TextButton(onClick = vm::closeScript) { Text("Carica un altro PDF") }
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

@Composable
fun RehearsalScreen(state: UiState, vm: RehearsalViewModel, onOpenVoices: () -> Unit) {
    val script = state.script ?: return
    val listState = rememberLazyListState()
    var showScenes by rememberSaveable { mutableStateOf(false) }

    val rows = remember(script, state.selectedScenes) { buildRows(script, state.selectedScenes) }

    // Tengo la battuta corrente in vista
    LaunchedEffect(state.currentIndex, rows) {
        val pos = rows.indexOfFirst { it is ScriptRow.Line && it.index == state.currentIndex }
        if (pos >= 0) listState.animateScrollToItem(pos)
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

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Sei: ${state.myCharacter}", fontWeight = FontWeight.Bold)
            TextButton(onClick = vm::changeCharacter) { Text("Cambia") }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (script.scenes.size > 1) {
                OutlinedButton(onClick = { showScenes = true }, modifier = Modifier.weight(1f)) {
                    Text("Scene (${state.selectedScenes.size}/${script.scenes.size})")
                }
            }
            OutlinedButton(onClick = onOpenVoices, modifier = Modifier.weight(1f)) {
                Text("Voci")
            }
        }
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Switch(checked = state.hideMine, onCheckedChange = vm::setHideMine)
            Text("  Nascondi le mie battute")
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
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
                        val hidden = state.hideMine && isMine &&
                            i >= state.currentIndex && !(isCurrent && state.hintShown)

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
                                text = lineText(line, hidden),
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }

        // Comandi
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            if (state.waitingForMe) {
                Text("Tocca a te!", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::userFinished, modifier = Modifier.weight(1f)) {
                        Text("Fatto, avanti")
                    }
                    OutlinedButton(onClick = vm::showHint, modifier = Modifier.weight(1f)) {
                        Text("Suggerimento")
                    }
                }
            }
            if (state.playing) {
                OutlinedButton(onClick = vm::pause, modifier = Modifier.fillMaxWidth()) { Text("Pausa") }
            } else {
                Button(onClick = vm::start, modifier = Modifier.fillMaxWidth()) {
                    Text("Avvia / riprendi la prova")
                }
            }
        }
    }
}

private fun lineText(line: ScriptLine, hidden: Boolean): AnnotatedString = buildAnnotatedString {
    if (line.character != null) {
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.character + ": ") }
    }
    if (hidden) {
        append("••••••••  (la tua battuta)")
        return@buildAnnotatedString
    }
    line.segments.forEachIndexed { idx, seg ->
        if (idx > 0) append(" ")
        when (seg) {
            is Segment.Speech -> append(seg.text)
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

// ---------------------------------------------------------------- 5. Voci dei personaggi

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
            "Donna e Uomo regolano il tono della voce. Se il telefono ha più voci italiane " +
                "puoi anche sceglierne una: premi Ascolta per sentire come suona.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(vertical = 8.dp)
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

            // Se il telefono ha una sola voce italiana non c'è niente da scegliere
            if (state.voiceOptions.size > 1) {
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
private fun ChoiceButton(text: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick) { Text(text) }
    }
}
