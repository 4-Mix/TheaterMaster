package it.tuoprogetto.copione

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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

                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        when {
                            state.script == null -> ImportScreen(state, vm::loadPdf)
                            state.myCharacter == null -> CharacterScreen(state, vm)
                            else -> RehearsalScreen(state, vm)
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
        Text(
            "Trovati ${characters.size} personaggi in ${script.lines.size} battute.",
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

@Composable
fun RehearsalScreen(state: UiState, vm: RehearsalViewModel) {
    val script = state.script ?: return
    val listState = rememberLazyListState()

    LaunchedEffect(state.currentIndex) {
        if (script.lines.isNotEmpty()) listState.animateScrollToItem(state.currentIndex)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Sei: ${state.myCharacter}", fontWeight = FontWeight.Bold)
            TextButton(onClick = vm::changeCharacter) { Text("Cambia") }
        }
        Row(
            Modifier.padding(horizontal = 16.dp),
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
            itemsIndexed(script.lines) { i, line ->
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
                    Text(if (state.currentIndex == 0) "Avvia la prova" else "Riprendi da qui")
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
