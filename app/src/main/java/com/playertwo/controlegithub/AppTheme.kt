package com.playertwo.controlegithub

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

internal enum class AppThemeMode(
    val label: String,
) {
    SYSTEM("Sistema"),
    LIGHT("Claro"),
    DARK("Escuro"),
    ;

    companion object {
        fun fromStored(value: String?): AppThemeMode = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

internal val Context.preferencesDataStore by preferencesDataStore(name = "app_preferences")
private val themeModeKey = stringPreferencesKey("theme_mode")

internal class ThemePreferences(
    context: Context,
) {
    private val dataStore = context.preferencesDataStore

    val themeMode: Flow<AppThemeMode> =
        dataStore.data
            .map { preferences -> AppThemeMode.fromStored(preferences[themeModeKey]) }
            .catch { error ->
                if (error is IOException) emit(AppThemeMode.SYSTEM) else throw error
            }

    suspend fun setThemeMode(mode: AppThemeMode) {
        dataStore.edit { preferences -> preferences[themeModeKey] = mode.name }
    }
}

internal fun appIsDark(
    mode: AppThemeMode,
    systemIsDark: Boolean,
): Boolean =
    when (mode) {
        AppThemeMode.SYSTEM -> systemIsDark
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

@Immutable
internal data class DiffColors(
    val additionBackground: Color,
    val additionForeground: Color,
    val additionGutterForeground: Color,
    val deletionBackground: Color,
    val deletionForeground: Color,
    val deletionGutterForeground: Color,
    val hunkBackground: Color,
    val hunkForeground: Color,
    val contextBackground: Color,
    val contextForeground: Color,
    val contextGutterForeground: Color,
    val divider: Color,
)

@Suppress("MagicNumber")
internal val LightDiffColors =
    DiffColors(
        additionBackground = Color(0xFFE6F6EC),
        additionForeground = Color(0xFF115E31),
        additionGutterForeground = Color(0xFF166534),
        deletionBackground = Color(0xFFFDECEC),
        deletionForeground = Color(0xFF991B1B),
        deletionGutterForeground = Color(0xFF991B1B),
        hunkBackground = Color(0xFFE8F0FE),
        hunkForeground = Color(0xFF0B4A9E),
        contextBackground = Color.White,
        contextForeground = Color(0xFF17191C),
        contextGutterForeground = Color(0xFF424A54),
        divider = Color(0xFFD5D9DF),
    )

@Suppress("MagicNumber")
internal val DarkDiffColors =
    DiffColors(
        additionBackground = Color(0xFF122B1D),
        additionForeground = Color(0xFF8CE9A8),
        additionGutterForeground = Color(0xFF7CE09B),
        deletionBackground = Color(0xFF34171A),
        deletionForeground = Color(0xFFFFB4B8),
        deletionGutterForeground = Color(0xFFFFA1A7),
        hunkBackground = Color(0xFF142642),
        hunkForeground = Color(0xFF9DC5FF),
        contextBackground = Color(0xFF1C1C1E),
        contextForeground = Color(0xFFF5F5F7),
        contextGutterForeground = Color(0xFFC1CAD5),
        divider = Color(0xFF494B50),
    )

internal val LocalDiffColors = staticCompositionLocalOf { LightDiffColors }

@Composable
internal fun ControleTheme(
    mode: AppThemeMode,
    isModeKnown: Boolean = true,
    content: @Composable () -> Unit,
) {
    val darkness = followedDarkness(appIsDark(mode, isSystemInDarkTheme()), isModeKnown)
    val colors = remember(darkness) { schemeAt(darkness) }
    val diffColors = remember(darkness) { diffColorsAt(darkness) }
    CompositionLocalProvider(LocalDiffColors provides diffColors) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}

@Suppress("MagicNumber")
internal val LightColors =
    lightColorScheme(
        primary = Color(0xFF0052A4),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFE3EEFC),
        onPrimaryContainer = Color(0xFF0F2F57),
        secondaryContainer = Color(0xFFD7E5F8),
        onSecondaryContainer = Color(0xFF17365D),
        background = Color(0xFFF7F8FA),
        onBackground = Color(0xFF17191C),
        surface = Color.White,
        onSurface = Color(0xFF17191C),
        surfaceVariant = Color(0xFFECEFF4),
        onSurfaceVariant = Color(0xFF424A54),
        outlineVariant = Color(0xFFD5D9DF),
    )

@Suppress("MagicNumber")
internal val DarkColors =
    darkColorScheme(
        primary = Color(0xFF80B3FF),
        onPrimary = Color(0xFF06254B),
        primaryContainer = Color(0xFF122B4F),
        onPrimaryContainer = Color(0xFFD6E7FF),
        secondaryContainer = Color(0xFF153562),
        onSecondaryContainer = Color(0xFFD6E7FF),
        background = Color(0xFF080808),
        onBackground = Color(0xFFF5F5F7),
        surface = Color(0xFF1C1C1E),
        onSurface = Color(0xFFF5F5F7),
        surfaceVariant = Color(0xFF23262C),
        onSurfaceVariant = Color(0xFFC1CAD5),
        outlineVariant = Color(0xFF494B50),
    )
