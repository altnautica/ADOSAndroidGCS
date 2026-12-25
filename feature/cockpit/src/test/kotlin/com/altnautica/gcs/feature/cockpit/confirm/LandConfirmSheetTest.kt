package com.altnautica.gcs.feature.cockpit.confirm

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.LandAction
import com.altnautica.gcs.core.skills.ConfirmRequest
import com.altnautica.gcs.feature.cockpit.flow.LocalCockpitStrings
import com.altnautica.gcs.feature.cockpit.testBuiltin
import com.altnautica.gcs.feature.cockpit.testSpec
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Land sheet says what the aircraft will do: a plane without a landing in its mission does not come down. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class LandConfirmSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val land = testBuiltin("land")
    private val strings = testSpec.setupStrings

    private val actions = object : ConfirmActions {
        override fun onTouchHold(pressed: Boolean) = Unit
        override fun onSlideCompleted() = Unit
        override fun setAltitude(meters: Float) = Unit
        override fun setOverride(on: Boolean) = Unit
        override fun cancel() = Unit
    }

    private fun show(action: LandAction?) {
        val state = ConfirmUiState(
            request = ConfirmRequest(DeviceId("d"), land, land.confirm!!, emptyMap(), gamepadButton = null, checklistReady = true),
            altitudeM = null,
            failingChecks = emptyList(),
            overrideChecklist = false,
            progress = 0f,
            guardRemainingMs = null,
            holdRemainingMs = null,
        )
        compose.setContent {
            AdosTheme {
                CompositionLocalProvider(LocalCockpitStrings provides strings) { ConfirmHost(state, actions, action) }
            }
        }
    }

    @Test
    fun `a plane that will only circle never reads as landing`() {
        show(LandAction.ReturnCircle)
        compose.onNodeWithText("Return and circle").assertExists()
        compose.onAllNodesWithText(strings.format("confirm.land.message")).assertCountEquals(0)
    }

    @Test
    fun `a plane with an approach in its mission names it`() {
        show(LandAction.LandingSequence)
        compose.onNodeWithText("Land (mission approach)").assertExists()
        compose.onAllNodesWithText(strings.format("confirm.land.message")).assertCountEquals(0)
    }

    @Test
    fun `landing in place and an unknown action read Land`() {
        show(LandAction.Land)
        compose.onNodeWithText(strings.format("confirm.land.message")).assertExists()
    }
}
