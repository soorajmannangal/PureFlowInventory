package com.pureflow.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Starts the real app, as on a new phone. */
@RunWith(RobolectricTestRunner::class)
class StartTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun `a new phone asks for a setup code and refuses a wrong one`() {
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Scan setup code").fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextInput("hello")
        rule.onNodeWithText("Use pasted code").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("That is not a PureFlow setup code").fetchSemanticsNodes().isNotEmpty() }
    }
}
