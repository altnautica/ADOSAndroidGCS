package com.altnautica.gcs.feature.node.agent

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.altnautica.gcs.core.agent.http.AgentJson
import com.altnautica.gcs.core.agent.model.api.TailscaleStatus
import com.altnautica.gcs.core.designsystem.component.AdosButton
import com.altnautica.gcs.core.designsystem.component.AdosButtonVariant
import com.altnautica.gcs.core.designsystem.component.LoadingState
import com.altnautica.gcs.core.designsystem.component.StatusChip
import com.altnautica.gcs.core.designsystem.component.StatusLevel
import com.altnautica.gcs.core.designsystem.component.overlay.AdosConfirmSheet
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.feature.node.R
import com.altnautica.gcs.feature.node.common.KeyValueRow
import com.altnautica.gcs.feature.node.common.NodeCard
import com.altnautica.gcs.feature.node.common.PageProblem
import com.altnautica.gcs.feature.node.common.ProblemState
import kotlinx.serialization.json.JsonObject

/** What the Remote access card can ask of the node. */
internal class RemoteAccessActions(
    val install: () -> Unit,
    val connect: (authKey: String?) -> Unit,
    val setHttps: (Boolean) -> Unit,
    val logout: () -> Unit,
    val useAddress: (String) -> Unit,
    val refresh: () -> Unit,
)

/** The card's state, derived from the node's [TailscaleStatus]. */
internal sealed interface TailscaleCardState {
    data class NotInstalled(val installing: Boolean, val failed: Boolean, val logTail: List<String>) : TailscaleCardState
    data class NeedsLogin(val authUrl: String?) : TailscaleCardState
    data object WaitingApproval : TailscaleCardState
    data class Running(val status: TailscaleStatus) : TailscaleCardState

    companion object {
        fun of(s: TailscaleStatus): TailscaleCardState {
            val job = s.installJob
            if (!s.installed || job?.state == JOB_RUNNING) {
                return NotInstalled(installing = job?.state == JOB_RUNNING, failed = job?.state == JOB_FAILED, logTail = job?.logTail.orEmpty())
            }
            return when (s.backendState) {
                "Running" -> Running(s)
                "NeedsMachineAuth" -> WaitingApproval
                else -> NeedsLogin(s.authUrl)
            }
        }

        private const val JOB_RUNNING = "running"
        private const val JOB_FAILED = "failed"
    }
}

private const val ADMIN_MACHINES_URL = "https://login.tailscale.com/admin/machines"
private const val ADMIN_DNS_URL = "https://login.tailscale.com/admin/dns"

/** Decodes the remote-access readout; null when the agent sent something else. */
internal fun tailscaleStatusOf(o: JsonObject): TailscaleStatus? =
    runCatching { AgentJson.json.decodeFromJsonElement(TailscaleStatus.serializer(), o) }.getOrNull()

/** Tailscale on the node, one action per state: install, connect, approve, publish, stop or disconnect. */
@Composable
internal fun RemoteAccessCard(
    live: LiveState,
    busy: Boolean,
    viaTailnet: Boolean,
    tailnetUrl: String?,
    actions: RemoteAccessActions,
) {
    val title = stringResource(R.string.agent_live_remote_access)
    when (live) {
        LiveState.Loading -> NodeCard(title) { LoadingState(stringResource(R.string.node_loading)) }
        LiveState.Absent -> Unit
        is LiveState.Failed -> NodeCard(title) { ProblemState(live.problem, actions.refresh) }
        is LiveState.Ready -> NodeCard(title) {
            if (live.stale) StatusChip(StatusLevel.Warning, stringResource(R.string.node_stale))
            val status = (live.value as? JsonObject)?.let(::tailscaleStatusOf)
            if (status == null) {
                ProblemState(PageProblem.Unsupported, actions.refresh)
            } else {
                TailscaleBody(TailscaleCardState.of(status), busy, viaTailnet, tailnetUrl, actions)
            }
        }
    }
}

@Composable
private fun TailscaleBody(
    state: TailscaleCardState,
    busy: Boolean,
    viaTailnet: Boolean,
    tailnetUrl: String?,
    actions: RemoteAccessActions,
) {
    val uri = LocalUriHandler.current
    val colors = AdosTheme.colors
    val full = Modifier.fillMaxWidth()
    when (state) {
        is TailscaleCardState.NotInstalled -> {
            Text(stringResource(if (state.installing) R.string.ts_installing else R.string.ts_not_installed), color = colors.fgSecondary)
            if (state.failed) {
                Text(stringResource(R.string.ts_install_failed), color = colors.fgSecondary)
                Text(stringResource(R.string.ts_install_command), style = MaterialTheme.typography.bodySmall)
            }
            state.logTail.takeLast(LOG_LINES).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.fgTertiary) }
            if (!state.installing) AdosButton(stringResource(R.string.ts_install), onClick = actions.install, enabled = !busy, modifier = full)
        }
        is TailscaleCardState.NeedsLogin -> {
            Text(stringResource(R.string.ts_not_connected), color = colors.fgSecondary)
            state.authUrl?.let { url ->
                StatusChip(StatusLevel.Info, stringResource(R.string.ts_login_pending))
                Text(url, style = MaterialTheme.typography.bodySmall)
                AdosButton(stringResource(R.string.ts_open_login), onClick = { uri.openUri(url) }, modifier = full)
            }
            var authKey by rememberSaveable { mutableStateOf("") }
            OutlinedTextField(
                value = authKey,
                onValueChange = { authKey = it },
                label = { Text(stringResource(R.string.ts_auth_key)) },
                supportingText = { Text(stringResource(R.string.ts_auth_key_help)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = full,
            )
            AdosButton(stringResource(R.string.ts_connect), onClick = { actions.connect(authKey) }, enabled = !busy, modifier = full)
        }
        TailscaleCardState.WaitingApproval -> {
            Text(stringResource(R.string.ts_waiting_approval), color = colors.fgSecondary)
            AdosButton(stringResource(R.string.ts_open_machines), onClick = { uri.openUri(ADMIN_MACHINES_URL) }, variant = AdosButtonVariant.Secondary, modifier = full)
            AdosButton(stringResource(R.string.ts_check_again), onClick = actions.refresh, variant = AdosButtonVariant.Secondary, modifier = full)
        }
        is TailscaleCardState.Running -> RunningBody(state.status, busy, viaTailnet, tailnetUrl, actions)
    }
}

@Composable
private fun RunningBody(
    s: TailscaleStatus,
    busy: Boolean,
    viaTailnet: Boolean,
    tailnetUrl: String?,
    actions: RemoteAccessActions,
) {
    val uri = LocalUriHandler.current
    val colors = AdosTheme.colors
    val full = Modifier.fillMaxWidth()
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    KeyValueRow(stringResource(R.string.ts_node_name), s.dnsName)
    KeyValueRow(stringResource(R.string.ts_tailnet), s.tailnet)
    KeyValueRow(stringResource(R.string.ts_address), s.ips.firstOrNull())
    val url = s.serve.url?.takeIf { s.serve.enabled }
    when {
        !s.httpsAvailable -> {
            Text(stringResource(R.string.ts_https_off), color = colors.fgSecondary)
            AdosButton(stringResource(R.string.ts_enable_https), onClick = { uri.openUri(ADMIN_DNS_URL) }, variant = AdosButtonVariant.Secondary, modifier = full)
            AdosButton(stringResource(R.string.ts_check_again), onClick = actions.refresh, variant = AdosButtonVariant.Secondary, modifier = full)
        }
        url == null -> AdosButton(stringResource(R.string.ts_publish), onClick = { actions.setHttps(true) }, enabled = !busy, modifier = full)
        else -> {
            KeyValueRow(stringResource(R.string.ts_published_at), url)
            AdosButton(stringResource(R.string.ts_open_url), onClick = { uri.openUri(url) }, variant = AdosButtonVariant.Secondary, modifier = full)
            if (tailnetUrl == url.trimEnd('/')) {
                Text(stringResource(R.string.ts_address_in_use), color = colors.fgSecondary, style = MaterialTheme.typography.bodySmall)
            } else {
                AdosButton(stringResource(R.string.ts_use_address), onClick = { actions.useAddress(url) }, modifier = full)
            }
            AdosButton(stringResource(R.string.ts_stop_publishing), onClick = { confirm = Confirm.StopPublishing }, enabled = !busy, variant = AdosButtonVariant.Secondary, modifier = full)
        }
    }
    AdosButton(stringResource(R.string.ts_disconnect), onClick = { confirm = Confirm.Disconnect }, enabled = !busy, variant = AdosButtonVariant.Danger, modifier = full)

    confirm?.let { which ->
        val (titleRes, messageRes) = when (which) {
            Confirm.StopPublishing -> R.string.ts_stop_confirm_title to R.string.ts_stop_confirm_message
            Confirm.Disconnect -> R.string.ts_disconnect_confirm_title to R.string.ts_disconnect_confirm_message
        }
        val message = stringResource(if (viaTailnet) R.string.ts_over_tailnet_warning else messageRes)
        AdosConfirmSheet(title = stringResource(titleRes), message = message, onDismiss = { confirm = null }, danger = true) {
            AdosButton(
                stringResource(if (which == Confirm.Disconnect) R.string.ts_disconnect else R.string.ts_stop_publishing),
                onClick = {
                    confirm = null
                    when (which) {
                        Confirm.StopPublishing -> actions.setHttps(false)
                        Confirm.Disconnect -> actions.logout()
                    }
                },
                variant = AdosButtonVariant.Danger,
                modifier = full,
            )
        }
    }
}

private enum class Confirm { StopPublishing, Disconnect }

private const val LOG_LINES = 6
