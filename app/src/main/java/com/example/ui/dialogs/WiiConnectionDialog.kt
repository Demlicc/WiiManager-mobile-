package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.WiiloadClient
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.WiiChipShape
import com.example.ui.theme.WiiTheme
import com.example.viewmodel.WiiloadTestState

@Composable
fun WiiConnectionDialog(
    initialIp: String,
    initialPort: Int,
    testState: WiiloadTestState,
    hasPendingLaunch: Boolean,
    onTestConnection: (String, String) -> Unit,
    onSave: (String, String) -> Unit,
    onInputChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    var ipText by remember(initialIp) { mutableStateOf(initialIp) }
    var portText by remember(initialPort) { mutableStateOf(initialPort.toString()) }
    val isTesting = testState is WiiloadTestState.Testing

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = wii.tileSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Cast,
                    contentDescription = null,
                    tint = wii.accentCyan,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = stringResource(R.string.wiiload_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    color = wii.cyanGlowSubtle,
                    shape = WiiChipShape,
                    border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = wii.accentCyan,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.wiiload_dialog_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                OutlinedTextField(
                    value = ipText,
                    onValueChange = {
                        ipText = it
                        onInputChanged()
                    },
                    label = { Text(stringResource(R.string.wiiload_ip_label)) },
                    placeholder = { Text(stringResource(R.string.wiiload_ip_placeholder)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFontFamily),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wiiload_ip_input")
                )

                OutlinedTextField(
                    value = portText,
                    onValueChange = { raw ->
                        portText = raw.filter { it.isDigit() }.take(5)
                        onInputChanged()
                    },
                    label = { Text(stringResource(R.string.wiiload_port_label)) },
                    placeholder = { Text(WiiloadClient.DEFAULT_PORT.toString()) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFontFamily),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wiiload_port_input")
                )

                WiiChannelOutlinedButton(
                    onClick = { onTestConnection(ipText, portText) },
                    enabled = !isTesting,
                    highlighted = ipText.isNotBlank() && !isTesting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wiiload_test_button")
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(
                            color = wii.accentCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.wiiload_btn_testing))
                    } else {
                        Icon(
                            imageVector = Icons.Filled.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.wiiload_btn_test))
                    }
                }

                when (testState) {
                    is WiiloadTestState.Success -> {
                        Surface(
                            color = StatusSuccess.copy(alpha = 0.14f),
                            shape = WiiChipShape,
                            border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wiiload_test_success")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = StatusSuccess,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(
                                        R.string.wiiload_status_connected,
                                        testState.host,
                                        testState.port,
                                        testState.latencyMs
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusSuccess,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                    is WiiloadTestState.Error -> {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                            shape = WiiChipShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wiiload_test_error")
                        ) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier
                                        .padding(top = 1.dp)
                                        .size(18.dp)
                                )
                                Text(
                                    text = testState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                    WiiloadTestState.Idle,
                    WiiloadTestState.Testing -> Unit
                }
            }
        },
        confirmButton = {
            WiiChannelButton(
                onClick = { onSave(ipText, portText) },
                accented = true,
                modifier = Modifier.testTag("wiiload_save_button")
            ) {
                Text(
                    if (hasPendingLaunch) {
                        stringResource(R.string.wiiload_btn_save_and_launch)
                    } else {
                        stringResource(R.string.wiiload_btn_save)
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
