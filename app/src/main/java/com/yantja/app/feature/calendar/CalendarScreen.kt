package com.yantja.app.feature.calendar

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.yantja.app.R
import com.yantja.app.core.ui.CenteredMessage

/** Placeholder until M4. */
@Composable
fun CalendarScreen(modifier: Modifier = Modifier) {
    CenteredMessage(body = stringResource(R.string.calendar_placeholder), modifier = modifier)
}
