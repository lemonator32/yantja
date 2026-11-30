package com.yantja.app.feature.journals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.JournalColors
import com.yantja.app.core.ui.CenteredMessage
import com.yantja.app.core.ui.JournalColorDot

@Composable
fun JournalsRoute(onBack: () -> Unit, viewModel: JournalsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    JournalsScreen(
        uiState = uiState,
        onBack = onBack,
        onCreate = viewModel::create,
        onUpdate = viewModel::update,
        onMove = viewModel::move,
        onRequestDelete = viewModel::requestDelete,
        onConfirmDelete = viewModel::confirmDelete,
        onCancelDelete = viewModel::cancelDelete,
    )
}

/** Which journal the edit dialog is open for: a new one, or an existing one by ID. */
private sealed interface EditTarget {
    data object New : EditTarget

    data class Existing(val id: String) : EditTarget
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JournalsScreen(
    uiState: JournalsUiState,
    onBack: () -> Unit,
    onCreate: (name: String, color: Int) -> Unit,
    onUpdate: (id: String, name: String, color: Int) -> Unit,
    onMove: (id: String, by: Int) -> Unit,
    onRequestDelete: (Journal) -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Saved as an ID so the dialog survives rotation.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val target: EditTarget? = when (val id = editingId) {
        null -> null
        NEW_JOURNAL -> EditTarget.New
        else -> EditTarget.Existing(id)
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.journals_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editingId = NEW_JOURNAL },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.journals_new)) },
            )
        },
    ) { padding ->
        if (!uiState.isLoading && uiState.journals.isEmpty()) {
            CenteredMessage(body = stringResource(R.string.journals_empty), modifier = Modifier.padding(padding))
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                itemsIndexed(uiState.journals, key = { _, journal -> journal.id }) { index, journal ->
                    JournalRow(
                        journal = journal,
                        canMoveUp = index > 0,
                        canMoveDown = index < uiState.journals.lastIndex,
                        onMove = { by -> onMove(journal.id, by) },
                        onEdit = { editingId = journal.id },
                        onDelete = { onRequestDelete(journal) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }

    when (target) {
        EditTarget.New -> JournalEditDialog(
            title = stringResource(R.string.journals_new),
            initialName = "",
            initialColor = JournalColors.palette[uiState.journals.size % JournalColors.palette.size],
            onDismiss = { editingId = null },
            onSave = { name, color ->
                onCreate(name, color)
                editingId = null
            },
        )
        is EditTarget.Existing -> {
            val journal = uiState.journals.firstOrNull { it.id == target.id }
            if (journal == null) {
                editingId = null
            } else {
                JournalEditDialog(
                    title = stringResource(R.string.journals_edit),
                    initialName = journal.name,
                    initialColor = journal.color,
                    onDismiss = { editingId = null },
                    onSave = { name, color ->
                        onUpdate(journal.id, name, color)
                        editingId = null
                    },
                )
            }
        }
        null -> Unit
    }

    uiState.pendingDelete?.let { pending ->
        AlertDialog(
            onDismissRequest = onCancelDelete,
            title = { Text(stringResource(R.string.journals_delete_title, pending.journal.name)) },
            text = {
                Text(pluralStringResource(R.plurals.journals_delete_body, pending.entryCount, pending.entryCount))
            },
            confirmButton = {
                TextButton(onClick = onConfirmDelete) { Text(stringResource(R.string.journals_delete_confirm)) }
            },
            dismissButton = { TextButton(onClick = onCancelDelete) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

private const val NEW_JOURNAL = "new"

@Composable
private fun JournalRow(
    journal: Journal,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        JournalColorDot(journal.color, size = 16.dp)
        Text(
            journal.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
        )
        IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
            Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.journals_move_up, journal.name))
        }
        IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
            Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.journals_move_down, journal.name))
        }
        IconButton(onClick = onEdit) {
            Icon(Icons.Filled.Edit, stringResource(R.string.journals_edit_one, journal.name))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, stringResource(R.string.journals_delete_one, journal.name))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JournalEditDialog(
    title: String,
    initialName: String,
    initialColor: Int,
    onDismiss: () -> Unit,
    onSave: (name: String, color: Int) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var color by rememberSaveable { mutableIntStateOf(initialColor) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.replace("\n", "") },
                    label = { Text(stringResource(R.string.journals_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.journals_colour), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val palette = JournalColors.palette
                    palette.forEachIndexed { index, option ->
                        ColorSwatch(
                            color = option,
                            selected = option == color,
                            label = stringResource(R.string.journals_colour_option, index + 1, palette.size),
                            onClick = { color = option },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, color) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ColorSwatch(color: Int, selected: Boolean, label: String, onClick: () -> Unit) {
    val swatch = Color(color)
    Box(
        modifier = Modifier
            .size(48.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .background(swatch, CircleShape)
                .then(
                    if (selected) {
                        Modifier.border(
                            BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface),
                            CircleShape,
                        )
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = if (swatch.luminance() > 0.5f) Color.Black else Color.White,
                )
            }
        }
    }
}
