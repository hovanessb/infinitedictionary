package com.hb.infinitedictionary

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private val Cloth = RoundedCornerShape(4.dp)
private const val SIDE_SPINES_MAX = 4 // beyond this, the spines move to a shelf above the open one
private const val NARROW_SIDE_SPINES_MAX = 2
private const val SYNONYMS_SHOWN = 6

/** What the entry reports back: words tapped, and what was read, for the daily counts. */
class EntryActions(
    val onWord: (String) -> Unit,
    val onCrumb: (Int) -> Unit,
    val isMarked: (Mark, String) -> Boolean,
    val onMark: (Mark, String, Boolean) -> Unit,
    val onAsk: (String) -> Unit,
    val level: Level = Level.COLLEGE,
    /** The encyclopedia article for this word, if there is one. */
    val article: ArticleSummary? = null,
    val onArticle: (Long) -> Unit = {},
)

@Composable
fun EntryScreen(full: Entry, trail: Trail, actions: EntryActions) {
    key(full.word) {
        var showAll by rememberSaveable { mutableStateOf(false) }
        val entry = if (showAll) full else actions.level.view(full)
        val hidden = full.meanings.size - entry.meanings.size
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (trail.words.size > 1) Breadcrumbs(trail, actions.onCrumb)
            Column(Modifier.padding(start = 22.dp, top = 28.dp, end = 22.dp, bottom = 14.dp)) {
                Text(
                    entry.word,
                    Modifier.semantics { heading() },
                    style = if (entry.word.length > 14) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.displayLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                entry.ipa?.let {
                    Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (GEMMA_FEATURES) Button(
                    onClick = { actions.onAsk(entry.word) },
                    modifier = Modifier.padding(top = 12.dp).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                ) {
                    Text(stringResource(R.string.ask_about_word), style = MaterialTheme.typography.bodyLarge)
                }
            }
            Shelf(entry.word, entry.byPartOfSpeech(), actions, wording = showAll || !actions.level.simple)
            if (hidden > 0 || showAll && actions.level != Level.COLLEGE) {
                OutlinedButton(
                    onClick = { showAll = !showAll },
                    modifier = Modifier.padding(start = 22.dp, top = 12.dp).heightIn(min = 44.dp),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        if (showAll) stringResource(R.string.show_fewer, stringResource(actions.level.label))
                        else pluralStringResource(R.plurals.show_all_meanings, full.meanings.size, full.meanings.size),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (entry.usageNotes.isNotEmpty()) UsageNotes(entry.usageNotes, actions.onWord)
            if (entry.examples.isNotEmpty()) InUse(entry.examples, actions.onWord)
            // The etymology always follows every definition.
            Origins(entry.word, entry.orderedEtymologies(), actions)
            if (entry.phrases.isNotEmpty()) Phrases(entry.phrases, actions.onWord)
            actions.article?.let { EncyclopediaCard(it, actions.onArticle) }
            Text(
                stringResource(R.string.plain_notice),
                Modifier.padding(start = 22.dp, end = 22.dp, bottom = 24.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One spine for each part of speech. The open one shows all of its meanings. */
@Composable
private fun Shelf(word: String, groups: List<Pair<String, List<Meaning>>>, actions: EntryActions, wording: Boolean) {
    var open by rememberSaveable { mutableIntStateOf(0) }
    // Spines beside the open part of speech cost width; on a narrow phone keep that for words with few of them.
    if (groups.size <= if (LocalNarrow.current) NARROW_SIDE_SPINES_MAX else SIDE_SPINES_MAX) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp).animateContentSize().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            groups.forEachIndexed { index, (pos, meanings) ->
                if (index == open) {
                    Leaf(word, pos, meanings, actions, wording, Modifier.weight(1f).fillMaxHeight())
                } else {
                    Spine(pos, Modifier.width(48.dp).fillMaxHeight().heightIn(min = 172.dp)) { open = index }
                }
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            groups.forEachIndexed { index, (pos, _) ->
                val height = if (index == open) 132.dp else 112.dp
                Spine(pos, Modifier.width(48.dp).height(height)) { open = index }
            }
        }
        val (pos, meanings) = groups[open.coerceIn(groups.indices)]
        Leaf(word, pos, meanings, actions, wording, Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp).animateContentSize())
    }
}

@Composable
private fun Spine(pos: String, modifier: Modifier, onOpen: () -> Unit) {
    Box(
        modifier.clip(Cloth).background(clothFor(pos)).clickable(role = Role.Tab, onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            pos,
            Modifier.requiredWidth(150.dp).rotate(90f),
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun Leaf(word: String, pos: String, meanings: List<Meaning>, actions: EntryActions, wording: Boolean, modifier: Modifier) {
    Column(modifier.heightIn(min = 172.dp).background(clothFor(pos), Cloth).padding(16.dp)) {
        Text(pos, Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.85f))
        meanings.forEachIndexed { index, meaning ->
            MeaningRow(if (meanings.size > 1) "${index + 1}." else null, meaning, ReadingLog.definitionKey(word, meaning), actions, wording)
        }
    }
}

/** The plain definition first; the dictionaries' own wording is one tap away. */
@Composable
private fun MeaningRow(number: String?, meaning: Meaning, markKey: String, actions: EntryActions, wording: Boolean) {
    val onWord = actions.onWord
    val type = MaterialTheme.typography
    val faded = Color.White.copy(alpha = 0.82f)
    var showSources by rememberSaveable(meaning.definition) { mutableStateOf(false) }
    // Kids see the plain definition alone; without one, the first dictionary's wording stands in.
    val hidden = when {
        !wording -> emptyList()
        meaning.plain != null -> meaning.sources
        else -> meaning.sources.drop(1)
    }
    Row(Modifier.padding(bottom = 12.dp)) {
        if (number != null) Text(number, Modifier.width(28.dp), style = type.bodyLarge, color = Color.White)
        Column(Modifier.weight(1f)) {
            meaning.labels?.let { Text(it, style = type.labelLarge, color = faded) }
            LinkedText(meaning.plain ?: meaning.definition, type.bodyLarge, Color.White, onWord)
            meaning.example?.let { LinkedText(it, type.labelLarge, faded, onWord, Modifier.padding(top = 2.dp)) }
            if (meaning.synonyms.isNotEmpty()) {
                Text(
                    stringResource(R.string.synonyms, meaning.synonyms.take(SYNONYMS_SHOWN).joinToString()),
                    Modifier.padding(top = 2.dp),
                    style = type.bodySmall,
                    color = faded,
                )
            }
            if (hidden.isNotEmpty()) {
                Text(
                    stringResource(if (showSources) R.string.hide_wording else R.string.show_wording),
                    Modifier.padding(top = 4.dp).clickable(role = Role.Button) { showSources = !showSources }.padding(vertical = 6.dp),
                    style = type.bodySmall,
                    color = Color.White,
                )
                if (showSources) {
                    hidden.forEach { source ->
                        Text(stringResource(sourceName(source.source)), style = type.bodySmall, color = faded)
                        LinkedText(source.definition, type.bodyMedium, Color.White, onWord, Modifier.padding(bottom = 4.dp))
                    }
                }
            }
            MarkButton(Mark.DEFINITION, markKey, actions, onLeaf = true)
        }
    }
}

private fun sourceName(source: String) = when (source) {
    "wiktionary" -> R.string.source_wiktionary
    else -> R.string.source_wordnet
}

@Composable
private fun Origins(word: String, etymologies: List<Etymology>, actions: EntryActions) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 24.dp)) {
        Text(
            stringResource(R.string.etymology),
            Modifier.padding(bottom = 10.dp).semantics { heading() },
            style = type.headlineMedium,
            color = colors.onBackground,
        )
        if (etymologies.isEmpty()) {
            Text(stringResource(R.string.etymology_missing), style = type.bodyMedium, color = colors.onSurfaceVariant)
            return@Column
        }
        etymologies.forEachIndexed { index, etymology ->
            if (etymologies.size > 1) Text("${index + 1}.", style = type.titleMedium, color = colors.onBackground)
            etymology.steps.forEachIndexed { i, step -> DescentStep(step, isLast = i == etymology.steps.lastIndex) }
            etymology.text?.let {
                LinkedText(it, type.bodyMedium, colors.onBackground, actions.onWord, Modifier.padding(top = 10.dp, bottom = 16.dp))
            }
        }
        etymologies.map { it.source }.distinct().forEach { source ->
            Text(
                stringResource(if (source == "webster1913") R.string.etymology_source_webster else R.string.etymology_source),
                style = type.bodySmall, color = colors.onSurfaceVariant,
            )
        }
        MarkButton(Mark.DERIVATION, word, actions, onLeaf = false)
    }
}

/** One ancestor, with the line down to the next. Dashed means reconstructed. */
@Composable
private fun DescentStep(step: EtymologyStep, isLast: Boolean) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(
        Modifier.fillMaxWidth()
            .drawBehind {
                val x = 6.dp.toPx()
                val y = 12.dp.toPx()
                val radius = 5.dp.toPx()
                val stroke = 2.dp.toPx()
                if (!isLast) {
                    drawLine(
                        colors.outline, Offset(x, y + radius), Offset(x, size.height + y - radius), stroke,
                        pathEffect = if (step.uncertain) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())) else null,
                    )
                    drawCircle(colors.onSurfaceVariant, radius, Offset(x, y), style = Stroke(stroke))
                } else {
                    drawCircle(colors.onBackground, radius, Offset(x, y))
                }
            }
            .padding(start = 26.dp, bottom = if (isLast) 0.dp else 10.dp),
    ) {
        Text(step.form, style = type.titleMedium, color = colors.onBackground)
        Text(step.note, style = type.bodySmall, color = colors.onSurfaceVariant)
    }
}

/** The words followed to get here. Tap one to go back to it. */
@Composable
private fun Breadcrumbs(trail: Trail, onCrumb: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(Int.MAX_VALUE)).padding(start = 22.dp, end = 22.dp, top = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        trail.words.forEachIndexed { index, word ->
            val current = index == trail.words.lastIndex
            Text(
                word,
                (if (current) Modifier else Modifier.clickable(role = Role.Button) { onCrumb(index) }).padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (current) FontWeight.Bold else FontWeight.Normal),
                color = if (current) colors.onBackground else colors.onSurfaceVariant,
            )
            if (!current) Text("  ›  ", style = MaterialTheme.typography.bodyMedium, color = colors.outline)
        }
    }
}

@Composable
private fun Phrases(phrases: List<String>, onWord: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 24.dp)) {
        Text(
            stringResource(R.string.phrases),
            Modifier.padding(bottom = 6.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onBackground,
        )
        phrases.forEach { phrase ->
            Text(
                phrase,
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onWord(phrase) }.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onBackground,
            )
        }
    }
}

/** Real sentences showing an idiom used figuratively, then literally for contrast. */
@Composable
private fun InUse(examples: List<UsageExample>, onWord: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 24.dp)) {
        Text(stringResource(R.string.in_use), Modifier.padding(bottom = 6.dp).semantics { heading() },
             style = type.headlineMedium, color = colors.onBackground)
        examples.filter { it.figurative }.forEach {
            LinkedText(it.sentence, type.bodyLarge.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                       colors.onBackground, onWord, Modifier.padding(vertical = 4.dp))
        }
        examples.firstOrNull { !it.figurative }?.let {
            Text(stringResource(R.string.used_literally), Modifier.padding(top = 10.dp), style = type.bodySmall,
                 color = colors.onSurfaceVariant)
            LinkedText(it.sentence, type.bodyLarge.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                       colors.onSurfaceVariant, onWord, Modifier.padding(vertical = 4.dp))
        }
        Text(stringResource(R.string.in_use_source), Modifier.padding(top = 6.dp), style = type.bodySmall,
             color = colors.onSurfaceVariant)
    }
}

/** The reader's own record: tap once you have cleared a definition or read a derivation. Tap again to undo. */
@Composable
private fun MarkButton(kind: Mark, key: String, actions: EntryActions, onLeaf: Boolean) {
    var marked by remember(key) { mutableStateOf(actions.isMarked(kind, key)) }
    val ink = if (onLeaf) Color.White else MaterialTheme.colorScheme.onBackground
    val label = when (kind) {
        Mark.DEFINITION -> if (marked) R.string.definition_cleared else R.string.mark_definition_cleared
        Mark.DERIVATION -> if (marked) R.string.derivation_read else R.string.mark_derivation_read
    }
    OutlinedButton(
        onClick = { marked = !marked; actions.onMark(kind, key, marked) },
        modifier = Modifier.padding(top = 8.dp).heightIn(min = 44.dp),
        shape = RoundedCornerShape(6.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ink.copy(alpha = 0.6f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (marked) ink.copy(alpha = 0.18f) else Color.Transparent,
            contentColor = ink,
        ),
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Webster's 1913 discussion of near-synonyms, e.g. how "stubborn" differs from "obstinate". */
@Composable
private fun UsageNotes(notes: List<String>, onWord: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 24.dp)) {
        Text(stringResource(R.string.usage), Modifier.padding(bottom = 6.dp).semantics { heading() },
             style = MaterialTheme.typography.headlineMedium, color = colors.onBackground)
        notes.forEach { LinkedText(it, MaterialTheme.typography.bodyLarge, colors.onBackground, onWord, Modifier.padding(vertical = 4.dp)) }
        Text(stringResource(R.string.usage_source), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall,
             color = colors.onSurfaceVariant)
    }
}

/** After everything from the dictionary: the encyclopedia's article on the word, opening with its first lines. */
@Composable
private fun EncyclopediaCard(article: ArticleSummary, onArticle: (Long) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 24.dp)) {
        Text(
            stringResource(R.string.encyclopedia),
            Modifier.padding(bottom = 6.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onBackground,
        )
        Text(article.title, style = MaterialTheme.typography.titleLarge, color = colors.onBackground)
        if (article.lead.isNotEmpty()) {
            Text(article.lead, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge,
                 color = colors.onBackground, maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        OutlinedButton(
            onClick = { onArticle(article.id) },
            modifier = Modifier.padding(top = 10.dp).heightIn(min = 44.dp),
            shape = RoundedCornerShape(6.dp),
        ) { Text(stringResource(R.string.read_article), style = MaterialTheme.typography.bodyMedium) }
    }
}
