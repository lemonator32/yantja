package com.yantja.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.yantja.app.R
import com.yantja.app.core.ui.CenteredMessage

@Composable
fun SettingsScreen(modifier: Modifier = Modifier) {
    CenteredMessage(body = stringResource(R.string.settings_placeholder), modifier = modifier)
}
