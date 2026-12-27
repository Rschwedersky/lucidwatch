package com.lucidwatch.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme

// Palette Tokens — Night Horology Aesthetic
val ObsidianBlack = Color(0xFF0B0B0D)
val VelvetGraphite = Color(0xFF16161A)
val SatinGraphite = Color(0xFF1E1E24)
val DarkTitanium = Color(0xFF2E2E36)

val AmethystPurple = Color(0xFF9D4EDD)
val DeepAmethyst = Color(0xFF2D1447)
val SoftAmethystText = Color(0xFFEBD4FF)

val MustardGold = Color(0xFFD4A324)
val DeepGoldContainer = Color(0xFF382A06)
val SoftGoldText = Color(0xFFFFE7A3)

val PearlWhite = Color(0xFFF2F2F5)
val PlatinumGray = Color(0xFF8E8E98)

val RecordingCrimson = Color(0xFFCF6679)
val DeepRecordingCrimson = Color(0xFF4A121C)

val LucidWatchColorScheme =
        ColorScheme(
                primary = AmethystPurple,
                onPrimary = Color(0xFF140024),
                primaryContainer = DeepAmethyst,
                onPrimaryContainer = SoftAmethystText,
                secondary = MustardGold,
                onSecondary = Color(0xFF1F1600),
                secondaryContainer = DeepGoldContainer,
                onSecondaryContainer = SoftGoldText,
                tertiary = Color(0xFFB8A1D9),
                onTertiary = Color(0xFF231438),
                tertiaryContainer = Color(0xFF39294F),
                onTertiaryContainer = Color(0xFFECDCFF),
                background = ObsidianBlack,
                onBackground = PearlWhite,
                surfaceContainerLow = VelvetGraphite,
                surfaceContainer = SatinGraphite,
                surfaceContainerHigh = Color(0xFF26262E),
                onSurface = PearlWhite,
                onSurfaceVariant = PlatinumGray,
                outline = DarkTitanium,
                outlineVariant = Color(0xFF222228),
                error = RecordingCrimson,
                onError = Color(0xFF1E0005),
                errorContainer = DeepRecordingCrimson,
                onErrorContainer = Color(0xFFFFDAD9)
        )

@Composable
fun LucidWatchTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LucidWatchColorScheme, content = content)
}
