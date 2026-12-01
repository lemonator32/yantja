package com.yantja.app.feature.tags

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yantja.app.R
import com.yantja.app.core.data.TagRepository
import com.yantja.app.core.model.Tag
import com.yantja.app.core.model.TagCount
import com.yantja.app.core.ui.CenteredMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface TagsUiState {
    data object Loading : TagsUiState

    data class Loaded(val tags: List<TagCount>) : TagsUiState
}

@HiltViewModel
class TagsViewModel @Inject constructor(private val tags: TagRepository) : ViewModel() {
    val uiState: StateFlow<TagsUiState> = tags.observeWithCounts()
        .map<List<TagCount>, TagsUiState> { TagsUiState.Loaded(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TagsUiState.Loading)

    fun rename(id: String, name: String) {
        viewModelScope.launch { tags.rename(id, name) }
    }

    fun merge(sourceId: String, targetId: String) {
        viewModelScope.launch { tags.merge(listOf(sourceId), targetId) }
    }
}

@Composable
fun TagsRoute(onBack: () -> Unit, onOpenTag: (String) -> Unit, viewModel: TagsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    TagsScreen(
        uiState = uiState,
        onBack = onBack,
        onOpenTag = onOpenTag,
        onRename = viewModel::rename,
        onMerge = viewModel::merge,
    )
}

private sealed interface TagDialog {
    val tag: Tag

    data class Rename(override val tag: Tag) : TagDialog

    data class Merge(override val tag: Tag) : TagDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagsScreen(
    uiState: TagsUiState,
    onBack: () -> Unit,
    onOpenTag: (String) -> Unit,
    onRename: (id: String, name: String) -> Unit,
    onMerge: (sourceId: String, targetId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Held as plain state: a rotation closes the dialog, which loses nothing that was not typed a moment ago.
    var dialog by remember { mutableStateOf<TagDialog?>(null) }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tags_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        when (uiState) {
            TagsUiState.Loading -> Unit
            is TagsUiState.Loaded -> if (uiState.tags.isEmpty()) {
                CenteredMessage(body = stringResource(R.string.tags_empty), modifier = Modifier.padding(padding))
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                    items(uiState.tags, key = { it.tag.id }) { item ->
                        TagRow(
                            item = item,
                            onOpen = { onOpenTag(item.tag.id) },
                            onRename = { dialog = TagDialog.Rename(item.tag) },
                            onMerge = { dialog = TagDialog.Merge(item.tag) },
                        )
                    }
                }
            }
        }
    }

    val tags = (uiState as? TagsUiState.Loaded)?.tags.orEmpty()
    when (val current = dialog) {
        is TagDialog.Rename -> RenameDialog(
            tag = current.tag,
            others = tags.map { it.tag }.filter { it.id != current.tag.id },
            onDismiss = { dialog = null },
            onSave = {
                onRename(current.tag.id, it)
                dialog = null
            },
        )
        is TagDialog.Merge -> MergeDialog(
            tag = current.tag,
            others = tags.filter { it.tag.id != current.tag.id },
            onDismiss = { dialog = null },
            onMerge = {
                onMerge(current.tag.id, it)
                dialog = null
            },
        )
        null -> Unit
    }
}

@Composable
private fun TagRow(item: TagCount, onOpen: () -> Unit, onRename: () -> Unit, onMerge: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(item.tag.name) },
        supportingContent = { Text(pluralStringResource(R.plurals.tags_entry_count, item.count, item.count)) },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.tags_more, item.tag.name))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.tags_rename)) },
                        onClick = {
                            menu = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.tags_merge)) },
                        onClick = {
                            menu = false
                            onMerge()
                        },
                    )
                }
            }
        },
        modifier = Modifier.clickable(onClick = onOpen),
    )
}

@Composable
private fun RenameDialog(tag: Tag, others: List<Tag>, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(tag.name) }
    val clash = others.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tags_rename_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.tags_name)) },
                supportingText = clash?.let { { Text(stringResource(R.string.tags_rename_merges, it.name)) } },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) {
                Text(stringResource(if (clash != null) R.string.tags_merge_confirm else R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun MergeDialog(tag: Tag, others: List<TagCount>, onDismiss: () -> Unit, onMerge: (String) -> Unit) {
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tags_merge_title, tag.name)) },
        text = {
            Column {
                if (others.isEmpty()) {
                    Text(stringResource(R.string.tags_merge_nothing))
                } else {
                    Text(
                        stringResource(R.string.tags_merge_body, tag.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(others, key = { it.tag.id }) { other ->
                            val selected = target == other.tag.id
                            ListItem(
                                headlineContent = { Text(other.tag.name) },
                                leadingContent = { RadioButton(selected = selected, onClick = null) },
                                trailingContent = { Text(other.count.toString()) },
                                modifier = Modifier.selectable(selected = selected, role = Role.RadioButton) {
                                    target = other.tag.id
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { target?.let(onMerge) }, enabled = target != null) {
                Text(stringResource(R.string.tags_merge_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
