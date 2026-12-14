package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.ui.theme.BackdropDeepNavy
import com.example.ui.theme.StatusSuccess

private data class OnboardingStepSpec(
    val number: Int,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val highlights: List<String>
)

private val onboardingSteps = listOf(
    OnboardingStepSpec(
        number = 1,
        title = "Ziel-Laufwerk (USB / SD) wählen",
        subtitle = "Lege einmalig deinen USB-Stick oder deine SD-Karte als Ziel fest, damit Spiele und Homebrew direkt korrekt abgelegt werden.",
        icon = Icons.Filled.Usb,
        highlights = listOf(
            "Dauerhafte Android-SAF-Schreibberechtigung ohne ständiges Neuauswählen",
            "Automatische Erkennung von freiem Speicher und bestehender /wbfs- bzw. /games-Struktur",
            "Strikte Trennung zwischen internem Speicher und USB-/SD-Laufwerk"
        )
    ),
    OnboardingStepSpec(
        number = 2,
        title = "Spiele importieren & konvertieren",
        subtitle = "Wähle RVZ, WIA, ISO, CISO oder WBFS direkt vom Smartphone aus – ganz ohne PC.",
        icon = Icons.Filled.Album,
        highlights = listOf(
            "Direkte RVZ/WIA → WBFS & ISO Konvertierung mit bitgenauer H0/H1/H2/H3-Prüfung",
            "Automatisches FAT32-Splitting (4 GiB / 2 GiB) für USB Loader GX & Nintendont",
            "mq1-konforme Ordner- und Dateinamen unter /wbfs/ bzw. /games/"
        )
    ),
    OnboardingStepSpec(
        number = 3,
        title = "Homebrew, Queue & Live-Logs",
        subtitle = "Lade Wii-Homebrew direkt auf dein Ziel-Laufwerk und behalte jeden Arbeitsschritt im Blick.",
        icon = Icons.Filled.CloudDownload,
        highlights = listOf(
            "Open Shop Channel Katalog: Homebrew-Apps mit einem Tipp nach /apps/ installieren",
            "Tab Queue: Fortschritt, Durchsatz (MiB/s) und Restzeit live verfolgen oder abbrechen",
            "Tab Logs: Vollständige Konvertierungs-, Hash- und Diagnoseprotokolle"
        )
    )
)

@Composable
fun OnboardingGuideDialog(
    targetDriveName: String?,
    onPickTargetDriveNow: () -> Unit,
    onDismiss: () -> Unit
) {
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    val step = onboardingSteps[stepIndex]

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 520.dp)
                .testTag("onboarding_guide_dialog")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BackdropDeepNavy)
            ) {
                // Uncropped centered artwork with seamless edge fades into BackdropDeepNavy
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.Center)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.bg_start_onboarding),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to BackdropDeepNavy,
                                    0.22f to Color.Transparent,
                                    0.78f to Color.Transparent,
                                    1.0f to BackdropDeepNavy
                                )
                            )
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.horizontalGradient(
                                    0.0f to BackdropDeepNavy,
                                    0.07f to Color.Transparent,
                                    0.93f to Color.Transparent,
                                    1.0f to BackdropDeepNavy
                                )
                            )
                    )
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    BackdropDeepNavy.copy(alpha = 0.54f),
                                    BackdropDeepNavy.copy(alpha = 0.42f),
                                    BackdropDeepNavy.copy(alpha = 0.72f)
                                )
                            )
                        )
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(22.dp)
                ) {
                // Header
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Kurzanleitung",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Willkommen bei Wii Manager Mobile",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "In 3 Schritten bereit für USB Loader GX, Nintendont & Wii Homebrew.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Clickable 3-step progress bar
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    onboardingSteps.forEachIndexed { idx, spec ->
                        val active = idx == stepIndex
                        val completed = idx < stepIndex
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                active -> MaterialTheme.colorScheme.primaryContainer
                                completed -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            border = if (active) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                            } else {
                                null
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { stepIndex = idx }
                                .testTag("onboarding_step_pill_${idx + 1}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = "Schritt ${spec.number}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }

                // Active step content card
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                            ) {
                                Icon(
                                    imageVector = step.icon,
                                    contentDescription = step.title,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Schritt ${step.number} von ${onboardingSteps.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = step.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Text(
                            text = step.subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            step.highlights.forEach { bullet ->
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(16.dp)
                                    )
                                    Text(
                                        text = bullet,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        if (stepIndex == 0) {
                            Spacer(Modifier.height(2.dp))
                            if (!targetDriveName.isNullOrBlank()) {
                                Surface(
                                    color = StatusSuccess.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Aktives Ziel-Laufwerk: $targetDriveName",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = StatusSuccess,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = onPickTargetDriveNow,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("onboarding_pick_target_button")
                                ) {
                                    Icon(Icons.Filled.Usb, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Ziel-Laufwerk jetzt wählen")
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()

                // Action buttons
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (stepIndex == 0) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_skip_button")
                        ) {
                            Text("Überspringen")
                        }
                    } else {
                        TextButton(
                            onClick = { stepIndex -= 1 },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Zurück")
                        }
                    }

                    if (stepIndex < onboardingSteps.lastIndex) {
                        Button(
                            onClick = { stepIndex += 1 },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_next_button")
                        ) {
                            Text("Weiter")
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                        }
                    } else {
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_finish_button")
                        ) {
                            Icon(Icons.Filled.DoneAll, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Loslegen")
                        }
                    }
                }
            }
            }
        }
    }
}
