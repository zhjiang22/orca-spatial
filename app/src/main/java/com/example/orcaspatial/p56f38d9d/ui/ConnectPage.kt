package com.example.orcaspatial.p56f38d9d.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.orcaspatial.p56f38d9d.R
import com.example.orcaspatial.p56f38d9d.core.PairingInterpretation
import com.example.orcaspatial.p56f38d9d.core.PairingLinks
import com.example.orcaspatial.p56f38d9d.core.WorkbenchTarget
import com.example.orcaspatial.p56f38d9d.data.SavedServer
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Divider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Computer
import com.pico.spatial.ui.design.icons.outlined.Planet

/**
 * First-run and "change server" page of the Workbench window.
 *
 * Pairing itself is Orca Web's job; this page only turns what the user pasted into the Orca Web
 * URL to open, explains where to find a link, and remembers server addresses (never credentials).
 */
@Composable
fun ConnectPage(
    recent: List<SavedServer>,
    onConnect: (WorkbenchTarget) -> Unit,
    onForget: (SavedServer) -> Unit,
    onPreviewSamples: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Not rememberSaveable: a pasted pairing link (a long-lived device token) must not end up in
    // the saved instance state.
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<PairingInterpretation.Reason?>(null) }

    fun submit() {
        when (val result = PairingLinks.interpret(input)) {
            is PairingInterpretation.Target -> {
                error = null
                input = ""
                onConnect(result.target)
            }
            is PairingInterpretation.Rejected -> error = result.reason
        }
    }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 880.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(stringResource(R.string.connect_title), style = PicoTheme.typography.displaySmall)
            Text(
                stringResource(R.string.connect_subtitle),
                style = PicoTheme.typography.bodyLargeMultiline,
                color = PicoTheme.colorScheme.labelSecondary,
            )
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.connect_steps_title), style = PicoTheme.typography.titleMedium)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StepText("1", stringResource(R.string.connect_step_desktop))
                StepText("2", stringResource(R.string.connect_step_cli))
                StepText("3", stringResource(R.string.connect_step_paste))
            }
            val fieldDescription = stringResource(R.string.connect_field_placeholder)
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                TextField(
                    value = input,
                    onValueChange = {
                        input = it
                        error = null
                    },
                    modifier = Modifier.weight(1f).semantics { contentDescription = fieldDescription },
                    placeholder = { Text(fieldDescription) },
                    isError = error != null,
                    supportingText = error?.let { reason -> { Text(errorText(reason)) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                )
                Button(onClick = { submit() }, size = ButtonDefaults.Regular) {
                    Text(stringResource(R.string.connect_button))
                }
            }
            Text(
                stringResource(R.string.connect_security_note),
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelTertiary,
            )

            if (recent.isNotEmpty()) {
                Divider()
                Text(stringResource(R.string.connect_recent_title), style = PicoTheme.typography.titleMedium)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    recent.forEach { server ->
                        RecentServerRow(server, onOpen = {
                            when (val result = PairingLinks.interpret(server.homeUrl)) {
                                is PairingInterpretation.Target -> onConnect(result.target)
                                is PairingInterpretation.Rejected -> error = result.reason
                            }
                        }, onForget = { onForget(server) })
                    }
                }
            }

            Divider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    stringResource(R.string.connect_preview_title),
                    style = PicoTheme.typography.bodyMedium,
                    color = PicoTheme.colorScheme.labelSecondary,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = onPreviewSamples,
                    size = ButtonDefaults.Regular,
                    leadingIcon = { Icon(PicoIcons.Outlined.Planet, contentDescription = null, modifier = Modifier.size(20.dp)) },
                ) {
                    Text(stringResource(R.string.connect_preview_button))
                }
            }
        }
    }
}

@Composable
private fun StepText(number: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(number, style = PicoTheme.typography.titleSmall, color = PicoTheme.colorScheme.interaction, modifier = Modifier.width(20.dp))
        Text(text, style = PicoTheme.typography.bodyMediumMultiline, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun RecentServerRow(server: SavedServer, onOpen: () -> Unit, onForget: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen),
        headlineContent = { Text(server.label) },
        leadingContent = { Icon(PicoIcons.Outlined.Computer, contentDescription = null, modifier = Modifier.size(24.dp)) },
        trailingContent = {
            Button(onClick = onForget, size = ButtonDefaults.Small) {
                Text(stringResource(R.string.connect_recent_forget))
            }
        },
    )
}

@Composable
private fun errorText(reason: PairingInterpretation.Reason): String = stringResource(
    when (reason) {
        PairingInterpretation.Reason.EMPTY -> R.string.connect_error_empty
        PairingInterpretation.Reason.TOO_LONG -> R.string.connect_error_too_long
        PairingInterpretation.Reason.MOBILE_SCOPE -> R.string.connect_error_mobile
        PairingInterpretation.Reason.NO_ENDPOINT -> R.string.connect_error_no_endpoint
        PairingInterpretation.Reason.MALFORMED -> R.string.connect_error_malformed
    },
)
