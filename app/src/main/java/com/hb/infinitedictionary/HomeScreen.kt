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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

private val shelfOrder = listOf("noun", "verb", "adjective", "adverb", "pronoun", "preposition", "conjunction", "interjection")

@Composable
fun HomeScreen(
    wordCount: Long, log: ReadingLog, level: Level, onLevel: (Level) -> Unit, onOpen: (String) -> Unit,
    onAssist: (AssistantRequest) -> Unit,
    encyclopedia: Encyclopedia? = null,
    onArticle: (Long) -> Unit = {},
) {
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
        if (encyclopedia != null) ArticleSearch(encyclopedia, onArticle)
        LevelPicker(level, onLevel)
        if (GEMMA_FEATURES) AskGemma(onAssist)
        ReadingCounts(log, onOpen)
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
        listOf("wiktionary-license.txt", "wordnet-license.txt", "webster-license.txt", "magpie-license.txt", "wikipedia-license.txt", "gentium-license.txt").joinToString("\n\n") { name ->
            context.assets.open(name).bufferedReader().use { it.readText() }
        }
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground)
}

/** Today's counts, and earlier days on request. */
@Composable
private fun ReadingCounts(log: ReadingLog, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var version by remember { mutableIntStateOf(0) }
    val history by produceState(emptyList<DayCounts>(), version) { value = withContext(Dispatchers.IO) { log.history() } }
    var confirmReset by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val today = todayFrom(history)
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }  // the count whose words are listed
    Column(Modifier.padding(top = 28.dp)) {
        Text(stringResource(R.string.today), Modifier.semantics { heading() }, style = type.headlineMedium, color = colors.onBackground)
        val counts = listOf(
            Triple(null, today.words, stringResource(R.string.words_looked_up)),
            Triple(Mark.DEFINITION, today.definitions, stringResource(R.string.definitions_cleared)),
            Triple(Mark.DERIVATION, today.derivations, stringResource(R.string.derivations_read)),
        )
        // Tapping a count lists its words; tapping one of those opens it again.
        fun toggle(mark: Mark?) { val k = mark?.name ?: "LOOKED_UP"; opened = if (opened == k) null else k }
        val openMark = Mark.entries.firstOrNull { it.name == opened }
        if (LocalNarrow.current) {
            // One count per line: three columns leave too little room for the labels on a narrow phone.
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                counts.forEach { (mark, value, label) -> CountLine(value, label) { toggle(mark) } }
            }
        } else {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                counts.forEach { (mark, value, label) -> Count(value, label) { toggle(mark) } }
            }
        }
        if (opened != null) DayWords(log, today.day, openMark, version, onOpen)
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
                var openDay by rememberSaveable { mutableStateOf<String?>(null) }
                earlier.forEach {
                    Text(
                        stringResource(R.string.history_row, it.day.format(format), it.words, it.definitions, it.derivations),
                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            openDay = if (openDay == it.day.toString()) null else it.day.toString()
                        }.padding(vertical = 8.dp),
                        style = type.bodyMedium,
                        color = colors.onBackground,
                    )
                    if (openDay == it.day.toString()) {
                        listOf(null to R.string.words_looked_up, Mark.DEFINITION to R.string.definitions_cleared,
                               Mark.DERIVATION to R.string.derivations_read).forEach { (mark, label) ->
                            Text(stringResource(label), Modifier.padding(top = 4.dp), style = type.bodySmall, color = colors.onSurfaceVariant)
                            DayWords(log, it.day, mark, version, onOpen)
                        }
                    }
                }
            }
        }
    }
}

private fun todayFrom(history: List<DayCounts>): DayCounts {
    val day = java.time.LocalDate.now()
    return history.firstOrNull { it.day == day } ?: DayCounts(day)
}

/** Kids, High school or College: how many meanings each entry shows. */
@Composable
private fun LevelPicker(level: Level, onLevel: (Level) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 28.dp)) {
        Text(stringResource(R.string.level_title), Modifier.semantics { heading() },
             style = MaterialTheme.typography.headlineMedium, color = colors.onBackground)
        FlowRow(Modifier.padding(top = 8.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Level.entries.forEach {
                FilterChip(
                    selected = it == level,
                    onClick = { onLevel(it) },
                    label = { Text(stringResource(it.label), style = MaterialTheme.typography.bodyLarge) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        Text(stringResource(level.about), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium,
             color = colors.onSurfaceVariant)
    }
}

/** The words behind one count on one day, each a link back to its entry. */
@Composable
private fun DayWords(log: ReadingLog, day: java.time.LocalDate, mark: Mark?, version: Int, onOpen: (String) -> Unit) {
    val words by produceState(emptyList<String>(), day, mark, version) {
        value = withContext(Dispatchers.IO) { log.words(day, mark) }
    }
    if (words.isEmpty()) {
        Text(stringResource(R.string.no_words_yet), Modifier.padding(vertical = 6.dp),
             style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    FlowRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        words.forEach { word ->
            TextButton(onClick = { onOpen(word) }, Modifier.heightIn(min = 44.dp)) {
                Text(word, style = MaterialTheme.typography.bodyLarge, textDecoration = TextDecoration.Underline)
            }
        }
    }
}

@Composable
private fun CountLine(value: Int, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        Text("%,d".format(value), Modifier.widthIn(min = 56.dp),
             style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        Text(label, style = MaterialTheme.typography.bodyLarge,
             color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Count(value: Int, label: String, onClick: () -> Unit) {
    Column(Modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp)) {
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

/** Search the encyclopedia by subject; results open the article. */
@Composable
private fun ArticleSearch(encyclopedia: Encyclopedia, onArticle: (Long) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var text by rememberSaveable { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<ArticleSummary>()) }
    LaunchedEffect(text) {
        if (text.isBlank()) { found = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(150) // wait for a pause in typing
        found = withContext(Dispatchers.IO) { runCatching { encyclopedia.search(text, 10) }.getOrDefault(emptyList()) }
    }
    Column(Modifier.padding(top = 24.dp)) {
        Text(stringResource(R.string.search_articles), style = type.headlineMedium, color = colors.onBackground)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            placeholder = { Text(stringResource(R.string.search_articles_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            shape = RoundedCornerShape(6.dp),
        )
        if (text.isNotBlank() && found.isEmpty()) {
            Text(stringResource(R.string.no_results), Modifier.padding(top = 8.dp), style = type.bodyMedium, color = colors.onSurfaceVariant)
        }
        found.forEach { article ->
            Column(
                Modifier.fillMaxWidth()
                    .clickable { onArticle(article.id) }
                    .padding(vertical = 10.dp),
            ) {
                Text(article.title, style = type.titleLarge, color = colors.onBackground)
                if (article.lead.isNotEmpty()) {
                    Text(article.lead, style = type.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2,
                         overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
    }
}
