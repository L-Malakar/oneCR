package com.lmalakar.onecr.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.lmalakar.onecr.core.designsystem.component.MarkdownParser.MdBlock
import com.lmalakar.onecr.core.designsystem.component.MarkdownParser.MdSpan

/** Tag used on link ranges of the [AnnotatedString] for tap resolution. */
private const val URL_TAG = "markdown-url"

/**
 * Renders parsed markdown the way GitHub shows a release body (v0.3.10):
 * sized headings, bold / italic / strikethrough, inline-code chips, tappable
 * links, bullet / numbered / task lists, fenced code blocks, block quotes and
 * rules — all styled from the Material scheme so it follows light/dark.
 *
 * Parsing runs once per input via [remember]; rendering is plain Compose so
 * the result participates in text layout and accessibility normally.
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    onLinkClick: ((String) -> Unit)? = null,
) {
    val blocks = remember(markdown) { MarkdownParser.parse(markdown) }
    val uriHandler = LocalUriHandler.current
    val openLink: (String) -> Unit = { url ->
        if (onLinkClick != null) onLinkClick(url) else runCatching { uriHandler.openUri(url) }
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEachIndexed { index, block ->
            BlockView(block = block, key = "$index", onLinkClick = openLink)
        }
    }
}

@Composable
private fun BlockView(block: MdBlock, key: String, onLinkClick: (String) -> Unit) {
    when (block) {
        is MdBlock.Heading -> {
            val style = when (block.level) {
                1 -> MaterialTheme.typography.titleLarge
                2 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            }
            RichText(
                annotated = annotate(block.spans, codeBackground(), linkColor()),
                style = style,
                fontWeight = FontWeight.Bold,
                onLinkClick = onLinkClick,
                modifier = Modifier.padding(top = if (block.level <= 2) 4.dp else 2.dp),
            )
        }

        is MdBlock.Paragraph -> RichText(
            annotated = annotate(block.spans, codeBackground(), linkColor()),
            style = MaterialTheme.typography.bodyMedium,
            onLinkClick = onLinkClick,
        )

        is MdBlock.CodeBlock -> Surface(
            shape = RoundedCornerShape(10.dp),
            color = codeBackground(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = block.code,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                softWrap = false,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            )
        }

        is MdBlock.Quote -> Row(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                block.lines.forEach { line ->
                    RichText(
                        annotated = annotate(line, codeBackground(), linkColor()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        onLinkClick = onLinkClick,
                    )
                }
            }
        }

        is MdBlock.ListItem -> Row(modifier = Modifier.fillMaxWidth()) {
            when {
                block.checked != null -> Icon(
                    imageVector = if (block.checked) {
                        Icons.Filled.CheckBox
                    } else {
                        Icons.Filled.CheckBoxOutlineBlank
                    },
                    contentDescription = if (block.checked) "Done" else "Not done",
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(16.dp),
                    tint = if (block.checked) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )

                block.ordered -> Text(
                    text = "${block.number}.",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(26.dp),
                )

                else -> Text(
                    text = "•",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(16.dp),
                )
            }
            RichText(
                annotated = annotate(block.spans, codeBackground(), linkColor()),
                style = MaterialTheme.typography.bodyMedium,
                onLinkClick = onLinkClick,
                modifier = Modifier.weight(1f),
            )
        }

        MdBlock.Rule -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun codeBackground(): Color =
    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)

@Composable
private fun linkColor(): Color =
    MaterialTheme.colorScheme.primary

/**
 * Text that resolves taps against URL annotations — the common body for
 * every markdown block that can carry inline links.
 */
@Composable
private fun RichText(
    annotated: AnnotatedString,
    style: androidx.compose.ui.text.TextStyle,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
) {
    var layout by remember(annotated) { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = annotated,
        style = style,
        color = color,
        fontWeight = fontWeight,
        onTextLayout = { layout = it },
        modifier = modifier.pointerInput(annotated) {
            detectTapGestures { position ->
                layout?.let { result ->
                    val offset = result.getOffsetForPosition(position)
                    annotated.getStringAnnotations(URL_TAG, offset, offset)
                        .firstOrNull()
                        ?.let { onLinkClick(it.item) }
                }
            }
        },
    )
}

/**
 * Flattens parsed spans into an [AnnotatedString] with per-span styles and
 * URL annotations for tap handling.
 */
private fun annotate(spans: List<MdSpan>, codeBackground: Color, linkColor: Color): AnnotatedString = buildAnnotatedString {
    val codeStyle = SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)
    // v0.3.11: links tint from the scheme's primary instead of a hardcoded
    // GitHub blue — one less color that ignored both palettes.
    val linkStyle = SpanStyle(
        color = linkColor,
        textDecoration = TextDecoration.Underline,
    )

    fun emit(list: List<MdSpan>, style: SpanStyle?) {
        for (span in list) {
            when (span) {
                is MdSpan.Text -> if (style != null) {
                    withStyle(style) { append(span.text) }
                } else {
                    append(span.text)
                }

                is MdSpan.Code -> withStyle(codeStyle) { append(span.text) }

                is MdSpan.Strong -> emit(span.children, (style ?: SpanStyle()).bold())
                is MdSpan.Emphasis -> emit(span.children, (style ?: SpanStyle()).italic())
                is MdSpan.Strike -> emit(span.children, (style ?: SpanStyle()).strike())

                is MdSpan.Link -> {
                    val start = length
                    emit(listOf(MdSpan.Text(span.text)), (style ?: SpanStyle()).merge(linkStyle))
                    addStringAnnotation(URL_TAG, span.url, start, length)
                }
            }
        }
    }
    emit(spans, null)
}

private fun SpanStyle.bold(): SpanStyle = merge(SpanStyle(fontWeight = FontWeight.Bold))
private fun SpanStyle.italic(): SpanStyle = merge(SpanStyle(fontStyle = FontStyle.Italic))
private fun SpanStyle.strike(): SpanStyle = merge(SpanStyle(textDecoration = TextDecoration.LineThrough))
