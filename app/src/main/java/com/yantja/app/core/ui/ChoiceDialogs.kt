package com.yantja.app.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.yantja.app.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** One option in a [ChoiceDialog]: a journal (with its colour) or a tag (with its count). */
data class Choice(val id: String, val label: String, val color: Int? = null, val count: Int? = null)

/** Picks any number of [options]; an empty choice means "all", for the screens that use it. */
@Composable
fun ChoiceDialog(
    title: String,
    options: List<Choice>,
    selected: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
    note: String? = null,
    empty: String? = null,
    extraAction: Pair<String, () -> Unit>? = null,
) {
    var chosen by rememberSaveable { mutableStateOf(selected.toList()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                note?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                if (options.isEmpty() && empty != null) Text(empty)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(options.size, key = { options[it].id }) { index ->
                        val option = options[index]
                        val checked = option.id in chosen
                        ListItem(
                            headlineContent = { Text(option.label) },
                            leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                            trailingContent = option.color?.let { { JournalColorDot(it) } }
                                ?: option.count?.let { { Text(it.toString()) } },
                            modifier = Modifier.toggleable(value = checked, role = Role.Checkbox) {
                                chosen = if (it) chosen + option.id else chosen - option.id
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(chosen.toSet()) }) { Text(stringResource(R.string.action_done)) }
        },
        dismissButton = {
            Row {
                extraAction?.let { (label, action) -> TextButton(onClick = action) { Text(label) } }
                TextButton(onClick = { chosen = emptyList() }) { Text(stringResource(R.string.action_clear)) }
            }
        },
    )
}

/** Picks an inclusive range of calendar days; Clear confirms no range. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatesDialog(
    title: String,
    from: LocalDate?,
    to: LocalDate?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate?, LocalDate?) -> Unit,
) {
    // The picker works in UTC midnights; the dates are plain calendar days compared with each entry's own day.
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = from?.toUtcMillis(),
        initialSelectedEndDateMillis = to?.toUtcMillis(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        state.selectedStartDateMillis?.toUtcDate(),
                        state.selectedEndDateMillis?.toUtcDate(),
                    )
                },
            ) { Text(stringResource(R.string.action_done)) }
        },
        dismissButton = {
            TextButton(onClick = { onConfirm(null, null) }) { Text(stringResource(R.string.action_clear)) }
        },
    ) {
        DateRangePicker(
            state = state,
            title = { Text(title, Modifier.padding(start = 24.dp, top = 16.dp)) },
            modifier = Modifier.weight(1f),
        )
    }
}

private fun LocalDate.toUtcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate() = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
