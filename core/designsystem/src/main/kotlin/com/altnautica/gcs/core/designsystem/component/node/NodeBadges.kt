package com.altnautica.gcs.core.designsystem.component.node

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.SettingsInputAntenna
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.core.designsystem.tokens.AdosSpacing
import com.altnautica.gcs.core.designsystem.component.StatusChip
import com.altnautica.gcs.core.designsystem.component.StatusLevel
import com.altnautica.gcs.core.designsystem.component.ThemePreviews
import com.altnautica.gcs.core.model.BlockReason
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.core.model.FleetMembership
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.NodeProfile
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.VideoTier
import com.altnautica.gcs.core.designsystem.R

/**
 * Reach badge: `DIRECT` / `LAN` / `TAILNET` / `VIA GROUND` / `PHONE RADIO`, or why the node is
 * blocked. [viaTailnet] marks an agent link carried over the operator's Tailscale network.
 */
@Composable
fun ReachBadge(reach: Reach?, modifier: Modifier = Modifier, viaTailnet: Boolean = false) {
    val level = when (reach) {
        null, is Reach.Blocked -> StatusLevel.Neutral
        else -> StatusLevel.Info
    }
    StatusChip(level = level, label = stringResource(reachLabel(reach, viaTailnet)), icon = reachIcon(reach, viaTailnet), modifier = modifier)
}

fun reachLabel(reach: Reach?, viaTailnet: Boolean = false): Int = when (reach) {
    null -> R.string.reach_none
    Reach.DirectFc -> R.string.reach_direct
    Reach.Lan -> if (viaTailnet) R.string.reach_tailnet else R.string.reach_lan
    is Reach.ViaGround -> R.string.reach_via_ground
    Reach.PhoneRadio -> R.string.reach_phone_radio
    is Reach.Blocked -> when (reach.reason) {
        BlockReason.NotPaired -> R.string.reach_blocked_not_paired
        BlockReason.NoGrant -> R.string.reach_blocked_no_grant
        BlockReason.Offline -> R.string.reach_blocked_offline
        BlockReason.ReceiveOnly -> R.string.reach_blocked_receive_only
        BlockReason.KeyRefused -> R.string.reach_blocked_key_refused
        BlockReason.StationTooOld -> R.string.reach_blocked_station_too_old
    }
}

private fun reachIcon(reach: Reach?, viaTailnet: Boolean): ImageVector = when (reach) {
    null -> Icons.Outlined.LinkOff
    Reach.DirectFc -> Icons.Outlined.Usb
    Reach.Lan -> if (viaTailnet) Icons.Outlined.Public else Icons.Outlined.Wifi
    is Reach.ViaGround -> Icons.Outlined.CellTower
    Reach.PhoneRadio -> Icons.Outlined.SettingsInputAntenna
    is Reach.Blocked -> Icons.Outlined.Lock
}

@Composable
fun LivenessChip(liveness: Liveness, modifier: Modifier = Modifier) {
    val (level, label) = when (liveness) {
        Liveness.Live -> StatusLevel.Success to R.string.liveness_live
        Liveness.Stale -> StatusLevel.Warning to R.string.liveness_stale
        Liveness.Offline -> StatusLevel.Neutral to R.string.liveness_offline
    }
    StatusChip(level = level, label = stringResource(label), modifier = modifier)
}

/**
 * How a ground station holds one drone of its fleet, for a flow row of chips: the link between
 * them with its signal, and how much video the drone sends. A MAVLink system id shared with
 * another drone is only pointed out: the station keeps the two apart.
 */
@Composable
fun FleetBadges(fleet: FleetMembership) {
    val bearer = stringResource(bearerLabel(fleet.bearer))
    val signal = fleet.signalDbm
    StatusChip(
        level = if (fleet.bearer == FleetBearer.None) StatusLevel.Warning else StatusLevel.Info,
        label = if (signal == null) bearer else stringResource(R.string.fleet_link_signal, bearer, signal),
        icon = when (fleet.bearer) {
            FleetBearer.Wifi, FleetBearer.Router -> Icons.Outlined.Wifi
            FleetBearer.Radio -> Icons.Outlined.SettingsInputAntenna
            FleetBearer.None -> Icons.Outlined.LinkOff
        },
    )
    fleet.tier?.let { StatusChip(level = StatusLevel.Neutral, label = stringResource(R.string.fleet_video, stringResource(tierLabel(it))), icon = Icons.Outlined.Videocam) }
    if (fleet.systemIdConflict) StatusChip(level = StatusLevel.Neutral, label = stringResource(R.string.fleet_shared_system_id))
}

/** The link a ground station uses to a drone of its fleet. */
fun bearerLabel(bearer: FleetBearer): Int = when (bearer) {
    FleetBearer.Wifi -> R.string.fleet_bearer_wifi
    FleetBearer.Router -> R.string.fleet_bearer_router
    FleetBearer.Radio -> R.string.fleet_bearer_radio
    FleetBearer.None -> R.string.fleet_bearer_none
}

/** How much video a drone sends. */
fun tierLabel(tier: VideoTier): Int = when (tier) {
    VideoTier.Main -> R.string.video_tier_main
    VideoTier.Grid -> R.string.video_tier_grid
    VideoTier.Low -> R.string.video_tier_low
    VideoTier.Thumb -> R.string.video_tier_thumb
}

@Preview
@Composable
private fun FleetBadgesPreview() = ThemePreviews {
    val member = FleetMembership(
        groundId = DeviceId("ground-0001"), slot = 1, bearer = FleetBearer.Wifi, signalDbm = -58, tier = VideoTier.Grid,
        gridPath = "d01-grid", mainPath = "d01-main", systemIdConflict = false, armed = false,
    )
    Column(verticalArrangement = Arrangement.spacedBy(AdosSpacing.S2)) {
        FleetBadges(member)
        FleetBadges(member.copy(bearer = FleetBearer.Router))
        FleetBadges(member.copy(bearer = FleetBearer.Radio, signalDbm = -71, tier = VideoTier.Low))
        FleetBadges(member.copy(bearer = FleetBearer.None, signalDbm = null, tier = null, systemIdConflict = true))
    }
}

fun profileIcon(profile: NodeProfile): ImageVector = when (profile) {
    NodeProfile.Drone -> Icons.Outlined.Flight
    NodeProfile.GroundStation -> Icons.Outlined.Router
    NodeProfile.Workstation -> Icons.Outlined.Computer
    NodeProfile.Visor -> Icons.Outlined.DocumentScanner
    NodeProfile.Unknown -> Icons.Outlined.Hub
}

fun profileLabel(profile: NodeProfile): Int = when (profile) {
    NodeProfile.Drone -> R.string.profile_drone
    NodeProfile.GroundStation -> R.string.profile_ground_station
    NodeProfile.Workstation -> R.string.profile_workstation
    NodeProfile.Visor -> R.string.profile_visor
    NodeProfile.Unknown -> R.string.profile_unknown
}

/**
 * Identity hue per node profile, taken from the active theme's colour roles so
 * every theme (NVG included) keeps its own palette. These are identity colours,
 * not status: a status still pairs its own colour with an icon and a label.
 */
@Composable
fun profileTint(profile: NodeProfile): Color {
    val colors = AdosTheme.colors
    return when (profile) {
        NodeProfile.Drone -> colors.accentPrimary
        NodeProfile.GroundStation -> colors.statusInfo
        NodeProfile.Workstation -> colors.fgSecondary
        NodeProfile.Visor -> colors.statusSuccess
        NodeProfile.Unknown -> colors.fgTertiary
    }
}
