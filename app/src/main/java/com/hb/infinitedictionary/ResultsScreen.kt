package com.hb.infinitedictionary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun ResultsScreen(
    query: String, results: SearchResults, onAssist: (AssistantRequest) -> Unit, onArticle: (Long) -> Unit = {},
    onOpen: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val manyWords = GEMMA_FEATURES && query.trim().split(Regex("\\s+")).size >= 3
    LazyColumn(Modifier.fillMaxSize()) {
        if (manyWords) {
            item {
                Row(Modifier.padding(horizontal = 12.dp)) {
                    androidx.compose.material3.TextButton(onClick = { onAssist(AssistantRequest.Explain(query.trim())) }) {
                        Text(stringResource(R.string.explain_sentence), style = type.bodyMedium)
                    }
                    androidx.compose.material3.TextButton(onClick = { onAssist(AssistantRequest.FindWord(query.trim())) }) {
                        Text(stringResource(R.string.find_word), style = type.bodyMedium)
                    }
                }
            }
        }
        if (results.close.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.close_in_meaning),
                    Modifier.padding(start = 22.dp, top = 12.dp, bottom = 4.dp),
                    style = type.headlineMedium,
                    color = colors.onBackground,
                )
            }
            items(results.close, key = { "c" + it.word + it.gloss.hashCode() }) { ResultRow(it, onOpen) }
        }
        if (results.words.isEmpty() && results.meanings.isEmpty() && results.close.isEmpty() && results.articles.isEmpty()) {
            item { Text(stringResource(R.string.no_results), Modifier.padding(22.dp), style = type.bodyLarge, color = colors.onBackground) }
        }
        items(results.words, key = { "w" + it.word }) { ResultRow(it, onOpen) }
        if (results.articles.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.in_encyclopedia),
                    Modifier.padding(start = 22.dp, top = 24.dp, bottom = 4.dp),
                    style = type.headlineMedium,
                    color = colors.onBackground,
                )
            }
            items(results.articles, key = { "a" + it.id }) { ArticleRow(it, onArticle) }
        }
        if (results.meanings.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.in_definitions),
                    Modifier.padding(start = 22.dp, top = 24.dp, bottom = 4.dp),
                    style = type.headlineMedium,
                    color = colors.onBackground,
                )
            }
            items(results.meanings) { ResultRow(it, onOpen) }
        }
    }
}

@Composable
private fun ResultRow(word: WordSummary, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Row(
        Modifier.fillMaxWidth().clickable { onOpen(word.word) }.padding(horizontal = 22.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(word.word, style = type.titleLarge, color = colors.onBackground)
            Text(word.partsOfSpeech.joinToString(), style = type.labelLarge, color = colors.onSurfaceVariant)
            word.gloss.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = type.bodyMedium, color = colors.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            word.partsOfSpeech.take(6).forEach { pos ->
                Box(Modifier.width(8.dp).height(48.dp).background(clothFor(pos), RoundedCornerShape(2.dp)))
            }
        }
    }
}

@Composable
fun ArticleRow(article: ArticleSummary, onArticle: (Long) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().clickable { onArticle(article.id) }.padding(horizontal = 22.dp, vertical = 10.dp)) {
        Text(article.title, style = type.titleLarge, color = colors.onBackground)
        article.lead.takeIf { it.isNotEmpty() }?.let {
            Text(it, style = type.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
