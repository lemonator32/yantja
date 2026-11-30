package com.yantja.app.navigation

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.MainActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@HiltAndroidTest
@Config(application = HiltTestApplication::class)
@RunWith(AndroidJUnit4::class)
class YantjaAppShellTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun startsOnTimeline_andSwitchesDestinations() {
        composeRule.onNodeWithText("Timeline").assertIsSelected()
        composeRule.waitUntilAtLeastOneExists(hasText("No entries yet"), TIMEOUT)

        composeRule.onNodeWithText("Calendar").performClick()
        composeRule.onNodeWithText("Calendar").assertIsSelected()
        composeRule.onNodeWithContentDescription("Previous month").assertExists()

        composeRule.onNodeWithText("Map").performClick()
        // No tiles load until the user says so.
        composeRule.waitUntilAtLeastOneExists(hasText("Show the map?"), TIMEOUT)

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("Restore deleted journals and entries").assertExists()
    }

    @Test
    fun writingAnEntry_showsItOnTheTimeline() {
        composeRule.waitUntilAtLeastOneExists(hasText("No entries yet"), TIMEOUT)

        // The extended FAB's label lives in the unmerged tree.
        composeRule.onNodeWithText("New entry", useUnmergedTree = true).performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("Start writing…"), TIMEOUT)
        composeRule.onNodeWithContentDescription("Entry text").performTextInput("# Hello\n\nFirst entry")
        composeRule.onNodeWithContentDescription("Back").performClick()

        composeRule.waitUntilAtLeastOneExists(hasText("Hello First entry"), TIMEOUT)
        composeRule.onNodeWithText("Timeline").assertIsSelected()
    }

    @Test
    fun createdJournal_appearsInManageJournals() {
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("Create, rename, recolour, reorder").performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("No journals yet. Create one to start writing."), TIMEOUT)

        composeRule.onNodeWithText("New journal", useUnmergedTree = true).performClick()
        composeRule.onNodeWithText("Name").performTextInput("Travel")
        composeRule.onNodeWithText("Save").performClick()

        composeRule.waitUntilAtLeastOneExists(hasText("Travel"), TIMEOUT)
    }

    private companion object {
        const val TIMEOUT = 5_000L
    }
}
