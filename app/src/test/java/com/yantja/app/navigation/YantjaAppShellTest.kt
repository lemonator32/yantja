package com.yantja.app.navigation

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.ui.theme.YantjaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YantjaAppShellTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun startsOnTimeline_andSwitchesDestinations() {
        composeRule.setContent { YantjaTheme { YantjaAppShell() } }

        composeRule.onNodeWithText("Timeline").assertIsSelected()
        composeRule.onNodeWithText("No entries yet").assertExists()

        composeRule.onNodeWithText("Calendar").performClick()
        composeRule.onNodeWithText("Calendar").assertIsSelected()
        composeRule.onNodeWithText("The calendar arrives in a later version.").assertExists()

        composeRule.onNodeWithText("Map").performClick()
        composeRule.onNodeWithText("The map arrives in a later version.").assertExists()

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("Nothing to configure yet.").assertExists()
    }
}
