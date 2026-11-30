package com.yantja.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.core.model.MediaRef
import java.io.File

/** The file holding [ref], for handing to an image loader. */
@Composable
fun rememberMediaFile(ref: MediaRef): File {
    val filesDir = LocalContext.current.filesDir
    return remember(ref, filesDir) { MediaFiles(filesDir).fileFor(ref) }
}
