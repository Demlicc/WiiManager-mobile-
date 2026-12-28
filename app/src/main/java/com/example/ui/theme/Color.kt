package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// ============================================================
// Modern Wii Black (Default) — Deep Anthracite & Wii Cyan
// ============================================================
val WiiBlackBackground = Color(0xFF0B0E14)
val WiiBlackSurface = Color(0xFF141A24)
val WiiBlackSurfaceVariant = Color(0xFF1C2432)
val WiiBlackOutline = Color(0xFF263042)
val WiiBlackOutlineSubtle = Color(0xFF1E2736)

val WiiBlackPrimary = Color(0xFF00B4FF)          // Crisp Wii-Slot Cyan
val WiiBlackOnPrimary = Color(0xFF031926)
val WiiBlackPrimaryContainer = Color(0xFF09354B)
val WiiBlackOnPrimaryContainer = Color(0xFF8BE0FF)

val WiiBlackSecondary = Color(0xFF94A3B8)        // Console Silver-Slate (zero purple)
val WiiBlackOnSecondary = Color(0xFF0F172A)
val WiiBlackSecondaryContainer = Color(0xFF1F2937)
val WiiBlackOnSecondaryContainer = Color(0xFFDCE5EF)

val WiiBlackTertiary = Color(0xFF10B981)         // Emerald (Homebrew / WAD / Ready)
val WiiBlackOnTertiary = Color(0xFF032318)
val WiiBlackTertiaryContainer = Color(0xFF093627)
val WiiBlackOnTertiaryContainer = Color(0xFF6EE7B7)

val WiiBlackOnSurface = Color(0xFFF3F6FA)
val WiiBlackOnSurfaceVariant = Color(0xFF93A1B5)

val ErrorDark = Color(0xFFF87171)
val OnErrorDark = Color(0xFF330A0A)
val ErrorContainerDark = Color(0xFF4C1515)
val OnErrorContainerDark = Color(0xFFFECACA)

// ============================================================
// Modern Wii White (Classic) — Authentic Wii Menu Silver-White & Blue
// ============================================================
val WiiWhiteBackground = Color(0xFFEEF2F6)
val WiiWhiteSurface = Color(0xFFFFFFFF)
val WiiWhiteSurfaceVariant = Color(0xFFE3E9F0)
val WiiWhiteOutline = Color(0xFFCBD5E1)
val WiiWhiteOutlineSubtle = Color(0xFFE2E8F0)
val WiiWhiteIconContainer = Color(0xFFDCE4EE)
val WiiWhiteIconContainerBorder = Color(0xFFBAC8D8)

val WiiWhitePrimary = Color(0xFF0095D9)          // Clear Classic Wii Blue
val WiiWhiteOnPrimary = Color(0xFFFFFFFF)
val WiiWhitePrimaryContainer = Color(0xFFD8F1FC)
val WiiWhiteOnPrimaryContainer = Color(0xFF004364)

val WiiWhiteSecondary = Color(0xFF475569)        // Clean Console Slate (zero purple)
val WiiWhiteOnSecondary = Color(0xFFFFFFFF)
val WiiWhiteSecondaryContainer = Color(0xFFE2E8F0)
val WiiWhiteOnSecondaryContainer = Color(0xFF1E293B)

val WiiWhiteTertiary = Color(0xFF0D9668)         // Emerald (Homebrew / WAD / Ready)
val WiiWhiteOnTertiary = Color(0xFFFFFFFF)
val WiiWhiteTertiaryContainer = Color(0xFFD1FAE5)
val WiiWhiteOnTertiaryContainer = Color(0xFF064E3B)

val WiiWhiteOnSurface = Color(0xFF0F172A)
val WiiWhiteOnSurfaceVariant = Color(0xFF526277)

val ErrorLight = Color(0xFFDC2626)
val OnErrorLight = Color(0xFFFFFFFF)
val ErrorContainerLight = Color(0xFFFEE2E2)
val OnErrorContainerLight = Color(0xFF7F1D1D)

// ============================================================
// Unified Console System & Semantic Status Colors
// ============================================================
val StatusWii = Color(0xFF00B4FF)                // Wii — Cyan
val StatusGameCube = Color(0xFF5B4BFF)           // GameCube — Indigo
val StatusRetroAmber = Color(0xFFF59E0B)         // Retro / Emulators — Warm Amber
val StatusHomebrewEmerald = Color(0xFF10B981)    // Homebrew / WAD — Emerald

val StatusSuccess = Color(0xFF10B981)
val StatusWarning = Color(0xFFF59E0B)
val BackdropDeepNavy = WiiBlackBackground        // Alias to Wii Black anthracite

// Compatibility aliases used by dark-only components (e.g. OnboardingGuideDialog)
val WiiCyanDark = WiiBlackPrimary
val SurfaceDark = WiiBlackSurface
val OnSurfaceDark = WiiBlackOnSurface
