package com.altnautica.gcs.feature.node.agent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.altnautica.gcs.core.designsystem.component.AdosButton
import com.altnautica.gcs.core.designsystem.component.AdosButtonVariant
import com.altnautica.gcs.core.designsystem.component.StatusChip
import com.altnautica.gcs.core.designsystem.component.StatusLevel
import com.altnautica.gcs.core.designsystem.component.overlay.AdosConfirmSheet
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.feature.node.R
import com.altnautica.gcs.feature.node.common.KeyValueRow
import com.altnautica.gcs.feature.node.common.arr
import com.altnautica.gcs.feature.node.common.bool
import com.altnautica.gcs.feature.node.common.double
import com.altnautica.gcs.feature.node.common.fmt
import com.altnautica.gcs.feature.node.common.fmtInt
import com.altnautica.gcs.feature.node.common.int
import com.altnautica.gcs.feature.node.common.linkStateLabel
import com.altnautica.gcs.feature.node.common.long
import com.altnautica.gcs.feature.node.common.obj
import com.altnautica.gcs.feature.node.common.objects
import com.altnautica.gcs.feature.node.common.sensorName
import com.altnautica.gcs.feature.node.common.serviceStateLabel
import com.altnautica.gcs.feature.node.common.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The Agent page's live readouts, one per section kind; AgentPage.kt picks
// which one a section shows.

@Composable
internal fun SystemReadout(o: JsonObject) {
    if (o.bool("available") == false) {
        KeyValueRow(stringResource(R.string.agent_cpu), null)
        return
    }
    KeyValueRow(stringResource(R.string.agent_cpu), o.double("cpu_percent").fmt(0, " %"))
    KeyValueRow(
        stringResource(R.string.agent_memory),
        o.long("memory_used_mb")?.let { u -> o.long("memory_total_mb")?.let { "$u / $it MB" } ?: "$u MB" },
    )
    KeyValueRow(stringResource(R.string.agent_disk), o.double("disk_percent").fmt(0, " %"))
    o.obj("temperatures")?.forEach { (sensor, v) ->
        KeyValueRow(stringResource(R.string.agent_temp_sensor, sensorName(sensor)), (v as? JsonPrimitive)?.content?.toDoubleOrNull().fmt(0, " °C"))
    }
}

@Composable
internal fun BatteryReadout(o: JsonObject) {
    val packs = o.arr("packs")?.objects().orEmpty()
    if (o.bool("enabled") == false || packs.isEmpty()) {
        Text(stringResource(R.string.agent_battery_none), style = MaterialTheme.typography.bodyMedium, color = AdosTheme.colors.fgSecondary)
        return
    }
    packs.forEach { p ->
        val id = p.int("id") ?: 0
        KeyValueRow(stringResource(R.string.agent_battery_pack, id), p.int("remaining_pct")?.takeIf { it >= 0 }.fmtInt(" %"))
        KeyValueRow(stringResource(R.string.agent_voltage), p.double("voltage_v").fmt(2, " V"))
        KeyValueRow(stringResource(R.string.agent_min_cell), p.double("min_cell_v").fmt(2, " V"))
        p.obj("prediction")?.long("eta_s")?.let { KeyValueRow(stringResource(R.string.agent_time_to_reserve), "${it / 60} min") }
    }
}

@Composable
internal fun WfbReadout(o: JsonObject) {
    KeyValueRow(stringResource(R.string.agent_wfb_state), linkStateLabel(o.str("state")))
    KeyValueRow(stringResource(R.string.agent_wfb_channel), o.int("actual_channel")?.toString() ?: o.int("channel")?.toString())
    KeyValueRow(stringResource(R.string.agent_wfb_rssi), o.double("rssi_dbm").fmt(0, " dBm"))
    KeyValueRow(stringResource(R.string.agent_wfb_snr), o.double("snr_db").fmt(0, " dB"))
    KeyValueRow(stringResource(R.string.agent_wfb_loss), o.double("loss_percent").fmt(1, " %"))
    KeyValueRow(stringResource(R.string.agent_wfb_bitrate), o.long("bitrate_kbps").fmtInt(" kb/s"))
    KeyValueRow(stringResource(R.string.agent_wfb_tx_power), o.double("tx_power_dbm").fmt(0, " dBm"))
}

@Composable
internal fun CameraReadout(o: JsonObject) {
    val cameras = (o["cameras"] as? JsonArray)?.objects().orEmpty()
    if (cameras.isEmpty()) {
        Text(stringResource(R.string.agent_cameras_none), style = MaterialTheme.typography.bodyMedium, color = AdosTheme.colors.fgSecondary)
        return
    }
    cameras.forEach { c ->
        KeyValueRow(c.str("name") ?: c.str("id") ?: "", listOfNotNull(c.str("role"), c.str("source")).joinToString(" · ").ifEmpty { null })
    }
}

@Composable
internal fun ServicesReadout(o: JsonObject, busy: Boolean, onRestart: (String) -> Unit) {
    val services = o.arr("services")?.objects().orEmpty()
    if (o.bool("systemd_available") == false || services.isEmpty()) {
        Text(stringResource(R.string.agent_services_none), style = MaterialTheme.typography.bodyMedium, color = AdosTheme.colors.fgSecondary)
        return
    }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    services.forEach { s ->
        val name = s.str("name") ?: return@forEach
        val active = s.bool("active") == true
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium)
                StatusChip(
                    level = if (active) StatusLevel.Success else StatusLevel.Warning,
                    label = serviceStateLabel(s.str("state")) ?: s.str("sub_state") ?: "—",
                )
            }
            IconButton(onClick = { confirm = name }, enabled = !busy) {
                Icon(Icons.Outlined.RestartAlt, contentDescription = stringResource(R.string.agent_restart, name))
            }
        }
    }
    confirm?.let { name ->
        AdosConfirmSheet(
            title = stringResource(R.string.agent_restart_confirm_title, name),
            message = stringResource(
                if (carriesLink(name)) R.string.agent_restart_confirm_link else R.string.agent_restart_confirm_message,
            ),
            onDismiss = { confirm = null },
            danger = carriesLink(name),
        ) {
            AdosButton(
                stringResource(R.string.agent_restart_confirm),
                onClick = {
                    confirm = null
                    onRestart(name)
                },
                variant = if (carriesLink(name)) AdosButtonVariant.Danger else AdosButtonVariant.Primary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Units whose restart interrupts the flight link, video or this app's own connection to the agent. */
private val LINK_UNITS = listOf("ados-mavlink", "ados-wfb", "ados-video", "ados-control", "ados-groundlink", "ados-net")

internal fun carriesLink(service: String): Boolean = LINK_UNITS.any { service.removeSuffix(".service").startsWith(it) }
