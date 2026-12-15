package com.playertwo.controlegithub

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

class MarkdownEditorTest {
    @Test fun boldWrapsSelectionAndInsertsMarkersWhenEmpty() {
        val wrapped = applyMarkdownShortcut("abc", 1, 2, MarkdownShortcut.BOLD)
        assertEquals("a**b**c", wrapped.text)
        assertEquals(3..3, wrapped.selection)

        val inserted = applyMarkdownShortcut("a", 1, 1, MarkdownShortcut.BOLD)
        assertEquals("a****", inserted.text)
        assertEquals(3..3, inserted.selection)
    }

    @Test fun listAndQuotePrefixTheCurrentLineOnce() {
        val listed = applyMarkdownShortcut("um\ndois", 3, 3, MarkdownShortcut.LIST)
        assertEquals("um\n- dois", listed.text)
        val again = applyMarkdownShortcut(listed.text, 5, 5, MarkdownShortcut.LIST)
        assertEquals("um\n- dois", again.text)

        val quoted = applyMarkdownShortcut("fala", 0, 4, MarkdownShortcut.QUOTE)
        assertEquals("> fala", quoted.text)
        assertEquals(
            "- um\n- dois\n- tres",
            applyMarkdownShortcut("um\ndois\ntres", 0, 12, MarkdownShortcut.LIST).text,
        )
        assertEquals(
            "- um\n- dois",
            applyMarkdownShortcut("- um\ndois", 0, 9, MarkdownShortcut.LIST).text,
        )
        assertEquals(
            "- \nhello",
            applyMarkdownShortcut("\nhello", 0, 0, MarkdownShortcut.LIST).text,
        )
    }

    @Test fun mentionQueryStopsAtWhitespaceAndFiltersRealLogins() {
        assertEquals("an", mentionQuery("oi @an", 6))
        assertNull(mentionQuery("email@ana", 9))
        assertNull(mentionQuery("oi @ana ", 8))
        assertEquals(listOf("Ana"), filterMentionLogins(listOf("Ana", "bob", ""), "an"))
        val inserted = insertMention("oi @an", 6, "Ana")
        assertEquals("oi @Ana ", inserted.text)
        assertEquals(8..8, inserted.selection)
    }

    @Test fun collaboratorFailureKeepsOnlyLoadedParticipants() {
        val json = """[{"login":"ada"},{"login":"ada"},{"login":" "},{"name":"x"}]"""
        assertEquals(listOf("ada"), parseCollaboratorLogins(json))
        assertEquals(
            listOf("ada", "Grace"),
            mergeMentionLogins(listOf("ada"), listOf("Grace", "ada")),
        )
        assertEquals(listOf("grace"), mergeMentionLogins(null, listOf("grace")))
        assertEquals(
            "/repos/acme/app/collaborators?per_page=100",
            githubCollaboratorsPath("acme/app"),
        )
    }

    @Test fun lookupUsesCollaboratorsAndDoesNotInventUsersOnForbidden() {
        mentionServer(200, """[{"login":"ada"}]""").use { server ->
            val found = lookupCollaborators(server.client(), "token", "acme/app")
            assertEquals(listOf("ada"), (found as CollaboratorLookup.Found).logins)
            assertTrue(server.path.startsWith("/repos/acme/app/collaborators"))
        }
        mentionServer(403, """{"message":"Forbidden"}""").use { server ->
            assertEquals(CollaboratorLookup.Unavailable, lookupCollaborators(server.client(), "token", "acme/app"))
        }
        mentionServer(401, """{"message":"Bad credentials"}""").use { server ->
            assertEquals(CollaboratorLookup.Unauthorized, lookupCollaborators(server.client(), "token", "acme/app"))
        }
    }

    @Test fun draftRoundTripIsScopedToAccountAndDeletedAfterSend() =
        runBlocking {
            val store = MemoryMarkdownDraftStore()
            val key = markdownDraftKey("Rafa", "acme/app", "issue-7-comment")
            store.save(key, "rascunho")
            assertEquals("rascunho", store.load(key))
            assertNull(store.load(markdownDraftKey("outra", "acme/app", "issue-7-comment")))
            store.delete(key)
            assertNull(store.load(key))
            store.save(key, "fica")
            store.clearAccount("Rafa")
            assertNull(store.load(key))
        }

    @Test fun mentionCacheExpiresAndDoesNotServeAnotherRepository() {
        var now = 1_000L
        val cache = MentionLoginCache(now = { now })
        cache.put("conta|acme/app", listOf("ada"))
        assertEquals(listOf("ada"), cache.get("conta|acme/app"))
        assertNull(cache.get("conta|other/app"))
        now += MENTION_CACHE_MILLIS
        assertNull(cache.get("conta|acme/app"))
    }

    @Test fun draftWriterCompletesOrderedWritesAfterScopeCancellation() =
        runBlocking {
            val firstSaveStarted = CompletableDeferred<Unit>()
            val allowFirstSaveToFinish = CompletableDeferred<Unit>()
            val operations = mutableListOf<String>()
            val backing = MemoryMarkdownDraftStore()
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        operations.add("start:$text")
                        if (text == "primeiro") {
                            firstSaveStarted.complete(Unit)
                            allowFirstSaveToFinish.await()
                        }
                        backing.save(key, text)
                        operations.add("end:$text")
                    }

                    override suspend fun delete(key: String) {
                        operations.add("start:delete")
                        backing.delete(key)
                        operations.add("end:delete")
                    }

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 0L)
            val key = markdownDraftKey("rafa", "acme/app", "pr-1-comment")
            val scope = CoroutineScope(Job() + Dispatchers.Default)

            val firstJob = writer.persist(scope, store, key, "primeiro")
            firstSaveStarted.await()
            val secondJob = writer.persist(scope, store, key, "segundo")
            val deleteJob = writer.persist(scope, store, key, "")

            scope.cancel()
            allowFirstSaveToFinish.complete(Unit)

            firstJob.join()
            secondJob.join()
            deleteJob.join()

            assertEquals(
                listOf("start:primeiro", "end:primeiro", "start:delete", "end:delete"),
                operations,
            )
            assertNull(backing.load(key))
            assertEquals(0, writer.activeKeyCountForTest())
        }

    @Test fun draftWriterCoalescesFiftyRapidWritesDuringActiveSave() =
        runBlocking {
            val firstSaveStarted = CompletableDeferred<Unit>()
            val allowFirstSaveToFinish = CompletableDeferred<Unit>()
            val savedTexts = mutableListOf<String>()
            val backing = MemoryMarkdownDraftStore()
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        savedTexts.add(text)
                        if (savedTexts.size == 1) {
                            firstSaveStarted.complete(Unit)
                            allowFirstSaveToFinish.await()
                        }
                        backing.save(key, text)
                    }

                    override suspend fun delete(key: String) = backing.delete(key)

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 0L)
            val key = markdownDraftKey("rafa", "acme/app", "issue-42-comment")
            val scope = CoroutineScope(Job() + Dispatchers.Default)

            val jobs = mutableListOf<Job>()
            val builder = StringBuilder()
            repeat(50) { index ->
                builder.append(('a'.code + (index % 26)).toChar())
                jobs.add(writer.persist(scope, store, key, builder.toString()))
                if (index == 0) {
                    firstSaveStarted.await()
                }
            }

            allowFirstSaveToFinish.complete(Unit)
            jobs.forEach { it.join() }

            assertTrue("Expected at most 2 saves, got ${savedTexts.size}: $savedTexts", savedTexts.size <= 2)
            assertEquals(builder.toString(), backing.load(key))
            assertEquals(0, writer.activeKeyCountForTest())
            scope.cancel()
        }

    @Test fun coordinatedDeleteSupersedesQueuedSavesAndLeavesKeyAbsent() =
        runBlocking {
            val firstSaveStarted = CompletableDeferred<Unit>()
            val allowFirstSaveToFinish = CompletableDeferred<Unit>()
            val savedTexts = mutableListOf<String>()
            val backing = MemoryMarkdownDraftStore()
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        savedTexts.add(text)
                        if (text == "rascunho-1") {
                            firstSaveStarted.complete(Unit)
                            allowFirstSaveToFinish.await()
                        }
                        backing.save(key, text)
                    }

                    override suspend fun delete(key: String) = backing.delete(key)

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 0L)
            val key = markdownDraftKey("rafa", "acme/app", "issue-9-edit")
            val editorScope = CoroutineScope(Job() + Dispatchers.Default)
            val submitScope = CoroutineScope(Job() + Dispatchers.Default)

            val firstJob = writer.persist(editorScope, store, key, "rascunho-1")
            firstSaveStarted.await()
            val queuedJob = writer.persist(editorScope, store, key, "rascunho-2")
            val deleteJob =
                submitScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    writer.delete(store, key)
                }
            editorScope.cancel()
            allowFirstSaveToFinish.complete(Unit)

            firstJob.join()
            queuedJob.join()
            deleteJob.join()

            assertEquals(listOf("rascunho-1"), savedTexts)
            assertNull(backing.load(key))
            assertEquals(0, writer.activeKeyCountForTest())
            submitScope.cancel()
        }

    @Test fun coordinatedClearAccountPreventsInFlightAndQueuedSavesFromResurrecting() =
        runBlocking {
            val firstSaveStarted = CompletableDeferred<Unit>()
            val allowFirstSaveToFinish = CompletableDeferred<Unit>()
            val savedTexts = mutableListOf<String>()
            val backing = MemoryMarkdownDraftStore()
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        savedTexts.add(text)
                        if (text == "em-voo") {
                            firstSaveStarted.complete(Unit)
                            allowFirstSaveToFinish.await()
                        }
                        backing.save(key, text)
                    }

                    override suspend fun delete(key: String) = backing.delete(key)

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 0L)
            val key1 = markdownDraftKey("Rafa", "acme/app", "issue-1-comment")
            val key2 = markdownDraftKey("Rafa", "acme/app", "pr-2-comment")
            val otherAccountKey = markdownDraftKey("outra", "acme/app", "issue-1-comment")
            backing.save(key2, "antigo")
            backing.save(otherAccountKey, "mantido")
            val editorScope = CoroutineScope(Job() + Dispatchers.Default)
            val logoutScope = CoroutineScope(Job() + Dispatchers.Default)

            val inFlightJob = writer.persist(editorScope, store, key1, "em-voo")
            firstSaveStarted.await()
            val queuedJob = writer.persist(editorScope, store, key1, "na-fila")
            val clearJob =
                logoutScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    writer.clearAccount(store, "Rafa")
                }
            editorScope.cancel()
            allowFirstSaveToFinish.complete(Unit)

            inFlightJob.join()
            queuedJob.join()
            clearJob.join()

            assertEquals(listOf("em-voo"), savedTexts)
            assertNull(backing.load(key1))
            assertNull(backing.load(key2))
            assertEquals("mantido", backing.load(otherAccountKey))
            assertEquals(0, writer.activeKeyCountForTest())
            logoutScope.cancel()
        }

    @Test fun editorTextChangeGuardIgnoresCursorOnlyUpdates() {
        assertFalse(hasEditorTextChanged("texto", "texto"))
        assertFalse(hasEditorTextChanged("", ""))
        assertTrue(hasEditorTextChanged("texto", "texto!"))
        assertTrue(hasEditorTextChanged("texto", ""))
    }

    @Test fun resolveDraftLoadAutoRestoresEmptyFieldAndOffersRecoveryForNonEmptyConflict() {
        assertEquals(DraftLoadOutcome.NONE, resolveDraftLoad("", null))
        assertEquals(DraftLoadOutcome.NONE, resolveDraftLoad("", ""))
        assertEquals(DraftLoadOutcome.AUTO_RESTORE, resolveDraftLoad("", "rascunho salvo"))
        assertEquals(DraftLoadOutcome.NONE, resolveDraftLoad("texto atual", "texto atual"))
        assertEquals(DraftLoadOutcome.OFFER_RECOVERY, resolveDraftLoad("texto atual", "rascunho diferente"))
    }

    @Test fun draftWriterDeleteWaitsForInFlightSaveBeforeDeleting() =
        runBlocking {
            val saveStarted = CompletableDeferred<Unit>()
            val allowSaveToFinish = CompletableDeferred<Unit>()
            val backing = MemoryMarkdownDraftStore()
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        saveStarted.complete(Unit)
                        allowSaveToFinish.await()
                        backing.save(key, text)
                    }

                    override suspend fun delete(key: String) = backing.delete(key)

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 0L)
            val key = markdownDraftKey("rafa", "acme/app", "issue-7-edit")
            val scope = CoroutineScope(Job() + Dispatchers.Default)

            val saveJob = writer.persist(scope, store, key, "em andamento")
            saveStarted.await()
            allowSaveToFinish.complete(Unit)
            writer.delete(store, key)
            saveJob.join()
            scope.cancel()

            assertNull(backing.load(key))
        }

    @Test fun cursorOnlyFieldChangesDoNotTriggerDraftPersist() {
        val persisted = mutableListOf<String>()
        var field = TextFieldValue("rascunho", selection = TextRange(8))

        field = applyEditorFieldChange(field, field.copy(selection = TextRange(2))) { persisted.add(it) }
        field = applyEditorFieldChange(field, field.copy(selection = TextRange(0, 5))) { persisted.add(it) }
        field = applyEditorFieldChange(field, field.copy(composition = TextRange(0, 4))) { persisted.add(it) }

        assertEquals(TextRange(0, 5), field.selection)
        assertEquals(TextRange(0, 4), field.composition)
        assertTrue(persisted.isEmpty())

        field =
            applyEditorFieldChange(
                field,
                TextFieldValue("rascunho editado", selection = TextRange(16)),
            ) { persisted.add(it) }

        assertEquals("rascunho editado", field.text)
        assertEquals(listOf("rascunho editado"), persisted)
    }

    @Test fun draftWriterDebouncesAndCoalescesRapidBurst() =
        runBlocking {
            val backing = MemoryMarkdownDraftStore()
            val saved = mutableListOf<String>()
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        saved.add(text)
                        backing.save(key, text)
                    }

                    override suspend fun delete(key: String) = backing.delete(key)

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 60L)
            val key = markdownDraftKey("rafa", "acme/app", "issue-2-comment")
            val scope = CoroutineScope(Job() + Dispatchers.Default)

            writer.persist(scope, store, key, "a")
            writer.persist(scope, store, key, "ab")
            writer.persist(scope, store, key, "abc")
            val finalJob = writer.persist(scope, store, key, "abcd")

            finalJob.join()
            scope.cancel()

            assertEquals(listOf("abcd"), saved)
            assertEquals("abcd", backing.load(key))
            assertEquals(0, writer.activeKeyCountForTest())
        }

    @Test fun draftWriterFlushPersistsPendingDraftImmediatelyOnDisposal() =
        runBlocking {
            val backing = MemoryMarkdownDraftStore()
            val saves = AtomicInteger(0)
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        saves.incrementAndGet()
                        backing.save(key, text)
                    }

                    override suspend fun delete(key: String) = backing.delete(key)

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 5_000L)
            val key = markdownDraftKey("rafa", "acme/app", "issue-3-comment")
            val scope = CoroutineScope(Job() + Dispatchers.Default)

            writer.persist(scope, store, key, "rascunho pendente")
            assertNull(backing.load(key))

            val flushJob = writer.flush(scope, store, key)
            scope.cancel()
            flushJob.join()

            assertEquals(1, saves.get())
            assertEquals("rascunho pendente", backing.load(key))
            assertEquals(0, writer.activeKeyCountForTest())
        }

    @Test fun draftWriterDeleteCancelsPendingSaveAndPreventsResurrectionOnFlush() =
        runBlocking {
            val backing = MemoryMarkdownDraftStore()
            val firstSaveStarted = CompletableDeferred<Unit>()
            val allowFirstSaveToFinish = CompletableDeferred<Unit>()
            val operations = mutableListOf<String>()
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        operations.add("save:$text")
                        if (text == "em-voo") {
                            firstSaveStarted.complete(Unit)
                            allowFirstSaveToFinish.await()
                        }
                        backing.save(key, text)
                    }

                    override suspend fun delete(key: String) {
                        operations.add("delete")
                        backing.delete(key)
                    }

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 5_000L)
            val key = markdownDraftKey("rafa", "acme/app", "issue-4-comment")
            val scope = CoroutineScope(Job() + Dispatchers.Default)

            // Pending debounced save cancelled by submit delete before disposal flush
            writer.persist(scope, store, key, "antes-do-envio")
            writer.delete(store, key)
            writer.flush(scope, store, key).join()
            assertEquals(listOf("delete"), operations)
            assertNull(backing.load(key))
            assertEquals(0, writer.activeKeyCountForTest())

            // Submit delete racing with both an in-flight save and a newer pending debounced save
            operations.clear()
            writer.persist(scope, store, key, "em-voo")
            val inFlightFlush = writer.flush(scope, store, key)
            firstSaveStarted.await()

            writer.persist(scope, store, key, "depois-mas-cancelado")
            val submitDelete = async(Dispatchers.Default) { writer.delete(store, key) }
            allowFirstSaveToFinish.complete(Unit)

            inFlightFlush.join()
            submitDelete.await()
            writer.flush(scope, store, key).join()
            scope.cancel()

            assertEquals(listOf("save:em-voo", "delete"), operations)
            assertNull(backing.load(key))
            assertEquals(0, writer.activeKeyCountForTest())
        }

    @Test fun clearAccountCancelsPendingDebouncedSavesWithoutResurrection() =
        runBlocking {
            val backing = MemoryMarkdownDraftStore()
            val saves = AtomicInteger(0)
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        saves.incrementAndGet()
                        backing.save(key, text)
                    }

                    override suspend fun delete(key: String) = backing.delete(key)

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 5_000L)
            val key = markdownDraftKey("Rafa", "acme/app", "issue-5-comment")
            val scope = CoroutineScope(Job() + Dispatchers.Default)

            writer.persist(scope, store, key, "debounced-pendente")
            writer.clearAccount(store, "Rafa")
            writer.flush(scope, store, key).join()
            scope.cancel()

            assertEquals(0, saves.get())
            assertNull(backing.load(key))
            assertEquals(0, writer.activeKeyCountForTest())
        }

    @Test fun benchmarkDraftWritesForRapidEditsAndCursorMoves() =
        runBlocking {
            val backing = MemoryMarkdownDraftStore()
            val writeCount = AtomicInteger(0)
            val store =
                object : MarkdownDraftStore {
                    override suspend fun load(key: String): String? = backing.load(key)

                    override suspend fun save(
                        key: String,
                        text: String,
                    ) {
                        writeCount.incrementAndGet()
                        backing.save(key, text)
                    }

                    override suspend fun delete(key: String) {
                        writeCount.incrementAndGet()
                        backing.delete(key)
                    }

                    override suspend fun clearAccount(account: String) = backing.clearAccount(account)
                }
            val writer = MarkdownDraftWriter(debounceMillis = 60L)
            val key = markdownDraftKey("rafa", "acme/app", "benchmark-draft")
            val scope = CoroutineScope(Job() + Dispatchers.Default)

            val rapidEdits = 50
            val cursorMoves = 50
            var field = TextFieldValue("")
            var lastJob: Job? = null

            for (i in 1..rapidEdits) {
                val nextText = "a".repeat(i)
                field =
                    applyEditorFieldChange(field, TextFieldValue(nextText, TextRange(nextText.length))) { text ->
                        lastJob = writer.persist(scope, store, key, text)
                    }
            }
            for (i in 0 until cursorMoves) {
                val cursor = i % (field.text.length + 1)
                field =
                    applyEditorFieldChange(field, field.copy(selection = TextRange(cursor))) { text ->
                        lastJob = writer.persist(scope, store, key, text)
                    }
            }

            lastJob?.join()
            scope.cancel()

            assertEquals(1, writeCount.get())
            assertEquals("a".repeat(rapidEdits), backing.load(key))
            assertEquals(0, writer.activeKeyCountForTest())
        }

    private fun mentionServer(
        status: Int,
        body: String,
    ) = object : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var path = ""

        init {
            server.createContext("/") { exchange ->
                path = exchange.requestURI.toString()
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        fun client() =
            GitHubHttpClient(
                baseUrl = URI.create("http://127.0.0.1:${server.address.port}/"),
                connectTimeoutMillis = 1_000,
                readTimeoutMillis = 1_000,
            )

        override fun close() = server.stop(0)
    }
}
