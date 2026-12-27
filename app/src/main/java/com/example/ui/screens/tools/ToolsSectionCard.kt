package com.example.ui.screens.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.WiiChannelShape
import com.example.ui.theme.WiiTheme

enum class ToolsSectionFilter(val label: String) {
    ALL("Alle"),
    DESIGN("Design"),
    SYSTEMS("Systeme & Emulatoren"),
    TRANSFER("Auswahl & Transfer"),
    WAD("WAD & Splitting"),
    CHEATS("Cheat-Codes (.gct)"),
    COVERS_INFO("Cover & Credits")
}

@Composable
fun ToolsSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val wii = WiiTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (!wii.isDark) {
                    Modifier.shadow(
                        elevation = 3.dp,
                        shape = WiiChannelShape,
                        ambientColor = Color.Black.copy(alpha = 0.08f),
                        spotColor = Color.Black.copy(alpha = 0.06f)
                    )
                } else {
                    Modifier
                }
            )
            .clip(WiiChannelShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(wii.cardGradientTop, wii.cardGradientBottom)
                )
            )
            .border(1.dp, wii.tileBorder, WiiChannelShape)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, wii.cardTopHighlight, Color.Transparent)
                    )
                )
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            content()
        }
    }
}
