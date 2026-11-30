package com.yantja.app.feature.editor

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.yantja.app.R
import com.yantja.app.core.model.Attachment
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.ui.rememberMediaFile
import java.io.File
import java.util.Locale

/**
 * A video, audio or PDF attachment: a card naming the kind, its length or size, that opens the file in the
 * device's own player or viewer. A missing file shows as a placeholder card that cannot be opened.
 */
@Composable
internal fun MediaAttachmentCard(attachment: Attachment, caption: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val media = attachment.media
    val file = media?.let { rememberMediaFile(it) }
    val kindLabel = stringResource(
        when (attachment.kind) {
            AttachmentKind.Video -> R.string.editor_media_video
            AttachmentKind.Audio -> R.string.editor_media_audio
            AttachmentKind.Pdf -> R.string.editor_media_pdf
            AttachmentKind.Photo -> R.string.editor_photo
        },
    )
    val details = if (file == null) {
        stringResource(R.string.editor_media_missing)
    } else {
        listOfNotNull(
            attachment.durationMs?.let(::formatDuration),
            attachment.sizeBytes.takeIf { it > 0 }?.let(::formatSize),
        ).joinToString(" · ")
    }
    val openFailed = stringResource(R.string.editor_media_no_app)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(enabled = file != null, role = Role.Button) {
                if (file != null && !open(context, file, attachment.mimeType)) {
                    Toast.makeText(context, openFailed, Toast.LENGTH_SHORT).show()
                }
            },
    ) {
        Row(
            Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (attachment.kind == AttachmentKind.Pdf) {
                Text("PDF", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            } else {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
            Column {
                Text(caption.ifBlank { kindLabel }, style = MaterialTheme.typography.bodyLarge)
                if (details.isNotEmpty()) {
                    Text(
                        details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Hands [file] to whatever app views [mimeType], with read access to that one file. */
private fun open(context: Context, file: File, mimeType: String): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return try {
        context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

internal fun formatDuration(millis: Long): String {
    val total = millis / 1000
    val hours = total / 3600
    val minutes = total % 3600 / 60
    val seconds = total % 60
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}

internal fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024))
    bytes >= 1024 -> String.format(Locale.getDefault(), "%d KB", bytes / 1024)
    else -> String.format(Locale.getDefault(), "%d B", bytes)
}
