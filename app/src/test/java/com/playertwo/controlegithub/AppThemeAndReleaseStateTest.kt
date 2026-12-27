package com.playertwo.controlegithub

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

@Suppress("MagicNumber")
class AppThemeAndReleaseStateTest {
    @Test
    fun primaryContainerTokensUseBluePaletteInsteadOfMaterialPurpleFallback() {
        val materialDefaultLightPrimaryContainer = Color(0xFFEADDFF)
        val materialDefaultDarkPrimaryContainer = Color(0xFF4F378B)

        assertNotEquals(materialDefaultLightPrimaryContainer, LightColors.primaryContainer)
        assertNotEquals(materialDefaultDarkPrimaryContainer, DarkColors.primaryContainer)

        assertTrue(
            "Light primaryContainer should be blue-dominant",
            LightColors.primaryContainer.blue > LightColors.primaryContainer.red &&
                LightColors.primaryContainer.blue > LightColors.primaryContainer.green,
        )
        assertTrue(
            "Dark primaryContainer should be blue-dominant",
            DarkColors.primaryContainer.blue > DarkColors.primaryContainer.red &&
                DarkColors.primaryContainer.blue > DarkColors.primaryContainer.green,
        )
    }

    @Test
    fun primaryContainerRolesPassWcagAaContrastInLightAndDarkModes() {
        listOf(LightColors, DarkColors).forEach { scheme ->
            assertWcagAaContrast(scheme.onPrimaryContainer, scheme.primaryContainer)
            assertWcagAaContrast(scheme.onSurfaceVariant, scheme.primaryContainer)
            assertWcagAaContrast(scheme.primary, scheme.primaryContainer)
            assertWcagAaContrast(scheme.onPrimary, scheme.primary)
            assertWcagAaContrast(scheme.error, scheme.primaryContainer)
        }
    }

    @Test
    fun surfaceVariantTokensPassWcagAaContrastInLightAndDarkModes() {
        val materialDefaultLightSurfaceVariant = Color(0xFFE7E0EC)
        val materialDefaultDarkSurfaceVariant = Color(0xFF49454F)

        assertNotEquals(materialDefaultLightSurfaceVariant, LightColors.surfaceVariant)
        assertNotEquals(materialDefaultDarkSurfaceVariant, DarkColors.surfaceVariant)

        listOf(LightColors, DarkColors).forEach { scheme ->
            assertWcagAaContrast(scheme.primary, scheme.surfaceVariant)
            assertWcagAaContrast(scheme.onSurfaceVariant, scheme.surfaceVariant)
        }
    }

    @Test
    fun resolveReleaseAssetByIdFindsMatchingAssetOrReturnsNull() {
        val apk =
            GitHubReleaseAsset(
                id = 101L,
                name = "app-release.apk",
                sizeBytes = 4_096L,
                downloadCount = 2L,
                contentType = "application/vnd.android.package-archive",
                browserDownloadUrl = "https://github.com/owner/repo/releases/download/v1.0.0/app-release.apk",
                digestSha256 = null,
            )
        val checksum =
            GitHubReleaseAsset(
                id = 202L,
                name = "SHA256SUMS.txt",
                sizeBytes = 128L,
                downloadCount = 1L,
                contentType = "text/plain",
                browserDownloadUrl = "https://github.com/owner/repo/releases/download/v1.0.0/SHA256SUMS.txt",
                digestSha256 = null,
            )

        val assets = listOf(apk, checksum)
        assertEquals(apk, resolveReleaseAssetById(assets, 101L))
        assertEquals(checksum, resolveReleaseAssetById(assets, 202L))
        assertNull(resolveReleaseAssetById(assets, null))
        assertNull(resolveReleaseAssetById(assets, 999L))
        assertNull(resolveReleaseAssetById(emptyList(), 101L))
    }

    private fun assertWcagAaContrast(
        foreground: Color,
        background: Color,
    ) {
        val lighter = maxOf(relativeLuminance(foreground), relativeLuminance(background))
        val darker = minOf(relativeLuminance(foreground), relativeLuminance(background))
        val ratio = (lighter + 0.05) / (darker + 0.05)
        assertTrue(
            "Contrast $foreground on $background was ${"%.2f".format(ratio)}:1 (expected >= 4.5:1)",
            ratio >= 4.5,
        )
    }

    private fun relativeLuminance(color: Color): Double {
        fun linear(channel: Float): Double {
            val value = channel.toDouble()
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
    }
}
