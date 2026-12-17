package com.altnautica.gcs

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.altnautica.gcs.core.designsystem.component.console.ConsoleScaffold
import com.altnautica.gcs.radio.rx.ui.PhoneRadioRoute

/** Settings / Connect → Phone radio as a full route with its own back affordance. */
@Composable
fun PhoneRadioShellRoute(onBack: () -> Unit) {
    ConsoleScaffold(
        title = stringResource(com.altnautica.gcs.radio.rx.R.string.phone_radio_title),
        onBack = onBack,
    ) { padding ->
        PhoneRadioRoute(Modifier.fillMaxSize().padding(padding))
    }
}
