package com.hb.infinitedictionary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

private val shelfOrder = listOf("noun", "verb", "adjective", "adverb", "pronoun", "preposition", "conjunction", "interjection")

@Composable
fun HomeScreen(wordCount: Long, log: ReadingLog, onAssist: (AssistantRequest) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var showLicenses by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
        Text(
            stringResource(R.string.home_title),
            Modifier.padding(top = 56.dp),
            style = type.displayLarge,
            color = colors.onBackground,
        )
        Row(Modifier.padding(top = 28.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            shelfOrder.forEach {
                Box(Modifier.width(22.dp).height(112.dp).background(clothFor(it), RoundedCornerShape(3.dp)))
            }
        }
        Text(
            stringResource(R.string.home_note, "%,d".format(wordCount)),
            Modifier.padding(top = 22.dp),
            style = type.bodyLarge,
            color = colors.onSurfaceVariant,
        )
        if (GEMMA_FEATURES) AskGemma(onAssist)
        ReadingCounts(log)
        TextButton(onClick = { showLicenses = !showLicenses }, Modifier.padding(top = 20.dp)) {
            Text(stringResource(R.string.credits), style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        if (showLicenses) Licenses()
    }
}

@Composable
private fun Licenses() {
    val context = LocalContext.current
    val text = remember {
        listOf("wiktionary-license.txt", "wordnet-license.txt", "webster-license.txt", "magpie-license.txt", "gentium-license.txt").joinToString("\n\n") { name ->
            context.assets.open(name).bufferedReader().use { it.readText() }
        }
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground)
}

/** Today's counts, and earlier days on request. */
@Composable
private fun ReadingCounts(log: ReadingLog) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var version by remember { mutableIntStateOf(0) }
    val history by produceState(emptyList<DayCounts>(), version) { value = withContext(Dispatchers.IO) { log.history() } }
    var confirmReset by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val today = todayFrom(history)
    var showHistory by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(top = 28.dp)) {
        Text(stringResource(R.string.today), Modifier.semantics { heading() }, style = type.headlineMedium, color = colors.onBackground)
        val counts = listOf(
            today.words to stringResource(R.string.words_looked_up),
            today.definitions to stringResource(R.string.definitions_cleared),
            today.derivations to stringResource(R.string.derivations_read),
        )
        if (LocalNarrow.current) {
            // One count per line: three columns leave too little room for the labels on a narrow phone.
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                counts.forEach { (value, label) -> CountLine(value, label) }
            }
        } else {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                counts.forEach { (value, label) -> Count(value, label) }
            }
        }
        OutlinedButton(onClick = { confirmReset = true }, Modifier.padding(top = 12.dp).heightIn(min = 44.dp),
                       shape = RoundedCornerShape(6.dp)) {
            Text(stringResource(R.string.reset_counts), style = type.bodyMedium)
        }
        if (confirmReset) {
            AlertDialog(
                onDismissRequest = { confirmReset = false },
                title = { Text(stringResource(R.string.reset_counts_title)) },
                text = { Text(stringResource(R.string.reset_counts_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmReset = false
                        scope.launch { withContext(Dispatchers.IO) { log.reset() }; version++ }
                    }) { Text(stringResource(R.string.reset)) }
                },
                dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        val earlier = history.filter { it.day != today.day }
        if (earlier.isNotEmpty()) {
            TextButton(onClick = { showHistory = !showHistory }) {
                Text(stringResource(if (showHistory) R.string.hide_history else R.string.show_history), style = type.bodySmall)
            }
            if (showHistory) {
                val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                earlier.forEach {
                    Text(
                        stringResource(R.string.history_row, it.day.format(format), it.words, it.definitions, it.derivations),
                        Modifier.padding(vertical = 3.dp),
                        style = type.bodyMedium,
                        color = colors.onBackground,
                    )
                }
            }
        }
    }
}

private fun todayFrom(history: List<DayCounts>): DayCounts {
    val day = java.time.LocalDate.now()
    return history.firstOrNull { it.day == day } ?: DayCounts(day)
}

@Composable
private fun CountLine(value: Int, label: String) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text("%,d".format(value), Modifier.widthIn(min = 56.dp).alignByBaseline(),
             style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        Text(label, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyLarge,
             color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Count(value: Int, label: String) {
    Column {
        Text("%,d".format(value), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The two Gemma features that start from your own words rather than from an entry. */
@Composable
private fun AskGemma(onAssist: (AssistantRequest) -> Unit) {
    var asking by remember { mutableStateOf<Boolean?>(null) }  // true: explain a sentence, false: find a word
    var text by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 28.dp)) {
        Text(stringResource(R.string.assistant_title), Modifier.semantics { heading() },
             style = MaterialTheme.typography.headlineMedium, color = colors.onBackground)
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(true to R.string.explain_sentence, false to R.string.find_word).forEach { (explain, label) ->
                Button(
                    onClick = { text = ""; asking = explain },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.onBackground, contentColor = colors.background),
                ) { Text(stringResource(label), style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
    val mode = asking ?: return
    AlertDialog(
        onDismissRequest = { asking = null },
        title = { Text(stringResource(if (mode) R.string.explain_sentence else R.string.find_word)) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                placeholder = { Text(stringResource(if (mode) R.string.explain_hint else R.string.find_hint)) },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                asking = null
                onAssist(if (mode) AssistantRequest.Explain(text.trim()) else AssistantRequest.FindWord(text.trim()))
            }) { Text(stringResource(R.string.assistant_send)) }
        },
        dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(R.string.cancel)) } },
    )
}
