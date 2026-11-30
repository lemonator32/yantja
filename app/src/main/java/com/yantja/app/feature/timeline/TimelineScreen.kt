package com.yantja.app.feature.timeline

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.yantja.app.R
import com.yantja.app.core.ui.CenteredMessage

/** Empty until M1 adds entries; then this becomes a route composable with a ViewModel. */
@Composable
fun TimelineScreen(modifier: Modifier = Modifier) {
    CenteredMessage(
        title = stringResource(R.string.timeline_empty_title),
        body = stringResource(R.string.timeline_empty_body),
        modifier = modifier,
    )
}
