package com.yantja.app.feature.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.yantja.app.core.markdown.BlockStyle
import com.yantja.app.core.markdown.InlineStyle
import com.yantja.app.core.markdown.RichText

/** The colours and type the editor draws with, resolved once from the theme. */
@Immutable
data class EditorStyles(
    val typography: Typography,
    val text: Color,
    val muted: Color,
    val link: Color,
    val codeBackground: Color,
    val quoteBar: Color,
)

@Composable
fun rememberEditorStyles(): EditorStyles {
    val colors = MaterialTheme.colorScheme
    return EditorStyles(
        typography = MaterialTheme.typography,
        text = colors.onSurface,
        muted = colors.onSurfaceVariant,
        link = colors.primary,
        codeBackground = colors.surfaceVariant,
        quoteBar = colors.outlineVariant,
    )
}

fun EditorStyles.textStyleFor(style: BlockStyle): TextStyle {
    val base = when (style) {
        is BlockStyle.Heading -> when (style.level) {
            1 -> typography.headlineMedium
            2 -> typography.headlineSmall
            3 -> typography.titleLarge
            else -> typography.titleMedium
        }.copy(fontWeight = FontWeight.SemiBold)
        BlockStyle.Quote -> typography.bodyLarge.copy(fontStyle = FontStyle.Italic)
        else -> typography.bodyLarge
    }
    val checkedDone = style is BlockStyle.Check && style.checked
    return base.copy(
        color = if (checkedDone || style == BlockStyle.Quote) muted else text,
        textDecoration = if (checkedDone) TextDecoration.LineThrough else null,
    )
}

val monospaceStyle = TextStyle(fontFamily = FontFamily.Monospace)

/**
 * The visible form of [text]. With [linkHandler] set (reading mode), links are tappable; in the editor they are
 * only coloured, so that tapping a link places the caret.
 */
fun EditorStyles.annotate(text: RichText, linkHandler: ((String) -> Unit)? = null): AnnotatedString =
    buildAnnotatedString {
        append(text.text)
        for (span in text.spans) {
            if (span.isEmpty || span.end > text.length) continue
            when (val style = span.style) {
                InlineStyle.Bold -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), span.start, span.end)
                InlineStyle.Italic -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), span.start, span.end)
                InlineStyle.Strikethrough ->
                    addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), span.start, span.end)
                InlineStyle.Code -> addStyle(
                    SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground),
                    span.start,
                    span.end,
                )
                InlineStyle.Raw -> addStyle(
                    SpanStyle(fontFamily = FontFamily.Monospace, color = muted),
                    span.start,
                    span.end,
                )
                is InlineStyle.Link -> {
                    val linkStyle = SpanStyle(color = link, textDecoration = TextDecoration.Underline)
                    if (linkHandler != null) {
                        addLink(
                            LinkAnnotation.Clickable(
                                tag = style.destination,
                                styles = TextLinkStyles(style = linkStyle),
                                linkInteractionListener = { linkHandler(style.destination) },
                            ),
                            span.start,
                            span.end,
                        )
                    } else {
                        addStyle(linkStyle, span.start, span.end)
                    }
                }
            }
        }
    }
