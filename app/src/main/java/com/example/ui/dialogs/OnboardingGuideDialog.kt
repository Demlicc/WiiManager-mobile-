package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.model.ConsoleSystem
import com.example.model.EmulatorPathRules
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelChip
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.components.systemAccentColor
import com.example.ui.theme.BackdropDeepNavy
import com.example.ui.theme.OnSurfaceDark
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TinyWiiTheme
import com.example.ui.theme.WiiCyanDark

private data class OnboardingHighlight(
    val heading: String,
    val detail: String
)

private data class OnboardingStepSpec(
    val number: Int,
    val shortTitle: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val highlights: List<OnboardingHighlight>
)

private val onboardingSteps = listOf(
    OnboardingStepSpec(
        number = 1,
        shortTitle = "Ziel",
        title = "Ziel-Laufwerk (USB / SD) wählen",
        subtitle = "Lege einmalig deinen USB-Stick oder deine SD-Karte als Ziel fest, damit Spiele, ROMs und Homebrew direkt korrekt abgelegt werden.",
        icon = Icons.Filled.Usb,
        highlights = listOf(
            OnboardingHighlight(
                heading = "Dauerhafte SAF-Berechtigung",
                detail = "Einmal freigeben – danach funktionieren Import, Konvertierung und Transfer ohne ständiges Neuauswählen."
            ),
            OnboardingHighlight(
                heading = "Automatische Ordner-Erkennung",
                detail = "Erkennt freien Speicher sowie /wbfs/, /games/ und alle konfigurierten Emulator-Ordner."
            ),
            OnboardingHighlight(
                heading = "Klare Speicher-Trennung",
                detail = "Strikte Trennung zwischen internem Gerätespeicher und externem USB-/SD-Laufwerk."
            )
        )
    ),
    OnboardingStepSpec(
        number = 2,
        shortTitle = "Systeme",
        title = "Systeme & Emulatoren auswählen",
        subtitle = "Wähle aus, welche Konsolen und Wii-Emulatoren du nutzt. Nur aktivierte Systeme erscheinen als Filter in der Bibliothek – jederzeit unter Tools → Systeme & Emulatoren änderbar.",
        icon = Icons.Filled.Tune,
        highlights = listOf(
            OnboardingHighlight(
                heading = "Übersichtliche Bibliothek",
                detail = "Mit „Nur Wii“ blendest du bei Bedarf alle übrigen Konsolen und eigenen Emulatoren mit einem Tipp aus."
            ),
            OnboardingHighlight(
                heading = "Eigene Emulatoren & Zielordner",
                detail = "Individuelle Zielordner (z. B. /not64/roms/ vs. /wii64/roms/) und eigene Systeme sind unter Tools anpassbar."
            )
        )
    ),
    OnboardingStepSpec(
        number = 3,
        shortTitle = "Konverter",
        title = "Konvertierer & Auto-Formatierung",
        subtitle = "Egal ob komprimiert oder bereits unkomprimiert – alle unterstützten Formate werden ohne PC erkannt, formatiert und passend auf USB/SD abgelegt:",
        icon = Icons.Filled.Album,
        highlights = listOf(
            OnboardingHighlight(
                heading = "Wii (RVZ / WIA / ISO / CISO → WBFS)",
                detail = "Automatische Konvertierung inkl. 4-GiB-FAT32-Split (.wbfs/.wbf1) und bitgenauer H0/H1/H2/H3-Prüfung nach /wbfs/<Titel> [<ID>]/<ID>.wbfs. Fertige .wbfs-Dateien werden direkt passend einsortiert."
            ),
            OnboardingHighlight(
                heading = "GameCube (RVZ / WIA / GCM / CISO / ISO → game.iso)",
                detail = "Automatische Erkennung über Magic 0xC2339F3D und Ausgabe als unkomprimierte Nintendont-ISO unter /games/<Titel> [<ID>]/game.iso (Disc 2: disc2.iso)."
            ),
            OnboardingHighlight(
                heading = "Retro-ROMs & Archive (.zip, .7z, .gz)",
                detail = "N64 (inkl. Auto-Umwandlung .v64/.n64 → Big-Endian .z64), SNES, NES, GBA/GB, Sega, PS1, PC Engine, Atari & Arcade werden automatisch entpackt und in den passenden Emulator-Ordner sortiert."
            ),
            OnboardingHighlight(
                heading = "Schalter „Auto-Konvertieren / Formatieren“ (Standard: AN)",
                detail = "In den Einstellungen und direkt beim Import/Transfer umschaltbar: Im AUS-Modus kopiert die App Dateien 1:1 unverändert ohne Konvertieren, Entpacken oder Umbenennen."
            )
        )
    ),
    OnboardingStepSpec(
        number = 4,
        shortTitle = "Tools",
        title = "Path Checker, Homebrew, Queue & Logs",
        subtitle = "Prüfe bestehende Ordnerstrukturen gefahrlos, lade Wii-Homebrew direkt nach /apps/ und verfolge jeden Job live.",
        icon = Icons.Filled.CloudDownload,
        highlights = listOf(
            OnboardingHighlight(
                heading = "Path Checker (rein lesend)",
                detail = "Prüft Wii (/wbfs/), GameCube (/games/) und aktive Emulator-Ordner auf korrekte Pfade und SAF-Duplikate – ohne jemals Dateien umzubenennen oder zu verschieben."
            ),
            OnboardingHighlight(
                heading = "Open Shop Channel Katalog",
                detail = "Installiere Homebrew-Apps (z. B. USB Loader GX, Nintendont, Emulatoren) direkt nach /apps/."
            ),
            OnboardingHighlight(
                heading = "Queue & Logs",
                detail = "Verfolge Fortschritt, MiB/s, Restzeit und vollständige Hash-Protokolle jederzeit in Echtzeit."
            )
        )
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingGuideDialog(
    stepIndex: Int,
    onStepChange: (Int) -> Unit,
    targetDriveName: String?,
    enabledSystems: Set<String>,
    onToggleSystemEnabled: (ConsoleSystem, Boolean) -> Unit,
    onUpdateEnabledSystems: (Set<String>) -> Unit,
    onSelectOnlyWii: () -> Unit,
    onPickTargetDriveNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val safeStepIndex = stepIndex.coerceIn(0, onboardingSteps.lastIndex)
    val step = onboardingSteps[safeStepIndex]
    val scrollState = rememberScrollState()

    // Always scroll back to the top when switching between onboarding steps
    // so title, subtitle, and step heading are immediately visible on every page.
    LaunchedEffect(safeStepIndex) {
        scrollState.scrollTo(0)
    }

    Dialog(
        onDismissRequest = {
            if (safeStepIndex > 0) {
                onStepChange(safeStepIndex - 1)
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = safeStepIndex > 0,
            dismissOnClickOutside = false
        )
    ) {
        // Keep onboarding dialog on a clean solid dark surface for high contrast.
        TinyWiiTheme(darkTheme = true) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = BackdropDeepNavy,
                tonalElevation = 6.dp,
                border = BorderStroke(1.dp, WiiCyanDark.copy(alpha = 0.28f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 16.dp)
                    .widthIn(max = 540.dp)
                    .fillMaxHeight(0.88f)
                    .testTag("onboarding_guide_dialog")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(BackdropDeepNavy)
                ) {
                    // Strict 3-zone layout: fixed header + scrollable middle + fixed footer
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(18.dp)
                    ) {
                        // Top Header
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Kurzanleitung & Konvertierungs-Guide",
                                style = MaterialTheme.typography.labelMedium,
                                color = WiiCyanDark,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Willkommen bei Wii Manager Mobile",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "In 4 Schritten bereit für Wii, GameCube (Nintendont), Emulatoren & Homebrew.",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurfaceDark.copy(alpha = 0.88f)
                            )
                        }

                        // Clickable 4-step progress pills (compact 2-line layout so "Konverter" never clips)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            onboardingSteps.forEachIndexed { idx, spec ->
                                val active = idx == safeStepIndex
                                val completed = idx < safeStepIndex
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = when {
                                        active -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                                        completed -> SurfaceDark.copy(alpha = 0.82f)
                                        else -> SurfaceDark.copy(alpha = 0.68f)
                                    },
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = when {
                                            active -> WiiCyanDark
                                            completed -> WiiCyanDark.copy(alpha = 0.42f)
                                            else -> Color.White.copy(alpha = 0.14f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onStepChange(idx) }
                                        .testTag("onboarding_step_pill_${idx + 1}")
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.Center,
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = "Schritt ${spec.number}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            color = if (active) WiiCyanDark else OnSurfaceDark.copy(alpha = 0.72f)
                                        )
                                        Text(
                                            text = spec.shortTitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                            color = if (active) Color.White else OnSurfaceDark.copy(alpha = 0.9f)
                                        )
                                    }
                                }
                            }
                        }

                        // Zone 2: Scrollable middle content (weight 1f keeps Zone 3 footer pinned)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(scrollState)
                                .testTag("onboarding_step_scroll_container")
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = SurfaceDark.copy(alpha = 0.72f),
                                border = BorderStroke(1.dp, WiiCyanDark.copy(alpha = 0.24f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("onboarding_step_card_${step.number}")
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
                                                .size(46.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primaryContainer)
                                        ) {
                                            Icon(
                                                imageVector = step.icon,
                                                contentDescription = step.title,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Schritt ${step.number} von ${onboardingSteps.size}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = WiiCyanDark,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = step.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.testTag("onboarding_step_title")
                                            )
                                        }
                                    }

                                    Text(
                                        text = step.subtitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = OnSurfaceDark,
                                        modifier = Modifier.testTag("onboarding_step_subtitle")
                                    )

                                    // Interactive System & Emulator selection on Step 2
                                    if (safeStepIndex == 1) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            TextButton(
                                                onClick = { onUpdateEnabledSystems(EmulatorPathRules.DEFAULT_ENABLED_SYSTEMS) },
                                                modifier = Modifier.testTag("onboarding_select_all_systems")
                                            ) {
                                                Text("Alle")
                                            }
                                            TextButton(
                                                onClick = {
                                                    onUpdateEnabledSystems(
                                                        setOf(ConsoleSystem.WII.name, ConsoleSystem.GAMECUBE.name)
                                                    )
                                                },
                                                modifier = Modifier.testTag("onboarding_select_wii_gc_only")
                                            ) {
                                                Text("Nur Wii & GameCube")
                                            }
                                            TextButton(
                                                onClick = onSelectOnlyWii,
                                                modifier = Modifier.testTag("onboarding_select_wii_only")
                                            ) {
                                                Text("Nur Wii")
                                            }
                                        }

                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            ConsoleSystem.BUILT_IN_SELECTABLE.forEach { sys ->
                                                val selected = sys.name in enabledSystems
                                                WiiChannelChip(
                                                    label = sys.label,
                                                    selected = selected,
                                                    onClick = { onToggleSystemEnabled(sys, !selected) },
                                                    accentColor = systemAccentColor(sys),
                                                    leadingIcon = if (selected) Icons.Filled.Check else null,
                                                    modifier = Modifier.testTag("onboarding_system_chip_${sys.name.lowercase()}")
                                                )
                                            }
                                        }
                                    }

                                    // Compact localized 3-step quick conversion guide on Step 3
                                    if (safeStepIndex == 2) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = WiiCyanDark.copy(alpha = 0.12f),
                                            border = BorderStroke(1.dp, WiiCyanDark.copy(alpha = 0.42f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("onboarding_convert_3step_box")
                                        ) {
                                            Column(
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.padding(12.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.convert_tutorial_title),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = WiiCyanDark
                                                )
                                                listOf(
                                                    Triple("1", R.string.convert_tutorial_step_1_title, R.string.convert_tutorial_step_1_desc),
                                                    Triple("2", R.string.convert_tutorial_step_2_title, R.string.convert_tutorial_step_2_desc),
                                                    Triple("3", R.string.convert_tutorial_step_3_title, R.string.convert_tutorial_step_3_desc)
                                                ).forEach { (num, titleRes, descRes) ->
                                                    Row(
                                                        verticalAlignment = Alignment.Top,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        Box(
                                                            contentAlignment = Alignment.Center,
                                                            modifier = Modifier
                                                                .size(22.dp)
                                                                .clip(CircleShape)
                                                                .background(WiiCyanDark.copy(alpha = 0.24f))
                                                        ) {
                                                            Text(
                                                                text = num,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                color = WiiCyanDark
                                                            )
                                                        }
                                                        Column(
                                                            verticalArrangement = Arrangement.spacedBy(1.dp),
                                                            modifier = Modifier.weight(1f)
                                                        ) {
                                                            Text(
                                                                text = stringResource(titleRes),
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = Color.White
                                                            )
                                                            Text(
                                                                text = stringResource(descRes),
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = OnSurfaceDark.copy(alpha = 0.88f)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        step.highlights.forEach { item ->
                                            Row(
                                                verticalAlignment = Alignment.Top,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.CheckCircle,
                                                    contentDescription = null,
                                                    tint = WiiCyanDark,
                                                    modifier = Modifier
                                                        .padding(top = 2.dp)
                                                        .size(16.dp)
                                                )
                                                Column(
                                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(
                                                        text = item.heading,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = Color.White
                                                    )
                                                    Text(
                                                        text = item.detail,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = OnSurfaceDark.copy(alpha = 0.90f)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (safeStepIndex == 0) {
                                        Spacer(Modifier.height(2.dp))
                                        if (!targetDriveName.isNullOrBlank()) {
                                            Surface(
                                                color = StatusSuccess.copy(alpha = 0.18f),
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.55f)),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("onboarding_target_confirmed_banner")
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.CheckCircle,
                                                        contentDescription = "Laufwerk verbunden",
                                                        tint = StatusSuccess,
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = "Laufwerk verbunden: $targetDriveName",
                                                            style = MaterialTheme.typography.labelLarge,
                                                            color = StatusSuccess,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                        Text(
                                                            text = "Tippe unten auf „Weiter“, um Systeme & Konvertierung einzurichten.",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = OnSurfaceDark.copy(alpha = 0.90f)
                                                        )
                                                    }
                                                }
                                            }
                                            WiiChannelOutlinedButton(
                                                onClick = onPickTargetDriveNow,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("onboarding_change_target_button")
                                            ) {
                                                Icon(Icons.Filled.Usb, contentDescription = null)
                                                Spacer(Modifier.width(8.dp))
                                                Text("Anderes Laufwerk wählen")
                                            }
                                        } else {
                                            WiiChannelButton(
                                                onClick = onPickTargetDriveNow,
                                                accented = true,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("onboarding_pick_target_button")
                                            ) {
                                                Icon(Icons.Filled.Usb, contentDescription = null)
                                                Spacer(Modifier.width(8.dp))
                                                Text("Ziel-Laufwerk jetzt wählen", fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = Color.White.copy(alpha = 0.14f))

                        // Bottom action buttons (always visible & reachable)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (safeStepIndex == 0) {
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
                                    onClick = { onStepChange(safeStepIndex - 1) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("onboarding_back_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text(androidx.compose.ui.res.stringResource(R.string.action_back))
                                }
                            }

                            if (safeStepIndex < onboardingSteps.lastIndex) {
                                WiiChannelButton(
                                    onClick = { onStepChange(safeStepIndex + 1) },
                                    accented = true,
                                    modifier = Modifier.testTag("onboarding_next_button")
                                ) {
                                    Text(androidx.compose.ui.res.stringResource(R.string.action_next), fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                                }
                            } else {
                                WiiChannelButton(
                                    onClick = onDismiss,
                                    accented = true,
                                    modifier = Modifier.testTag("onboarding_finish_button")
                                ) {
                                    Icon(Icons.Filled.DoneAll, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(androidx.compose.ui.res.stringResource(R.string.action_done), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
