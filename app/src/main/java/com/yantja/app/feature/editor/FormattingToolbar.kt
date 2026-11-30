package com.yantja.app.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yantja.app.R

/**
 * The formatting toolbar shown above the keyboard (docs/EDITOR.md). Labels are drawn as styled glyphs rather
 * than icons, since the core icon set has no formatting icons; each button still has a spoken description.
 */
@Composable
fun FormattingToolbar(
    active: Set<Format>,
    onToggle: (Format) -> Unit,
    onLink: () -> Unit,
    onDivider: () -> Unit,
    onIndent: (Int) -> Unit,
    onAddPhoto: () -> Unit,
    onTakePhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(tonalElevation = 3.dp, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Action(stringResource(R.string.editor_add_photo), "🖼", onClick = onAddPhoto)
            Action(stringResource(R.string.editor_take_photo), "📷", onClick = onTakePhoto)
            VerticalDivider(Modifier.padding(vertical = 12.dp).sizeIn(maxHeight = 24.dp))
            Toggle(Format.Bold, active, onToggle, R.string.editor_bold) { Text("B", fontWeight = FontWeight.Bold) }
            Toggle(Format.Italic, active, onToggle, R.string.editor_italic) { Text("I", fontStyle = FontStyle.Italic) }
            Toggle(Format.Strikethrough, active, onToggle, R.string.editor_strikethrough) {
                Text("S", textDecoration = TextDecoration.LineThrough)
            }
            Toggle(
                Format.Code,
                active,
                onToggle,
                R.string.editor_code,
            ) { Text("<>", fontFamily = FontFamily.Monospace) }
            ToggleLike(Format.Link in active, stringResource(R.string.editor_link), onClick = onLink) {
                Text("🔗")
            }
            VerticalDivider(Modifier.padding(vertical = 12.dp).sizeIn(maxHeight = 24.dp))
            Toggle(
                Format.Heading(1),
                active,
                onToggle,
                R.string.editor_heading_1,
            ) { Text("H1", fontWeight = FontWeight.Bold) }
            Toggle(
                Format.Heading(2),
                active,
                onToggle,
                R.string.editor_heading_2,
            ) { Text("H2", fontWeight = FontWeight.Bold) }
            Toggle(
                Format.Heading(3),
                active,
                onToggle,
                R.string.editor_heading_3,
            ) { Text("H3", fontWeight = FontWeight.Bold) }
            Toggle(Format.Bullet, active, onToggle, R.string.editor_bullet_list) { Text("•", fontSize = 22.sp) }
            Toggle(Format.Numbered, active, onToggle, R.string.editor_numbered_list) { Text("1.") }
            Toggle(Format.Check, active, onToggle, R.string.editor_checklist) { Text("☑", fontSize = 20.sp) }
            Action(stringResource(R.string.editor_outdent), "⇤") { onIndent(-1) }
            Action(stringResource(R.string.editor_indent), "⇥") { onIndent(1) }
            Toggle(Format.Quote, active, onToggle, R.string.editor_quote) { Text("❝", fontSize = 20.sp) }
            Toggle(Format.CodeBlock, active, onToggle, R.string.editor_code_block) {
                Text("{ }", fontFamily = FontFamily.Monospace)
            }
            Action(stringResource(R.string.editor_divider), "―", onClick = onDivider)
        }
    }
    HorizontalDivider()
}

@Composable
private fun Toggle(
    format: Format,
    active: Set<Format>,
    onToggle: (Format) -> Unit,
    label: Int,
    content: @Composable () -> Unit,
) = ToggleLike(format in active, stringResource(label), onClick = { onToggle(format) }, content = content)

@Composable
private fun ToggleLike(checked: Boolean, description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    IconToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        MaterialTheme(typography = MaterialTheme.typography) { content() }
    }
}

@Composable
private fun Action(description: String, glyph: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = description },
    ) {
        Text(glyph, fontSize = 18.sp)
    }
}
