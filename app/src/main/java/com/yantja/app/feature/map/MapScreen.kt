package com.yantja.app.feature.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.yantja.app.R
import com.yantja.app.core.ui.CenteredMessage

/** Placeholder until M5. */
@Composable
fun MapScreen(modifier: Modifier = Modifier) {
    CenteredMessage(body = stringResource(R.string.map_placeholder), modifier = modifier)
}
