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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private sealed interface Loaded {
    data object Waiting : Loaded
    data object Missing : Loaded
    data class Ready(val dictionary: Dictionary) : Loaded
}

@Composable
fun DictionaryScreen() {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var loaded by remember { mutableStateOf<Loaded>(Loaded.Waiting) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var entry by remember { mutableStateOf<Entry?>(null) }

    LaunchedEffect(Unit) {
        loaded = withContext(Dispatchers.IO) { Dictionary.get(context)?.let { Loaded.Ready(it) } ?: Loaded.Missing }
    }
    val dictionary = (loaded as? Loaded.Ready)?.dictionary

    LaunchedEffect(query, dictionary) {
        if (dictionary == null) return@LaunchedEffect
        if (query.isNotBlank()) delay(120) // wait for a pause in typing
        val found = withContext(Dispatchers.IO) { dictionary.search(query) }
        results = found.takeIf { query.isNotBlank() }
    }
    LaunchedEffect(selected, dictionary) {
        entry = if (dictionary == null) null else selected?.let { withContext(Dispatchers.IO) { dictionary.lookup(it) } }
    }
    BackHandler(enabled = selected != null || query.isNotEmpty()) {
        if (selected != null) selected = null else query = ""
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val shown = results
            when {
                loaded == Loaded.Missing -> MissingDictionary()
                dictionary == null -> Unit
                selected != null -> entry?.let { EntryScreen(it) }
                query.isBlank() -> HomeScreen(dictionary.wordCount)
                shown != null -> ResultsScreen(shown) {
                    selected = it
                    focus.clearFocus() // put the keyboard away so the whole entry shows
                }
            }
        }
        if (dictionary != null) {
            SearchBar(query) {
                query = it
                selected = null
            }
        }
    }
}

@Composable
private fun MissingDictionary() {
    val path = Dictionary.file(LocalContext.current).path
    Text(
        stringResource(R.string.dictionary_missing, path),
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
                    Text(stringResource(R.string.search_label), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                }
                field()
            }
        },
    )
}
