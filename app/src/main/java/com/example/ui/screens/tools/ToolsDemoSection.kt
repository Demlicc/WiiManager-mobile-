package com.example.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.WiiTheme

@Composable
fun ToolsDemoSection(
    demoLibraryEnabled: Boolean,
    onToggleDemoLibrary: (Boolean) -> Unit
) {
    val wii = WiiTheme.colors

    ToolsSectionCard(title = stringResource(R.string.settings_dev_section_title)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(R.string.settings_demo_library_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.settings_demo_library_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = demoLibraryEnabled,
                onCheckedChange = onToggleDemoLibrary,
                modifier = Modifier.testTag("demo_library_switch")
            )
        }

        if (demoLibraryEnabled) {
            Text(
                text = stringResource(R.string.demo_mode_active_banner),
                style = MaterialTheme.typography.labelSmall,
                color = wii.retroBadgeAccent
            )
        }
    }
}
