package com.altnautica.gcs.feature.node.groundstation

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.altnautica.gcs.core.agent.model.api.RouterView
import com.altnautica.gcs.core.designsystem.component.StatusChip
import com.altnautica.gcs.core.designsystem.component.StatusLevel
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.feature.node.R
import com.altnautica.gcs.feature.node.common.KeyValueRow
import com.altnautica.gcs.feature.node.common.NodeCard

/** The Wi-Fi router the station runs its fleet over. It is only shown here; the card says where it is set up. */
@Composable
internal fun FleetRouterCard(router: RouterView) {
    NodeCard(stringResource(R.string.gs_net_router)) {
        KeyValueRow(stringResource(R.string.gs_net_router_name), router.ssid.ifEmpty { null })
        KeyValueRow(stringResource(R.string.gs_net_router_addr), router.addr)
        router.problem?.let { StatusChip(StatusLevel.Warning, it) }
        Text(stringResource(R.string.gs_net_router_setup), style = MaterialTheme.typography.bodySmall, color = AdosTheme.colors.fgSecondary)
    }
}
