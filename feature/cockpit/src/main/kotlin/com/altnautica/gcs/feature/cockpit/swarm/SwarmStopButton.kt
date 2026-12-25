package com.altnautica.gcs.feature.cockpit.swarm

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.altnautica.gcs.core.designsystem.component.AdosButton
import com.altnautica.gcs.core.designsystem.component.AdosButtonVariant
import com.altnautica.gcs.core.designsystem.component.overlay.AdosConfirmSheet
import com.altnautica.gcs.core.designsystem.component.overlay.AdosSheet
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.core.designsystem.tokens.AdosSpacing
import com.altnautica.gcs.core.skills.spec.SetupStringsSpec
import com.altnautica.gcs.feature.cockpit.R
import com.altnautica.gcs.feature.cockpit.chrome.ChromeIconButton
import com.altnautica.gcs.feature.cockpit.chrome.LocalChrome
import com.altnautica.gcs.feature.cockpit.flow.LocalCockpitStrings
import com.altnautica.gcs.feature.cockpit.skillbar.reasonTextOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Stop swarm in the top bar, on a drone that is in a swarm. One press sends at once, with no
 * arming and no dialog, and opens the result: one line per slot that reads stopped only once
 * that drone is shown to have stopped. It never moves into the Menu.
 */
@Composable
internal fun SwarmStopButton(host: SwarmStopHost, compact: Boolean) {
    val state by host.state.collectAsStateWithLifecycle()
    val view = state.view(host.nowMs())
    var open by remember { mutableStateOf(false) }
    if (state.run == null && view?.inSwarm(state.flown?.value.orEmpty()) != true) return
    val c = LocalChrome.current
    val label = stringResource(R.string.swarm_stop_button)
    val shape = RoundedCornerShape(c.radiusSmall)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .minimumInteractiveComponentSize()
                .height(c.control)
                .clip(shape)
                .border(c.borderWidth, c.border, shape)
                .clickable(role = Role.Button, onClickLabel = label) {
                    host.stop()
                    open = true
                }
                .semantics { contentDescription = label }
                .testTag(SWARM_STOP_TAG)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Outlined.PanTool, contentDescription = null, tint = c.text, modifier = Modifier.size(c.icon))
            if (!compact) Text(label, style = c.chipText, maxLines = 1)
        }
        if (state.run != null || view?.held?.latched == true) {
            ChromeIconButton(Icons.Outlined.Checklist, stringResource(R.string.swarm_stop_details), { open = true }, Modifier.testTag("swarm-stop-details"))
        }
    }
    if (open) SwarmStopSheet(host, LocalCockpitStrings.current) { open = false }
}

@Composable
private fun SwarmStopSheet(host: SwarmStopHost, strings: SetupStringsSpec, onDismiss: () -> Unit) {
    val state by host.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(host.nowMs()) }
    var asking by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf<SwarmResumeResult?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(host) {
        while (true) {
            now = host.nowMs()
            delay(TICK_MS)
        }
    }
    // A press lands between ticks: its age is never negative.
    val rows = state.verdicts(maxOf(now, state.run?.sentAtMs ?: 0L))
    AdosSheet(onDismiss, title = stringResource(R.string.swarm_stop_title)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = AdosSpacing.S6), verticalArrangement = Arrangement.spacedBy(AdosSpacing.S2)) {
            Text(
                stringResource(R.string.swarm_stop_summary, rows.count { it.verdict == SlotStopVerdict.Confirmed }, rows.size),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("swarm-stop-summary"),
            )
            if (state.run?.notOnAir == true) Text(stringResource(R.string.swarm_stop_not_on_air), color = AdosTheme.colors.statusWarning)
            for (row in rows) SlotRow(row, state.flown?.value, strings)
            resumed?.let { ResumeResult(it, strings) }
            AdosButton(stringResource(R.string.swarm_stop_resume), onClick = { asking = true }, Modifier.testTag("swarm-resume"), AdosButtonVariant.Secondary)
        }
    }
    if (asking) {
        AdosConfirmSheet(stringResource(R.string.swarm_stop_resume_title), stringResource(R.string.swarm_stop_resume_body), onDismiss = { asking = false }) {
            AdosButton(
                stringResource(R.string.swarm_stop_resume),
                onClick = {
                    asking = false
                    scope.launch { resumed = host.resume() }
                },
                Modifier.testTag("swarm-resume-confirm"),
            )
        }
    }
}

@Composable
private fun SlotRow(row: SlotVerdict, flown: String?, strings: SetupStringsSpec) {
    val c = AdosTheme.colors
    val (icon, word, color) = when (row.verdict) {
        SlotStopVerdict.Confirmed -> Triple(Icons.Outlined.CheckCircle, R.string.swarm_stop_state_confirmed, c.statusSuccess)
        SlotStopVerdict.Waiting -> Triple(Icons.Outlined.HourglassEmpty, R.string.swarm_stop_state_waiting, c.fgSecondary)
        is SlotStopVerdict.NotConfirmed -> Triple(Icons.AutoMirrored.Outlined.HelpOutline, R.string.swarm_stop_state_not_confirmed, c.statusError)
    }
    val name = stringResource(R.string.swarm_stop_slot, row.slot.slot)
    val id = row.slot.deviceId
    Column(Modifier.fillMaxWidth().testTag("swarm-stop-slot-${row.slot.slot}")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AdosSpacing.S2)) {
            Text(
                if (id != null && id == flown) stringResource(R.string.swarm_stop_this_drone, row.slot.slot) else if (id != null) "$name · $id" else name,
                Modifier.weight(1f),
            )
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
            Text(stringResource(word), color = color)
        }
        (row.verdict as? SlotStopVerdict.NotConfirmed)?.let { v ->
            val why = when (v.reason) {
                SlotStopReason.Silent -> stringResource(R.string.swarm_stop_reason_silent)
                SlotStopReason.NotLatched -> stringResource(R.string.swarm_stop_reason_not_latched)
                SlotStopReason.Resumed -> stringResource(R.string.swarm_stop_reason_resumed)
                SlotStopReason.PauseFailed -> stringResource(R.string.swarm_stop_reason_pause_failed, reasonTextOf(strings, v.detail.orEmpty()))
                SlotStopReason.PauseNoAnswer -> stringResource(R.string.swarm_stop_reason_pause_no_answer)
                SlotStopReason.PauseNotSent -> stringResource(R.string.swarm_stop_reason_pause_not_sent)
            }
            Text(why, style = MaterialTheme.typography.bodySmall, color = c.fgSecondary)
        }
    }
}

@Composable
private fun ResumeResult(r: SwarmResumeResult, strings: SetupStringsSpec) {
    val c = AdosTheme.colors
    if (r.failure != null) {
        Text(stringResource(R.string.swarm_stop_resume_failed, reasonTextOf(strings, r.failure)), color = c.statusError)
        return
    }
    Text(stringResource(R.string.swarm_stop_resumed, r.handedBack, r.handedBack + r.refused.size), color = if (r.refused.isEmpty()) c.statusSuccess else c.statusWarning)
    for ((slot, reason) in r.refused) {
        val why = reason?.let { reasonTextOf(strings, it) } ?: stringResource(R.string.swarm_stop_no_path)
        Text(stringResource(R.string.swarm_stop_slot, slot) + ": " + why, style = MaterialTheme.typography.bodySmall, color = c.fgSecondary)
    }
}

/** Test tag of the Stop swarm button. */
internal const val SWARM_STOP_TAG = "swarm-stop"

private const val TICK_MS = 250L
