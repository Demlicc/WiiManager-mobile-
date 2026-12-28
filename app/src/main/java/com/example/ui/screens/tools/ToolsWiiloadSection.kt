package com.example.ui.screens.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.WiiChipShape
import com.example.ui.theme.WiiTheme
import com.example.viewmodel.WiiloadTestState

@Composable
fun ToolsWiiloadSection(
    wiiIpAddress: String,
    wiiPort: Int,
    testState: WiiloadTestState,
    onOpenConfigDialog: () -> Unit,
    onTestConnection: () -> Unit,
    onSendLocalFile: () -> Unit
) {
    val wii = WiiTheme.colors
    val hasIp = wiiIpAddress.isNotBlank()
    val isTesting = testState is WiiloadTestState.Testing

    ToolsSectionCard(
        title = stringResource(R.string.wiiload_section_title),
        modifier = Modifier.testTag("tools_wiiload_section")
    ) {
        Text(
            text = stringResource(R.string.wiiload_section_subtitle, wiiPort),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Surface(
            color = wii.tileSurfaceElevated,
            shape = WiiChipShape,
            border = BorderStroke(
                1.dp,
                when {
                    testState is WiiloadTestState.Success -> StatusSuccess.copy(alpha = 0.45f)
                    testState is WiiloadTestState.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                    hasIp -> wii.accentCyan.copy(alpha = 0.35f)
                    else -> wii.tileBorder
                }
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                val dotColor = when {
                    testState is WiiloadTestState.Success -> StatusSuccess
                    testState is WiiloadTestState.Error -> MaterialTheme.colorScheme.error
                    hasIp -> wii.accentCyan
                    else -> MaterialTheme.colorScheme.outline
                }
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = if (hasIp) {
                        stringResource(R.string.wiiload_status_target, wiiIpAddress, wiiPort)
                    } else {
                        stringResource(R.string.wiiload_status_not_configured)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = if (hasIp) MonoFontFamily else MaterialTheme.typography.labelMedium.fontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            WiiChannelOutlinedButton(
                onClick = onOpenConfigDialog,
                highlighted = !hasIp,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tools_wiiload_config_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Cast,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.wiiload_btn_configure))
            }

            WiiChannelOutlinedButton(
                onClick = {
                    if (hasIp) onTestConnection() else onOpenConfigDialog()
                },
                enabled = !isTesting,
                highlighted = hasIp && !isTesting,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tools_wiiload_test_button")
            ) {
                if (isTesting) {
                    CircularProgressIndicator(
                        color = wii.accentCyan,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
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
        }

        when (testState) {
            is WiiloadTestState.Success -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = StatusSuccess,
                        modifier = Modifier.size(16.dp)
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
            is WiiloadTestState.Error -> {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(16.dp)
                    )
                    Text(
                        text = testState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            WiiloadTestState.Idle,
            WiiloadTestState.Testing -> Unit
        }

        WiiChannelButton(
            onClick = onSendLocalFile,
            accented = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tools_wiiload_send_local_button")
        ) {
            Icon(
                imageVector = Icons.Filled.UploadFile,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.wiiload_btn_send_local))
        }
    }
}
