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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

private val shelfOrder = listOf("noun", "verb", "adjective", "adverb", "pronoun", "preposition", "conjunction", "interjection")

@Composable
fun HomeScreen(wordCount: Long) {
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
        listOf("wiktionary-license.txt", "wordnet-license.txt", "gentium-license.txt").joinToString("\n\n") { name ->
            context.assets.open(name).bufferedReader().use { it.readText() }
        }
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground)
}
