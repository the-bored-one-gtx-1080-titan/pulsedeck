package com.example.ui.theme

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.data.local.AppThemeMode
import com.example.player.DynamicArtworkPalette

val LocalUseDarkTheme = staticCompositionLocalOf { false }

private val AmoledDarkColorScheme = darkColorScheme(
    primary = MonochromeAccentDark,
    onPrimary = AmoledBlack,
    primaryContainer = AmoledContainer,
    onPrimaryContainer = AmoledPrimaryText,
    secondary = Color(0xFFD4D4DC),
    onSecondary = AmoledBlack,
    secondaryContainer = Color(0xFF1D1D22),
    onSecondaryContainer = AmoledPrimaryText,
    tertiary = Color(0xFFB8B8C4),
    onTertiary = AmoledBlack,
    background = AmoledBlack,
    onBackground = AmoledPrimaryText,
    surface = AmoledBlack,
    onSurface = AmoledPrimaryText,
    surfaceVariant = AmoledElevated,
    onSurfaceVariant = AmoledSecondaryText,
    outline = AmoledHairline,
    outlineVariant = Color(0xFF1B1B20),
    error = PulseErrorDark,
    onError = AmoledBlack
)

private val CrispWhiteColorScheme = lightColorScheme(
    primary = MonochromeAccentLight,
    onPrimary = CrispWhite,
    primaryContainer = CrispSurfaceVariant,
    onPrimaryContainer = CrispInkPrimary,
    secondary = Color(0xFF3A3C45),
    onSecondary = CrispWhite,
    secondaryContainer = Color(0xFFEAECEF),
    onSecondaryContainer = CrispInkPrimary,
    tertiary = Color(0xFF525460),
    onTertiary = CrispWhite,
    background = CrispWhite,
    onBackground = CrispInkPrimary,
    surface = CrispWhite,
    onSurface = CrispInkPrimary,
    surfaceVariant = CrispSurfaceLow,
    onSurfaceVariant = CrispInkSecondary,
    outline = CrispHairline,
    outlineVariant = Color(0xFFECEDF1),
    error = PulseErrorLight,
    onError = CrispWhite
)

@Composable
fun PulseDeckTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    minecraftTextMode: Boolean = false,
    artworkPalette: DynamicArtworkPalette = DynamicArtworkPalette(),
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.AMOLED_BLACK -> true
        AppThemeMode.CRISP_WHITE -> false
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !useDark
                controller.isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    val baseScheme: ColorScheme = if (useDark) AmoledDarkColorScheme else CrispWhiteColorScheme

    val targetPrimary = artworkPalette.primary?.let { raw ->
        // Ensure album-art accent maintains crisp contrast against pure black or pure white
        if (useDark && raw.luminance() < 0.25f) baseScheme.primary
        else if (!useDark && raw.luminance() > 0.65f) baseScheme.primary
        else raw
    } ?: baseScheme.primary

    val targetSecondary = artworkPalette.secondary ?: baseScheme.secondary
    val targetTertiary = artworkPalette.tertiary ?: baseScheme.tertiary

    val animatedPrimary by animateColorAsState(
        targetValue = targetPrimary,
        animationSpec = tween(durationMillis = 500),
        label = "dynamicPrimary"
    )
    val animatedSecondary by animateColorAsState(
        targetValue = targetSecondary,
        animationSpec = tween(durationMillis = 500),
        label = "dynamicSecondary"
    )
    val animatedTertiary by animateColorAsState(
        targetValue = targetTertiary,
        animationSpec = tween(durationMillis = 500),
        label = "dynamicTertiary"
    )

    val adaptedScheme = baseScheme.copy(
        primary = animatedPrimary,
        onPrimary = if (animatedPrimary.luminance() > 0.48f) AmoledBlack else CrispWhite,
        secondary = animatedSecondary,
        onSecondary = if (animatedSecondary.luminance() > 0.48f) AmoledBlack else CrispWhite,
        tertiary = animatedTertiary,
        onTertiary = if (animatedTertiary.luminance() > 0.48f) AmoledBlack else CrispWhite
    )

    CompositionLocalProvider(LocalUseDarkTheme provides useDark) {
        MaterialTheme(
            colorScheme = adaptedScheme,
            typography = if (minecraftTextMode) PulseDeckMinecraftTypography else PulseDeckTypography,
            content = content
        )
    }
}

