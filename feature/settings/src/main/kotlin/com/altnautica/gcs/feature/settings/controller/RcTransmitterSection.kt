package com.altnautica.gcs.feature.settings.controller

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.altnautica.gcs.core.designsystem.component.AdosButton
import com.altnautica.gcs.core.designsystem.component.AdosButtonVariant
import com.altnautica.gcs.core.designsystem.component.SelectSettingRow
import com.altnautica.gcs.core.designsystem.component.StatusChip
import com.altnautica.gcs.core.designsystem.component.StatusLevel
import com.altnautica.gcs.core.designsystem.component.SwitchSettingRow
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.core.designsystem.theme.AdosTypography
import com.altnautica.gcs.core.designsystem.tokens.AdosRadius
import com.altnautica.gcs.core.designsystem.tokens.AdosSpacing
import com.altnautica.gcs.core.skills.controls.ControlsRepository
import com.altnautica.gcs.core.skills.input.PadSnapshot
import com.altnautica.gcs.core.skills.input.rc.RC_CHANNEL_ORDERS
import com.altnautica.gcs.core.skills.input.rc.RcSettings
import com.altnautica.gcs.core.skills.spec.CockpitSpecRepository
import com.altnautica.gcs.feature.settings.R
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The outcome of the last radio setup change: saved, refused with the validation message, or none yet. */
data class RcSaveState(val saved: Boolean = false, val error: String? = null)

/** The EdgeTX/OpenTX radio setup kept on this device, and the cockpit's last arm refusal. */
@HiltViewModel
class RcTransmitterViewModel @Inject constructor(
    private val controls: ControlsRepository,
    val spec: CockpitSpecRepository,
) : ViewModel() {
    val rc: StateFlow<RcSettings> = controls.rc
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), spec.rcTransmitter.defaults)

    val armBlock: StateFlow<String?> = controls.rcArmBlock

    private val _save = MutableStateFlow(RcSaveState())
    val save: StateFlow<RcSaveState> = _save.asStateFlow()

    fun set(settings: RcSettings) {
        viewModelScope.launch {
            val error = controls.saveRc(settings)
            _save.value = RcSaveState(saved = error == null, error = error)
        }
    }

    fun reset() = set(spec.rcTransmitter.defaults)

    private companion object {
        const val STOP_MS = 5_000L
    }
}

private val FUNCTIONS = listOf("A", "E", "T", "R")

/** The four switch functions: their spec label key, current channel and how to change it. */
private class SwitchField(val key: String, val channel: Int?, val with: (RcSettings, Int?) -> RcSettings)

private fun switchFields(s: RcSettings) = listOf(
    SwitchField("controls.rc.arm_channel", s.armChannel) { r, c -> r.copy(armChannel = c) },
    SwitchField("controls.rc.kill_channel", s.killChannel) { r, c -> r.copy(killChannel = c) },
    SwitchField("controls.rc.rth_channel", s.rthChannel) { r, c -> r.copy(rthChannel = c) },
    SwitchField("controls.rc.pause_channel", s.pauseChannel) { r, c -> r.copy(pauseChannel = c) },
)

/**
 * Settings › Controls for an EdgeTX/OpenTX radio, in place of the gamepad drawing and
 * bindings: channel order, reverse per function, the switch channels, a live monitor of
 * CH1..CH8 and the assigned switches, and the arm switch's refusal.
 */
@Composable
fun RcTransmitterSection(input: State<PadSnapshot>, vm: RcTransmitterViewModel = hiltViewModel()) {
    val s by vm.rc.collectAsStateWithLifecycle()
    val block by vm.armBlock.collectAsStateWithLifecycle()
    val save by vm.save.collectAsStateWithLifecycle()
    val strings = vm.spec.setupStrings
    val spec = vm.spec.rcTransmitter
    fun t(key: String, vararg args: Pair<String, String>) = strings.format(key, args.toMap())
    fun channelLabel(c: Int?) = if (c == null) t("controls.rc.channel_off") else t("controls.rc.channel", "n" to c.toString())
    val colors = AdosTheme.colors
    Column(
        Modifier.fillMaxWidth().background(colors.bgSurface, RoundedCornerShape(AdosRadius.Lg)).padding(AdosSpacing.S3).testTag("controls-rc"),
        verticalArrangement = Arrangement.spacedBy(AdosSpacing.S2),
    ) {
        Text(t("controls.rc.title"), style = MaterialTheme.typography.titleSmall)
        Text(t("controls.rc.hint"), color = colors.fgSecondary)
        SelectSettingRow(
            title = t("controls.rc.channel_order"),
            options = RC_CHANNEL_ORDERS,
            selected = s.channelOrder,
            optionLabel = { it },
            onSelect = { vm.set(s.copy(channelOrder = it)) },
            modifier = Modifier.testTag("controls-rc-order"),
        )
        Text(t("controls.rc.reverse"), style = MaterialTheme.typography.labelLarge)
        for (f in FUNCTIONS) {
            SwitchSettingRow(
                title = t("controls.rc.fn.$f"),
                checked = f in s.reverse,
                onCheckedChange = { on -> vm.set(s.copy(reverse = if (on) s.reverse + f else s.reverse - f)) },
                modifier = Modifier.testTag("controls-rc-reverse-$f"),
            )
        }
        val channels = listOf<Int?>(null) + (spec.switchChannelMin..spec.switchChannelMax).toList()
        val fields = switchFields(s)
        for (field in fields) {
            SelectSettingRow(
                title = t(field.key),
                options = channels,
                selected = field.channel,
                optionLabel = ::channelLabel,
                onSelect = { vm.set(field.with(s, it)) },
                modifier = Modifier.testTag("controls-${field.key.substringAfterLast('.')}"),
            )
        }
        block?.let { Text(t("controls.rc.blocked.$it"), color = colors.statusWarning, modifier = Modifier.testTag("controls-rc-blocked")) }
        when {
            save.error != null -> Text(t("controls.rc.invalid", "error" to save.error.orEmpty()), color = colors.statusError, modifier = Modifier.testTag("controls-rc-invalid"))
            save.saved -> Text(t("controls.rc.saved"), color = colors.fgSecondary, modifier = Modifier.testTag("controls-rc-saved"))
        }
        Monitor(input.value.channels, fields, ::t, ::channelLabel, spec.conditioning.switchOnAbove)
        AdosButton(t("controls.rc.reset"), onClick = vm::reset, variant = AdosButtonVariant.Secondary, modifier = Modifier.testTag("controls-rc-reset"))
    }
}

/** CH1..CH8 as bars, then each assigned switch with its live state. */
@Composable
private fun Monitor(
    channels: FloatArray?,
    fields: List<SwitchField>,
    t: (String) -> String,
    channelLabel: (Int?) -> String,
    onAbove: Float,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AdosSpacing.S1), modifier = Modifier.testTag("controls-rc-monitor")) {
        Text(t("controls.rc.monitor"), style = MaterialTheme.typography.labelLarge)
        for (i in 0 until MONITOR_AXES) {
            val v = channels?.get(i) ?: 0f
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AdosSpacing.S2)) {
                Text(channelLabel(i + 1), style = AdosTypography.numeric.small, modifier = Modifier.widthIn(min = 48.dp))
                LinearProgressIndicator(progress = { (v + 1f) / 2f }, modifier = Modifier.weight(1f))
                Text("%+.2f".format(v), style = AdosTypography.numeric.small, modifier = Modifier.widthIn(min = 56.dp))
            }
        }
        for (field in fields) {
            val c = field.channel ?: continue
            val on = channels != null && channels.getOrElse(c - 1) { -1f } > onAbove
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AdosSpacing.S2)) {
                Text("${t(field.key)} · ${channelLabel(c)}", modifier = Modifier.weight(1f))
                StatusChip(
                    if (on) StatusLevel.Success else StatusLevel.Neutral,
                    stringResource(if (on) R.string.controls_rc_switch_on else R.string.controls_rc_switch_off),
                )
            }
        }
    }
}

private const val MONITOR_AXES = 8
