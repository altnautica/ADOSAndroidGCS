package com.altnautica.gcs.feature.node.common

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import kotlinx.coroutines.MainScope
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the write chip says when the agent stored a value it could not apply. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class WriteStatusTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theChipSaysStoredButNotAppliedWithEveryReason() {
        val label = WriteLabel(WriteAction.Setting, "swarm.return_heights.base_m")
        compose.setContent {
            AdosTheme { WriteStatus(WriteState.NotApplied(label, listOf("denied", "stop x")), AgentWriteRunner(MainScope())) }
        }
        compose.onNodeWithText("First return height (m): stored, but the agent could not apply it: denied; stop x").assertIsDisplayed()
    }
}
