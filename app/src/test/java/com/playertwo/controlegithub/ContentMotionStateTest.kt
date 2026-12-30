package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContentMotionStateTest {
    private val folder = CodeListing.Directory(emptyList())
    private val pane = CodePane("app", "main", step = 1, listing = folder, error = null)

    private fun kind(
        pane: CodePane,
        isOffline: Boolean = false,
        isLoading: Boolean = false,
    ) = codePane(pane, isOffline, isLoading).kind

    @Test
    fun paneKindFollowsTheOrderOfTheScreen() {
        assertEquals(CodePaneKind.DIRECTORY, kind(pane))
        assertEquals(CodePaneKind.OFFLINE, kind(pane, isOffline = true))
        assertEquals(CodePaneKind.NO_REF, kind(pane.copy(ref = null)))
        assertEquals(CodePaneKind.LOADING, kind(pane.copy(listing = null, error = "Falhou"), isLoading = true))
        assertEquals("a lista fica durante a releitura", CodePaneKind.DIRECTORY, kind(pane, isLoading = true))
        assertEquals(CodePaneKind.ERROR, kind(pane.copy(error = "Falhou")))
        assertEquals(CodePaneKind.NONE, kind(pane.copy(listing = null)))
    }

    @Test
    fun onlyAnotherPlaceOrAnotherKindMovesThePane() {
        val shown = codePane(pane, isOffline = false, isLoading = false)
        assertEquals(shown.key, codePane(pane.copy(step = 0), isOffline = false, isLoading = true).key)
        assertNotEquals(shown.key, shown.copy(path = "app/src").key)
        assertNotEquals(shown.key, shown.copy(ref = "dev").key)
    }

    @Test
    fun depthCountsFoldersOnly() {
        assertEquals(0, codePathDepth(""))
        assertEquals(2, codePathDepth("app/src"))
        assertEquals(2, codePathDepth("app/src/"))
    }

    @Test
    fun downloadFractionUsesReceivedBytesAndNeverGuesses() {
        assertEquals(0.25f, ReleaseDownloadProgress(25, 100).fraction)
        assertEquals(1f, ReleaseDownloadProgress(120, 100).fraction)
        assertNull(ReleaseDownloadProgress(25, -1).fraction)
        assertEquals("Preparando download…", ReleaseDownloadProgress(0, -1).label)
        val quarter = "25% · ${formatByteSize(256)} de ${formatByteSize(1024)}"
        assertEquals(quarter, ReleaseDownloadProgress(256, 1024).label)
        assertEquals("${formatByteSize(256)} baixados", ReleaseDownloadProgress(256, -1).label)
    }
}
