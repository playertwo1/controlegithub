package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.closeSoftKeyboard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MarkdownEditorUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun previewRendersWithTheReadingComponent() {
        compose.setContent {
            var text by remember { mutableStateOf("") }
            MarkdownEditor(
                value = text,
                onValueChange = { text = it },
                label = "Corpo",
                fieldTag = "editor_body",
            )
        }
        compose.onNodeWithTag("editor_body").performTextInput("**negrito**")
        compose.onNodeWithTag("editor_body_preview").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("editor_body_rendered").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("**negrito**").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("negrito").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("negrito").assertIsDisplayed()
    }

    @Test fun draftRestoresAfterLeavingTheEditor() {
        val store = MemoryMarkdownDraftStore()
        val key = markdownDraftKey("conta", "acme/app", "issue-1-comment")
        val shown = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    if (shown.value) EditorHarness(store, key)
                }
            }
        }
        compose.onNodeWithTag("editor_body").performTextInput("rascunho local")
        closeSoftKeyboard()
        compose.waitUntil(10_000) { runBlocking { store.load(key) } == "rascunho local" }
        shown.value = false
        compose.waitForIdle()
        shown.value = true
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("rascunho local").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("editor_body_draft_restored_banner").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("rascunho local").assertIsDisplayed()
        compose.onNodeWithTag("editor_body_draft_restored_banner").assertIsDisplayed()
        compose.onNodeWithTag("editor_body_draft_restored_discard_button").performClick()
        compose.waitUntil(10_000) {
            runBlocking { store.load(key) } == null &&
                compose.onAllNodesWithTag("editor_body_draft_restored_banner").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("rascunho local").assertDoesNotExist()
    }

    @Test fun nonEmptyInitialTextShowsRecoveryBannerWithRestoreAndDiscard() {
        val store = MemoryMarkdownDraftStore()
        val key = markdownDraftKey("conta", "acme/app", "issue-2-edit")
        runBlocking { store.save(key, "rascunho salvo antes do crash") }

        compose.setContent {
            CompositionLocalProvider(LocalMarkdownDraftStore provides store) {
                var text by remember { mutableStateOf("texto atual do GitHub") }
                MarkdownEditor(
                    value = text,
                    onValueChange = { text = it },
                    label = "Descrição (opcional)",
                    fieldTag = "editor_body",
                    draftKey = key,
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("editor_body_draft_recovery_banner").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("texto atual do GitHub").assertIsDisplayed()
        compose.onNodeWithText("rascunho salvo antes do crash").assertDoesNotExist()

        compose.onNodeWithTag("editor_body_draft_restore_button").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("editor_body_draft_recovery_banner").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("rascunho salvo antes do crash").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("rascunho salvo antes do crash").assertIsDisplayed()
    }

    @Test fun discardingRecoveryBannerKeepsLiveTextAndDeletesStoredDraft() {
        val store = MemoryMarkdownDraftStore()
        val key = markdownDraftKey("conta", "acme/app", "issue-3-edit")
        runBlocking { store.save(key, "rascunho obsoleto") }

        compose.setContent {
            CompositionLocalProvider(LocalMarkdownDraftStore provides store) {
                var text by remember { mutableStateOf("texto vivo do GitHub") }
                MarkdownEditor(
                    value = text,
                    onValueChange = { text = it },
                    label = "Descrição (opcional)",
                    fieldTag = "editor_body",
                    draftKey = key,
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("editor_body_draft_recovery_banner").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("editor_body_draft_discard_button").performClick()
        compose.waitUntil(10_000) {
            runBlocking { store.load(key) } == null &&
                compose.onAllNodesWithTag("editor_body_draft_recovery_banner").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("texto vivo do GitHub").assertIsDisplayed()
    }

    @Test fun lazyColumnScrollPreservesPreviewCursorAndDelayedDraftWrites() {
        val backing = MemoryMarkdownDraftStore()
        val key = markdownDraftKey("conta", "acme/app", "pr-9-comment")
        val saveStarted = CompletableDeferred<Unit>()
        val releaseSave = CompletableDeferred<Unit>()
        val store =
            object : MarkdownDraftStore {
                override suspend fun load(key: String): String? = backing.load(key)

                override suspend fun save(
                    key: String,
                    text: String,
                ) {
                    saveStarted.complete(Unit)
                    releaseSave.await()
                    backing.save(key, text)
                }

                override suspend fun delete(key: String) = backing.delete(key)

                override suspend fun clearAccount(account: String) = backing.clearAccount(account)
            }

        compose.setContent {
            CompositionLocalProvider(LocalMarkdownDraftStore provides store) {
                var text by remember { mutableStateOf("") }
                LazyColumn(modifier = Modifier.fillMaxSize().testTag("editor_list")) {
                    item(key = "editor") {
                        MarkdownEditor(
                            value = text,
                            onValueChange = { text = it },
                            label = "Corpo",
                            fieldTag = "editor_body",
                            draftKey = key,
                        )
                    }
                    items(30, key = { index -> "spacer_$index" }) {
                        Box(Modifier.fillMaxWidth().height(120.dp))
                    }
                    item(key = "bottom") {
                        Box(Modifier.fillMaxWidth().height(120.dp).testTag("list_bottom"))
                    }
                }
            }
        }

        compose.onNodeWithTag("editor_body").performTextInput("abcdef")
        compose.waitUntil(10_000) { saveStarted.isCompleted }
        compose.onNodeWithTag("editor_body").performTextInputSelection(TextRange(3))
        compose.onNodeWithTag("editor_body_preview").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("editor_body_rendered").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithTag("editor_list").performScrollToKey("bottom")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("editor_body_rendered").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithTag("editor_body_write").fetchSemanticsNodes().isEmpty()
        }

        releaseSave.complete(Unit)
        compose.waitUntil(10_000) { runBlocking { backing.load(key) } == "abcdef" }

        compose.onNodeWithTag("editor_list").performScrollToKey("editor")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("editor_body_rendered").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("editor_body_rendered").assertIsDisplayed()

        compose.onNodeWithTag("editor_body_write").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("editor_body").fetchSemanticsNodes().isNotEmpty()
        }
        val selection =
            compose
                .onNodeWithTag("editor_body")
                .fetchSemanticsNode()
                .config[SemanticsProperties.TextSelectionRange]
        assertEquals(TextRange(3), selection)
    }
}

@androidx.compose.runtime.Composable
private fun EditorHarness(
    store: MarkdownDraftStore,
    key: String,
) {
    CompositionLocalProvider(LocalMarkdownDraftStore provides store) {
        var text by remember { mutableStateOf("") }
        MarkdownEditor(
            value = text,
            onValueChange = { text = it },
            label = "Corpo",
            fieldTag = "editor_body",
            draftKey = key,
        )
    }
}
