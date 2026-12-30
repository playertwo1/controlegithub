package com.playertwo.controlegithub

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsModifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AccessibilityComponentsTest {
    private fun appFile(relativePath: String): File {
        val candidates =
            listOf(
                File(relativePath),
                File("app/$relativePath"),
                File("../app/$relativePath"),
            )
        return candidates.first { it.exists() }
    }

    @Test
    fun minTouchTargetSizeIs48Dp() {
        assertEquals(48.dp, MinTouchTargetSize)
    }

    @Test
    fun expandableStateLabelUsesPortugueseConventions() {
        assertEquals("Expandido", expandableStateLabel(expanded = true))
        assertEquals("Recolhido", expandableStateLabel(expanded = false))
    }

    @Test
    fun politeLiveRegionConfiguresPoliteModeAndMergesDescendants() {
        val semanticsModifier =
            Modifier.politeLiveRegion().foldIn<SemanticsModifier?>(null) { found, element ->
                found ?: (element as? SemanticsModifier)
            }
        assertNotNull("Modifier.politeLiveRegion() must attach a SemanticsModifier", semanticsModifier)
        val config = semanticsModifier!!.semanticsConfiguration
        assertTrue("politeLiveRegion must merge descendants", config.isMergingSemanticsOfDescendants)
        assertEquals(LiveRegionMode.Polite, config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test
    fun mainActivitySessionAndLogoutAlertsUsePoliteLiveRegionsWithoutWrappingButtons() {
        val source =
            appFile("src/main/java/com/playertwo/controlegithub/MainActivity.kt")
                .readText()
                .replace(Regex("""\s+"""), " ")

        val expectedAlertPatterns =
            listOf(
                """Text\(\s*"A sessão saiu da tela, mas o armazenamento seguro informou falha\."[^}]{0,160}""" +
                    """\.politeLiveRegion\(\)""",
                """Row\(\s*modifier = Modifier\.politeLiveRegion\(\)[^}]{0,200}"Restaurando sessão segura…"""",
                """Text\(\s*"Não foi possível validar a sessão agora\. Ela continua protegida no dispositivo\."""" +
                    """[^}]{0,160}\.politeLiveRegion\(\)""",
                """Text\(\s*"Não foi possível atualizar o armazenamento seguro da sessão\."[^}]{0,160}""" +
                    """\.politeLiveRegion\(\)""",
                """Text\(\s*"O armazenamento seguro informou uma falha na operação anterior\."[^}]{0,160}""" +
                    """\.politeLiveRegion\(\)""",
            )
        expectedAlertPatterns.forEach { pattern ->
            assertTrue("Expected politeLiveRegion() for pattern: $pattern", Regex(pattern).containsMatchIn(source))
        }

        val retryBlock =
            Regex("""if \(sessionRetry\)\s*\{[^}]*TextButton\(onClick = onRetrySession\)[^}]*\}""")
                .find(source)
                ?.value
        assertNotNull("Onboarding sessionRetry block should exist", retryBlock)
        val wrappedRetryButton =
            Regex("""politeLiveRegion\(\)[^{]*\{[^}]*TextButton\(onClick = onRetrySession\)""")
        assertFalse(
            "Retry TextButton must remain outside merged politeLiveRegion()",
            wrappedRetryButton.containsMatchIn(retryBlock!!),
        )
    }

    @Test
    fun repositoriesScreenAlertsUsePoliteLiveRegionsWithoutWrappingRetryButton() {
        val source =
            appFile("src/main/java/com/playertwo/controlegithub/GitHubRepositoriesScreen.kt")
                .readText()
                .replace(Regex("""\s+"""), " ")

        val expectedAlertPatterns =
            listOf(
                """Text\(\s*"Não foi possível apagar ou restaurar favoritos\. Tente sair novamente\."[^}]{0,160}""" +
                    """\.politeLiveRegion\(\)""",
                """Text\(\s*"Não foi possível encerrar a sessão segura\. Tente sair novamente\."[^}]{0,160}""" +
                    """\.politeLiveRegion\(\)""",
                """Row\(\s*modifier = Modifier\.politeLiveRegion\(\)[^}]{0,200}"Carregando repositórios…"""",
                """Text\(\s*"Não foi possível carregar favoritos"[^}]{0,160}""" +
                    """Modifier\.weight\(1f\)\.politeLiveRegion\(\)""",
                """Text\(\s*"Não foi possível salvar o favorito"[^}]{0,160}\.politeLiveRegion\(\)""",
                """Text\(\s*"Carregando favoritos…"[^}]{0,160}\.politeLiveRegion\(\)""",
            )
        expectedAlertPatterns.forEach { pattern ->
            assertTrue("Expected politeLiveRegion() for pattern: $pattern", Regex(pattern).containsMatchIn(source))
        }

        val favoritesLoadErrorBlock =
            Regex("""favoritesLoadError -> \{.*?favoritesWriteError ->""").find(source)?.value
        assertNotNull("favoritesLoadError branch should exist", favoritesLoadErrorBlock)
        assertFalse(
            "favoritesLoadError Row must not apply politeLiveRegion() around retry TextButton",
            Regex("""Row\([^)]*politeLiveRegion\(\)""").containsMatchIn(favoritesLoadErrorBlock!!),
        )
        assertTrue(favoritesLoadErrorBlock.contains("""TextButton(onClick = { favoritesRetry++ })"""))
    }
}
