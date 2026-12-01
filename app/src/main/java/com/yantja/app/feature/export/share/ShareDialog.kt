package com.yantja.app.feature.export.share

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.yantja.app.R
import com.yantja.app.navigation.ShareRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShareUiState(
    val options: ShareOptions = ShareOptions(),
    val preparing: Boolean = false,
    val failed: Boolean = false,
    /** Ready to hand to the system; cleared once started. */
    val intent: Intent? = null,
)

@HiltViewModel
class ShareViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val shares: ShareRepository,
) : ViewModel() {
    private val entryId = savedStateHandle.toRoute<ShareRoute>().entryId
    private val _uiState = MutableStateFlow(ShareUiState())
    val uiState: StateFlow<ShareUiState> = _uiState.asStateFlow()

    fun setFormat(format: ShareFormat) = _uiState.update { it.copy(options = it.options.copy(format = format)) }

    fun setRemoveLocation(remove: Boolean) =
        _uiState.update { it.copy(options = it.options.copy(removeLocation = remove)) }

    fun share() {
        if (_uiState.value.preparing) return
        _uiState.update { it.copy(preparing = true, failed = false) }
        viewModelScope.launch {
            val intent = runCatching { shares.intentFor(entryId, _uiState.value.options) }.getOrNull()
            _uiState.update { it.copy(preparing = false, failed = intent == null, intent = intent) }
        }
    }

    fun started() = _uiState.update { it.copy(intent = null) }
}

/** Shown from an entry's menu: how to share it, then the system share sheet. */
@Composable
fun ShareRoute(onDismiss: () -> Unit, viewModel: ShareViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(uiState.intent) {
        val intent = uiState.intent ?: return@LaunchedEffect
        viewModel.started()
        try {
            context.startActivity(intent)
            onDismiss()
        } catch (_: ActivityNotFoundException) {
            // No app can receive it; the dialog stays open.
        }
    }
    ShareDialog(
        uiState = uiState,
        onSetFormat = viewModel::setFormat,
        onSetRemoveLocation = viewModel::setRemoveLocation,
        onShare = viewModel::share,
        onDismiss = onDismiss,
    )
}

@Composable
fun ShareDialog(
    uiState: ShareUiState,
    onSetFormat: (ShareFormat) -> Unit,
    onSetRemoveLocation: (Boolean) -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_title)) },
        text = {
            Column {
                ShareFormat.entries.forEach { format ->
                    val selected = uiState.options.format == format
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected, role = Role.RadioButton) { onSetFormat(format) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Text(
                            stringResource(
                                if (format == ShareFormat.Text) R.string.share_as_text else R.string.share_as_pdf,
                            ),
                            Modifier.padding(start = 16.dp),
                        )
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = uiState.options.removeLocation,
                            role = Role.Checkbox,
                            onValueChange = onSetRemoveLocation,
                        )
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = uiState.options.removeLocation, onCheckedChange = null)
                    Text(stringResource(R.string.share_remove_location), Modifier.padding(start = 16.dp))
                }
                if (uiState.failed) {
                    Text(stringResource(R.string.share_failed), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (uiState.preparing) {
                CircularProgressIndicator(Modifier.padding(8.dp))
            } else {
                TextButton(onClick = onShare) { Text(stringResource(R.string.share_action)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
