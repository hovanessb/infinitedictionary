package com.hb.infinitedictionary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the assistant was asked to do. */
sealed interface AssistantRequest {
    data class AboutWord(val word: String) : AssistantRequest
    data class Explain(val sentence: String) : AssistantRequest
    data class FindWord(val description: String) : AssistantRequest
}

private data class Line(val fromGemma: Boolean, val text: String)

private sealed interface State {
    data object Loading : State
    data object NoModel : State
    data object Ready : State
    data object Thinking : State
}

/**
 * A conversation with Gemma, grounded in dictionary entries. It lives only on this screen: closing it discards it.
 */
@Composable
fun AssistantScreen(request: AssistantRequest, dictionary: Dictionary, onOpenWord: (String) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val lines = remember { mutableStateListOf<Line>() }
    val sources = remember { mutableStateListOf<String>() }
    var state by remember { mutableStateOf<State>(State.Loading) }
    var chat by remember { mutableStateOf<GemmaAssistant.Chat?>(null) }
    val guard = remember {
        ReplyGuard.decode(context.assets.open(ReplyGuard.ASSET).bufferedReader().use { it.readText() })
    }

    suspend fun send(shown: String, prompt: String) {
        lines += Line(false, shown)
        if (guard.blocks(shown)) {
            lines += Line(true, resources.getString(R.string.assistant_declined))
            return
        }
        state = State.Thinking
        val reply = withContext(Dispatchers.IO) {
            runCatching { chat!!.ask(prompt) }.getOrElse { resources.getString(R.string.assistant_too_long) }
        }
        lines += Line(true, if (guard.blocks(reply)) resources.getString(R.string.assistant_declined) else reply)
        state = State.Ready
    }

    LaunchedEffect(request) {
        val assistant = withContext(Dispatchers.IO) { GemmaAssistant.get(context) }
        if (assistant == null) {
            state = State.NoModel
            return@LaunchedEffect
        }
        chat = withContext(Dispatchers.IO) { assistant.chat() }
        state = State.Ready
        when (request) {
            is AssistantRequest.AboutWord -> {
                val entry = withContext(Dispatchers.IO) { dictionary.lookup(request.word) } ?: return@LaunchedEffect
                sources += entry.word
                val question = resources.getString(R.string.assistant_first_question, entry.word)
                send(question, Grounding.aboutWord(entry, question, emptyList()))
            }
            is AssistantRequest.Explain -> {
                val entries = withContext(Dispatchers.IO) { SentenceAnalysis.of(request.sentence, dictionary) }
                sources += entries.map { it.word }
                send(request.sentence, Grounding.explainSentence(request.sentence, entries))
            }
            is AssistantRequest.FindWord -> {
                val candidates = withContext(Dispatchers.IO) {
                    val byMeaning = runCatching {
                        SemanticSearch.get(context)?.search(request.description, 20)?.map { it.first }?.let(dictionary::summariesOf)
                    }.getOrNull().orEmpty()
                    val found = dictionary.search(request.description)
                    (byMeaning + found.meanings + found.words).distinctBy { it.word }.take(30)
                }
                sources += candidates.map { it.word }
                send(request.description, Grounding.findWord(request.description, candidates))
            }
        }
    }
    DisposableEffect(Unit) { onDispose { chat?.close() } }

    Column(Modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.assistant_title),
            Modifier.padding(start = 22.dp, top = 24.dp, end = 22.dp),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (sources.isNotEmpty()) Sources(sources, onOpenWord)
        val listState = rememberLazyListState()
        LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.animateScrollToItem(lines.lastIndex) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
            items(lines) { ChatLine(it, onOpenWord) }
            item { StatusLine(state) }
        }
        if (state == State.Ready || state == State.Thinking) {
            FollowUp(enabled = state == State.Ready) { text ->
                scope.launch {
                    val more = withContext(Dispatchers.IO) {
                        val except = (request as? AssistantRequest.AboutWord)?.word.orEmpty()
                        SentenceAnalysis.mentioned(text, except, dictionary).filter { it.word !in sources }
                    }
                    sources += more.map { it.word }
                    val extra = if (more.isEmpty()) "" else
                        "More dictionary entries:\n" + more.joinToString("\n") { Grounding.describe(it, 1500) } + "\n"
                    send(text, extra + "Question: $text")
                }
            }
        }
    }
}

@Composable
private fun Sources(words: List<String>, onOpenWord: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.assistant_sources), Modifier.padding(vertical = 8.dp),
             style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        words.take(20).forEach { word ->
            Text(
                word,
                Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) { onOpenWord(word) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun ChatLine(line: Line, onOpenWord: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp)) {
        Text(
            stringResource(if (line.fromGemma) R.string.assistant_gemma else R.string.assistant_you),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        LinkedText(line.text, MaterialTheme.typography.bodyLarge, colors.onBackground, onOpenWord)
    }
}

@Composable
private fun StatusLine(state: State) {
    val text = when (state) {
        State.Loading -> stringResource(R.string.assistant_loading)
        State.Thinking -> stringResource(R.string.assistant_thinking)
        State.NoModel -> stringResource(R.string.assistant_no_model, GemmaAssistant.TPU_MODEL ?: GemmaAssistant.CPU_MODEL)
        State.Ready -> return
    }
    Text(text, Modifier.padding(22.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun FollowUp(enabled: Boolean, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    fun submit() { if (text.isNotBlank() && enabled) { onSend(text.trim()); text = "" } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.onSurface),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { submit() }),
            decorationBox = { field ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 50.dp).background(colors.surface, RoundedCornerShape(6.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) Text(stringResource(R.string.assistant_follow_up), style = MaterialTheme.typography.bodyLarge,
                                             color = colors.onSurfaceVariant)
                    field()
                }
            },
        )
        TextButton(onClick = { submit() }, enabled = enabled) { Text(stringResource(R.string.assistant_send)) }
    }
}
