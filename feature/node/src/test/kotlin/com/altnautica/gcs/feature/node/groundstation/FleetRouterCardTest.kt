package com.altnautica.gcs.feature.node.groundstation

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.altnautica.gcs.core.agent.model.api.RouterView
import com.altnautica.gcs.core.designsystem.component.node.FleetBadges
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.core.model.FleetMembership
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the operator reads of the router: on the station's Network page and on a drone's link. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class FleetRouterCardTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theCardShowsTheNameTheAddressAndTheStationsOwnWordsForAProblem() {
        val problem = "Several wired ports are connected. Choose the one the router is on."
        compose.setContent {
            AdosTheme { Column { FleetRouterCard(RouterView(addr = "192.168.50.10", aps = emptyList(), problem = problem, ssid = "Field")) } }
        }
        for (text in listOf("Fleet router", "Field", "192.168.50.10", problem)) compose.onNodeWithText(text).assertIsDisplayed()
        compose.onNodeWithText("Mission Control", substring = true).assertIsDisplayed()
    }

    @Test
    fun aDroneOnTheRouterNamesItAsItsLink() {
        val onRouter = FleetMembership(DeviceId("ground-0001"), 1, FleetBearer.Router, -58, null, null, null, systemIdConflict = false, armed = false)
        compose.setContent { AdosTheme { Column { FleetBadges(onRouter) } } }
        compose.onNodeWithText("Router, -58 dBm").assertIsDisplayed()
    }
}
