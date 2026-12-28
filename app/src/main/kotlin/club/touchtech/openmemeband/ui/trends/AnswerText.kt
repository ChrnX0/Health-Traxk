package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.protocol.activity.AssistantAnswerText
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.theme.Omb

/** What an assistant answered as it was meant: headings, lists and what stands out, in place of the marks that the model wrote for them. An address opens its page. */
@Composable
internal fun AnswerText(answer: String) {
    val blocks = remember(answer) { AssistantAnswerText.blocks(answer) }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEachIndexed { i, block -> AnswerBlock(block, Modifier.padding(top = if (block.heading && i > 0) 8.dp else 0.dp)) }
        }
    }
}

@Composable
internal fun AnswerBlock(block: AssistantAnswerText.Block, modifier: Modifier = Modifier) {
    val style = if (block.heading) Omb.text.cardTitle else Omb.text.body
    // Part of the text, so that copying takes it too. The other lines of an item start where its first word does.
    val mark = block.mark?.let { "$it\u00A0\u00A0" }.orEmpty()
    val indent = with(LocalDensity.current) { labelWidth(listOf(mark), style).toSp() }
    val page = TextLinkStyles(SpanStyle(color = Omb.colors.primary, textDecoration = TextDecoration.Underline))
    val text = remember(block, page) {
        buildAnnotatedString {
            append(mark)
            append(block.text)
            block.bold.forEach { addStyle(SpanStyle(fontWeight = FontWeight.Bold), mark.length + it.first, mark.length + it.last + 1) }
            block.pages.forEach { addLink(LinkAnnotation.Url(block.text.substring(it), page), mark.length + it.first, mark.length + it.last + 1) }
        }
    }
    Text(
        text,
        modifier.padding(start = 16.dp * minOf(block.level, 2)).then(if (block.heading) Modifier.semantics { heading() } else Modifier),
        style = if (mark.isEmpty()) style else style.copy(textIndent = TextIndent(restLine = indent)),
        color = Omb.colors.text,
    )
}
