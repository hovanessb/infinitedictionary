package com.hb.infinitedictionary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.widget.Toast
import kotlinx.coroutines.withContext

private sealed interface Loaded {
    data object Waiting : Loaded
    data object Missing : Loaded
    data object Damaged : Loaded
    data class Ready(val dictionary: Dictionary) : Loaded
}

@Composable
fun DictionaryScreen() {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var loaded by remember { mutableStateOf<Loaded>(Loaded.Waiting) }
    var query by rememberSaveable { mutableStateOf("") }
    var trail by rememberSaveable(stateSaver = listSaver<Trail, String>({ it.words }, { Trail(it) })) {
        mutableStateOf(Trail())
    }
    val selected = trail.current
    val scope = rememberCoroutineScope()
    val log = remember { ReadingLog.get(context) }
    var level by remember { mutableStateOf(Level.load(context)) }
    val resources = LocalResources.current
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var entry by remember { mutableStateOf<Entry?>(null) }
    var assistant by remember { mutableStateOf<AssistantRequest?>(null) }
    var encyclopedia by remember { mutableStateOf<Encyclopedia?>(null) }
    var wordArticle by remember { mutableStateOf<ArticleSummary?>(null) }
    // Articles opened, newest last; Back returns through them.
    var articles by rememberSaveable { mutableStateOf(listOf<Long>()) }
    var article by remember { mutableStateOf<Article?>(null) }

    LaunchedEffect(Unit) {
        loaded = withContext(Dispatchers.IO) {
            try {
                encyclopedia = Encyclopedia.get(context)
                Dictionary.get(context)?.let { Loaded.Ready(it) } ?: Loaded.Missing
            } catch (_: DamagedDictionary) {
                Loaded.Damaged
            }
        }
    }
    val dictionary = (loaded as? Loaded.Ready)?.dictionary

    LaunchedEffect(query, dictionary) {
        if (dictionary == null) return@LaunchedEffect
        if (query.isNotBlank()) delay(120) // wait for a pause in typing
        val found = withContext(Dispatchers.IO) { dictionary.search(query) }
        val withArticles = encyclopedia?.takeIf { query.isNotBlank() }?.let { e ->
            found.copy(articles = withContext(Dispatchers.IO) { runCatching { e.search(query) }.getOrDefault(emptyList()) })
        } ?: found
        results = withArticles.takeIf { query.isNotBlank() }
        // Several words read as a description: also look for meanings close to it, once the user pauses.
        if (query.trim().split(Regex("\\s+")).size >= 2) {
            val close = withContext(Dispatchers.IO) {
                runCatching {
                    SemanticSearch.get(context)?.search(query, 15)?.map { it.first }?.let(dictionary::summariesOf)
                }.getOrNull().orEmpty()
            }
            if (close.isNotEmpty()) results = withArticles.copy(close = close.distinctBy { it.word + it.gloss })
        }
    }
    // Opening a word, however it was reached (results, a tapped word, a breadcrumb, a count), puts the keyboard away.
    // Before Android 9, clearing focus hands it straight back to the first focusable view (the search field), and
    // the keyboard reopens. So focus moves to an invisible spot instead, and the input method is told to hide.
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val parking = remember { FocusRequester() }
    fun putKeyboardAway() {
        runCatching { parking.requestFocus() }.onFailure { focus.clearFocus(force = true) }
        keyboard?.hide()
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0)
    }
    LaunchedEffect(selected) {
        if (selected != null) putKeyboardAway()
    }
    LaunchedEffect(selected, dictionary) {
        entry = if (dictionary == null) null else selected?.let {
            withContext(Dispatchers.IO) { dictionary.lookup(it)?.also { found -> log.wordLookedUp(found.word) } }
        }
        wordArticle = entry?.let { e -> encyclopedia?.let { withContext(Dispatchers.IO) { runCatching { it.forWord(e.word) }.getOrNull() } } }
    }
    LaunchedEffect(articles.lastOrNull(), encyclopedia) {
        val id = articles.lastOrNull()
        article = if (id == null) null else encyclopedia?.let { withContext(Dispatchers.IO) { runCatching { it.article(id) }.getOrNull() } }
        if (id != null) putKeyboardAway()
    }
    BackHandler(enabled = articles.isNotEmpty() || assistant != null || selected != null || query.isNotEmpty()) {
        when {
            articles.isNotEmpty() -> articles = articles.dropLast(1)
            assistant != null -> assistant = null
            selected != null -> trail = trail.back()
            else -> query = ""
        }
    }
    val actions = EntryActions(
        onWord = { tapped ->
            scope.launch {
                val found = dictionary?.let { d -> withContext(Dispatchers.IO) { d.resolve(tapped) } }
                if (found != null) trail = trail.follow(found)
                else Toast.makeText(context, resources.getString(R.string.no_entry_for, tapped), Toast.LENGTH_SHORT).show()
            }
        },
        onCrumb = { trail = trail.jumpTo(it) },
        isMarked = { kind, key -> log.isMarked(kind, key) },
        onMark = { kind, key, on -> scope.launch(Dispatchers.IO) { log.mark(kind, key, on) } },
        onAsk = { assistant = AssistantRequest.AboutWord(it) },
        level = level,
        article = wordArticle,
        onArticle = { articles = articles + it },
    )

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Box(Modifier.size(0.dp).focusRequester(parking).focusable())
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val shown = results
            when {
                loaded == Loaded.Missing -> MissingDictionary(R.string.dictionary_missing)
                loaded == Loaded.Damaged -> MissingDictionary(R.string.dictionary_damaged)
                dictionary == null -> Unit
                articles.isNotEmpty() -> article?.let { a ->
                    encyclopedia?.let { e -> ArticleScreen(a, e) { articles = articles + it } }
                }
                assistant != null -> AssistantScreen(assistant!!, dictionary) { word ->
                    assistant = null
                    trail = trail.start(word)
                }
                selected != null -> entry?.let { EntryScreen(it, trail, actions) }
                query.isBlank() -> HomeScreen(dictionary.wordCount, log, level, onLevel = {
                    level = it
                    Level.save(context, it)
                }, onOpen = { trail = trail.start(it) }, onAssist = { assistant = it }, encyclopedia = encyclopedia,
                    onArticle = { articles = articles + it })
                shown != null -> ResultsScreen(query, shown, onAssist = { assistant = it }, onArticle = { articles = articles + it }) {
                    trail = trail.start(it)
                    putKeyboardAway() // so the whole entry shows
                }
            }
        }
        if (dictionary != null) {
            SearchBar(query) {
                query = it
                trail = Trail()
                assistant = null
                articles = emptyList()
            }
        }
    }
}

@Composable
private fun MissingDictionary(message: Int) {
    val path = Dictionary.file(LocalContext.current).path
    Text(
        stringResource(message, path),
        Modifier.padding(22.dp),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onBackground,
    )
}

@Composable
private fun SearchBar(query: String, onChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    BasicTextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.onSurface),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        decorationBox = { field ->
            Box(
                Modifier.fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .background(colors.surface, RoundedCornerShape(6.dp))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(stringResource(R.string.search_label), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant,
                         maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                field()
            }
        },
    )
}
