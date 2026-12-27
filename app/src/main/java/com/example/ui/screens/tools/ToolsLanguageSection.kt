package com.example.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppLanguage
import com.example.ui.components.WiiChannelChip
import com.example.ui.theme.WiiTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsLanguageSection(
    selectedLanguage: AppLanguage,
    onSelectLanguage: (AppLanguage) -> Unit
) {
    val wii = WiiTheme.colors

    ToolsSectionCard(title = stringResource(R.string.settings_language_title)) {
        Text(
            text = stringResource(R.string.settings_language_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppLanguage.entries.forEach { lang ->
                val label = if (lang == AppLanguage.SYSTEM) {
                    stringResource(R.string.language_system_default)
                } else {
                    lang.nativeLabel
                }
                WiiChannelChip(
                    label = label,
                    selected = selectedLanguage == lang,
                    onClick = { onSelectLanguage(lang) },
                    accentColor = wii.accentCyan,
                    modifier = Modifier.testTag("language_chip_${lang.name.lowercase()}")
                )
            }
        }
    }
}
