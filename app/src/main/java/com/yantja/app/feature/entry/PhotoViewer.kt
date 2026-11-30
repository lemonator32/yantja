package com.yantja.app.feature.entry

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.yantja.app.R
import com.yantja.app.core.model.Attachment
import com.yantja.app.core.ui.rememberMediaFile

/**
 * Full-screen photos: swipe between the entry's photos, pinch or double-tap to zoom. Opened at [startId].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoViewer(photos: List<Attachment>, startId: String, onDismiss: () -> Unit) {
    if (photos.isEmpty()) return
    val start = photos.indexOfFirst { it.id == startId }.coerceAtLeast(0)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            val pager = rememberPagerState(initialPage = start) { photos.size }
            var zoomed by remember { mutableStateOf(false) }
            HorizontalPager(state = pager, userScrollEnabled = !zoomed, key = { photos[it].id }) { page ->
                ZoomablePhoto(photos[page], onZoomChange = { zoomed = it })
            }
            IconButton(
                onClick = onDismiss,
                colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
                modifier = Modifier
                    .safeDrawingPadding()
                    .align(Alignment.TopStart)
                    .padding(8.dp),
            ) {
                Icon(Icons.Filled.Close, stringResource(R.string.photo_viewer_close))
            }
            if (photos.size > 1) {
                Text(
                    stringResource(R.string.photo_viewer_position, pager.currentPage + 1, photos.size),
                    color = Color.White,
                    modifier = Modifier
                        .safeDrawingPadding()
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoomablePhoto(photo: Attachment, onZoomChange: (Boolean) -> Unit) {
    val media = photo.media ?: return
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    fun update(newScale: Float, newOffset: Offset) {
        scale = newScale.coerceIn(1f, 5f)
        offset = if (scale == 1f) Offset.Zero else newOffset
        onZoomChange(scale > 1f)
    }
    val transform = rememberTransformableState { zoom, pan, _ -> update(scale * zoom, offset + pan * scale) }
    AsyncImage(
        model = rememberMediaFile(media),
        contentDescription = stringResource(R.string.editor_photo),
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(photo.id) {
                detectTapGestures(onDoubleTap = { update(if (scale > 1f) 1f else 2.5f, Offset.Zero) })
            }
            // Only claim drags while zoomed, so that the pager can still swipe between photos.
            .transformable(transform, lockRotationOnZoomPan = true, canPan = { scale > 1f })
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    )
}
