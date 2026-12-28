package com.altnautica.gcs.feature.node.groundstation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.LinkOff
import com.altnautica.gcs.core.designsystem.component.overlay.AdosDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.altnautica.gcs.core.agent.model.ReservedSlotWire
import com.altnautica.gcs.core.designsystem.component.AdosButton
import com.altnautica.gcs.core.designsystem.component.AdosButtonVariant
import com.altnautica.gcs.core.designsystem.component.EmptyState
import com.altnautica.gcs.core.designsystem.component.StatusChip
import com.altnautica.gcs.core.designsystem.component.StatusLevel
import com.altnautica.gcs.core.designsystem.component.node.bearerLabel
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.core.designsystem.tokens.AdosSpacing
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.feature.node.R
import com.altnautica.gcs.feature.node.common.KeyValueRow
import com.altnautica.gcs.feature.node.common.NodeCard

/**
 * Carried drones tab body: one card per fleet slot or primary drone, with the choice of the drone
 * the station's own controls follow, and the removal of a drone from the fleet.
 */
@Composable
internal fun CarriedView(
    c: CarriedDrones,
    selectNeedsConfirm: String?,
    removeNeedsForce: PendingRemoval?,
    busy: Boolean,
    onOpenNode: (DeviceId) -> Unit,
    vm: GroundStationViewModel,
) {
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    ReservedSlots(c.reserved, busy, vm::releaseSlot)
    if (c.slots.isEmpty() && c.primaryDroneId == null) {
        if (c.reserved.isNotEmpty()) return
        EmptyState(
            icon = Icons.Outlined.LinkOff,
            title = stringResource(R.string.gs_carried_empty_title),
            message = stringResource(R.string.gs_carried_empty_message),
        )
        return
    }
    val peers = c.peers.orEmpty().associateBy { it.deviceId }
    val ids = (c.slots.map { it.deviceId } + listOfNotNull(c.primaryDroneId)).distinct()
    ids.forEach { id ->
        val slot = c.slots.firstOrNull { it.deviceId == id }
        val peer = peers[id]
        NodeCard(null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { onOpenNode(DeviceId(id)) },
            ) {
                Icon(Icons.Outlined.Flight, contentDescription = null, tint = AdosTheme.colors.accentPrimary)
                Column(Modifier.weight(1f).padding(start = AdosSpacing.S3)) {
                    Text(peer?.name ?: id, style = MaterialTheme.typography.titleSmall)
                    if (peer?.name != null) Text(id, style = MaterialTheme.typography.bodySmall, color = AdosTheme.colors.fgTertiary)
                }
                StatusChip(
                    level = if (peer?.statusFresh == true) StatusLevel.Success else StatusLevel.Neutral,
                    label = stringResource(if (peer?.statusFresh == true) R.string.gs_carried_fresh else R.string.gs_carried_not_heard),
                )
            }
            slot?.let { s ->
                KeyValueRow(stringResource(R.string.gs_carried_slot), s.slot.toString())
                KeyValueRow(stringResource(R.string.gs_carried_relay_credential), s.relayCredential)
                if (c.selectedId == id) KeyValueRow(stringResource(R.string.gs_carried_controls), stringResource(R.string.gs_carried_controls_here))
                if (s.systemIdConflict) StatusChip(StatusLevel.Neutral, stringResource(R.string.gs_carried_sysid_conflict))
            }
            c.links[id]?.let { KeyValueRow(stringResource(R.string.overview_fleet_link), stringResource(bearerLabel(it))) }
            c.linkNotes[id]?.let { KeyValueRow(stringResource(R.string.overview_fleet_note), it) }
            peer?.agentVersion?.let { KeyValueRow(stringResource(R.string.gs_carried_agent), it) }
            if (slot != null && c.selectedId != id) {
                AdosButton(
                    label = stringResource(R.string.gs_carried_select),
                    onClick = { vm.selectDrone(id) },
                    variant = AdosButtonVariant.Secondary,
                    enabled = !busy,
                )
            }
            if (slot != null) {
                AdosButton(
                    label = stringResource(R.string.gs_carried_remove),
                    onClick = { removing = id },
                    variant = AdosButtonVariant.Secondary,
                    enabled = !busy,
                )
            }
        }
    }
    selectNeedsConfirm?.let { id ->
        AdosDialog(
            onDismiss = vm::cancelSelect,
            title = stringResource(R.string.gs_carried_select_title),
            text = { Text(stringResource(R.string.gs_carried_select_message, peers[id]?.name ?: id)) },
            confirm = {
                TextButton(onClick = { vm.selectDrone(id, confirmed = true) }) { Text(stringResource(R.string.gs_carried_select_confirm)) }
            },
            dismiss = { TextButton(onClick = vm::cancelSelect) { Text(stringResource(R.string.node_cancel)) } },
        )
    }
    removing?.let { id ->
        ConfirmDialog(
            title = stringResource(R.string.gs_carried_remove_title, peers[id]?.name ?: id),
            message = stringResource(R.string.gs_carried_remove_message),
            action = stringResource(R.string.gs_carried_remove),
            onConfirm = {
                vm.removeDrone(id)
                removing = null
            },
            onDismiss = { removing = null },
        )
    }
    removeNeedsForce?.let { (id, why) ->
        ConfirmDialog(
            title = stringResource(R.string.gs_carried_force_title, peers[id]?.name ?: id),
            message = stringResource(
                when (why) {
                    RemovalObstacle.NotHeard -> R.string.gs_carried_force_unheard
                    RemovalObstacle.StationArmed -> R.string.gs_carried_force_armed
                },
            ),
            action = stringResource(R.string.gs_carried_force),
            onConfirm = { vm.removeDrone(id, force = true) },
            onDismiss = vm::cancelRemove,
        )
    }
}

@Composable
private fun ConfirmDialog(title: String, message: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AdosDialog(
        onDismiss = onDismiss,
        title = title,
        text = { Text(message) },
        confirm = { TextButton(onClick = onConfirm) { Text(action) } },
        dismiss = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.node_cancel)) } },
    )
}

/**
 * Removed drones the station had no confirmation from: each may still answer on its slot, so the
 * slot stays taken until the operator releases it.
 */
@Composable
private fun ReservedSlots(reserved: List<ReservedSlotWire>, busy: Boolean, onRelease: (Int) -> Unit) {
    var releasing by rememberSaveable { mutableStateOf<Int?>(null) }
    if (reserved.isEmpty()) return
    NodeCard(stringResource(R.string.gs_reserved_title)) {
        Text(stringResource(R.string.gs_reserved_message), style = MaterialTheme.typography.bodySmall, color = AdosTheme.colors.fgSecondary)
        reserved.forEach { r ->
            Text(stringResource(R.string.gs_reserved_slot, r.name.ifBlank { r.deviceId }, r.slot), style = MaterialTheme.typography.titleSmall)
            if (r.reason.isNotBlank()) Text(r.reason, style = MaterialTheme.typography.bodySmall)
            AdosButton(
                label = stringResource(R.string.gs_reserved_release),
                onClick = { releasing = r.slot },
                variant = AdosButtonVariant.Secondary,
                enabled = !busy,
            )
        }
    }
    // Gone from the list means the slot is free already: there is nothing left to ask.
    reserved.firstOrNull { it.slot == releasing }?.let { r ->
        ConfirmDialog(
            title = stringResource(R.string.gs_reserved_release_title, r.slot),
            message = stringResource(R.string.gs_reserved_release_message, r.name.ifBlank { r.deviceId }),
            action = stringResource(R.string.gs_reserved_release),
            onConfirm = {
                onRelease(r.slot)
                releasing = null
            },
            onDismiss = { releasing = null },
        )
    }
}
