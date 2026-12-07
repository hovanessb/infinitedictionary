package com.hb.infinitedictionary

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink

private val Token = Regex("\\p{L}[\\p{L}'’-]*")

/** Text where every word can be tapped to look it up. Words look like plain text until pressed. */
@Composable
fun LinkedText(text: String, style: TextStyle, color: Color, onWord: (String) -> Unit, modifier: Modifier = Modifier) {
    val open by rememberUpdatedState(onWord)
    val styles = TextLinkStyles(pressedStyle = SpanStyle(background = color.copy(alpha = 0.25f)))
    val annotated = remember(text, color) {
        buildAnnotatedString {
            var last = 0
            for (match in Token.findAll(text)) {
                append(text.substring(last, match.range.first))
                val word = match.value.trim('\'', '’', '-')
                withLink(LinkAnnotation.Clickable(word, styles) { open(word) }) { append(match.value) }
                last = match.range.last + 1
            }
            append(text.substring(last))
        }
    }
    Text(annotated, modifier, style = style, color = color)
}
