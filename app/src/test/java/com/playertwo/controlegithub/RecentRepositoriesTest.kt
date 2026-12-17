package com.playertwo.controlegithub

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class RecentRepositoriesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `applyRecentVisit orders by MRU and deduplicates case-insensitively without exceeding 10 items`() {
        var list = emptyList<RecentRepositoryEntry>()

        for (index in 1..12) {
            list =
                applyRecentVisit(
                    current = list,
                    entry =
                        RecentRepositoryEntry(
                            id = index.toLong(),
                            owner = "octocat",
                            name = "repo-$index",
                            fullName = "octocat/repo-$index",
                        ),
                )
        }

        assertEquals(MAX_RECENT_REPOSITORIES, list.size)
        assertEquals("octocat/repo-12", list.first().fullName)
        assertEquals("octocat/repo-3", list.last().fullName)

        // Revisit repo-5 with different casing moves it to index 0 without duplicating
        list =
            applyRecentVisit(
                current = list,
                entry =
                    RecentRepositoryEntry(
                        id = 5L,
                        owner = "OctoCat",
                        name = "Repo-5",
                        fullName = "OctoCat/Repo-5",
                        isPrivate = true,
                    ),
            )

        assertEquals(MAX_RECENT_REPOSITORIES, list.size)
        assertEquals("OctoCat/Repo-5", list.first().fullName)
        assertEquals(5L, list.first().id)
        assertTrue(list.first().isPrivate)
        assertEquals(1, list.count { it.fullName.equals("octocat/repo-5", ignoreCase = true) })
    }

    @Test
    fun `applyRecentVisit preserves positive id when revisited with unresolved id and updates unresolved id when resolved`() {
        val initial =
            applyRecentVisit(
                current = emptyList(),
                entry =
                    RecentRepositoryEntry(
                        id = UNRESOLVED_GITHUB_REPOSITORY_ID,
                        owner = "octocat",
                        name = "hello-world",
                        fullName = "octocat/hello-world",
                    ),
            )
        assertEquals(UNRESOLVED_GITHUB_REPOSITORY_ID, initial.single().id)

        val resolved =
            applyRecentVisit(
                current = initial,
                entry =
                    RecentRepositoryEntry(
                        id = 42L,
                        owner = "octocat",
                        name = "hello-world",
                        fullName = "octocat/hello-world",
                        isPrivate = true,
                    ),
            )
        assertEquals(42L, resolved.single().id)
        assertTrue(resolved.single().isPrivate)

        val revisitedUnresolved =
            applyRecentVisit(
                current = resolved,
                entry =
                    RecentRepositoryEntry(
                        id = UNRESOLVED_GITHUB_REPOSITORY_ID,
                        owner = "octocat",
                        name = "hello-world",
                        fullName = "octocat/hello-world",
                        isPrivate = true,
                    ),
            )
        assertEquals(42L, revisitedUnresolved.single().id)
    }

    @Test
    fun `applyRecentVisit ignores invalid entries`() {
        val valid =
            listOf(
                RecentRepositoryEntry(
                    id = 1L,
                    owner = "octocat",
                    name = "valid",
                    fullName = "octocat/valid",
                ),
            )

        assertEquals(
            valid,
            applyRecentVisit(
                valid,
                RecentRepositoryEntry(id = 2L, owner = "octocat", name = "other", fullName = "wrong/other"),
            ),
        )
        assertEquals(
            valid,
            applyRecentVisit(
                valid,
                RecentRepositoryEntry(id = -1L, owner = "octocat", name = "neg", fullName = "octocat/neg"),
            ),
        )
        assertEquals(
            valid,
            applyRecentVisit(
                valid,
                RecentRepositoryEntry(id = 3L, owner = "octo cat", name = "space", fullName = "octo cat/space"),
            ),
        )
    }

    @Test
    fun `encode and decode recent repositories round trip and ignore malformed items`() {
        val entries =
            listOf(
                RecentRepositoryEntry(id = 10L, owner = "octocat", name = "first", fullName = "octocat/first", isPrivate = true),
                RecentRepositoryEntry(id = 20L, owner = "octocat", name = "second", fullName = "octocat/second", isPrivate = false),
            )

        val encoded = encodeRecentRepositories(entries)
        val decoded = decodeRecentRepositories(encoded)
        assertEquals(entries, decoded)
        assertEquals(emptyList<RecentRepositoryEntry>(), decodeRecentRepositories("not-json"))
    }

    @Test
    fun `in memory store isolates accounts and clears on logout`() =
        runBlocking {
            val store = InMemoryRecentRepositoriesStore()
            val aliceEntry = RecentRepositoryEntry(id = 1L, owner = "alice", name = "alpha", fullName = "alice/alpha")
            val bobEntry = RecentRepositoryEntry(id = 2L, owner = "bob", name = "beta", fullName = "bob/beta")

            store.recordVisit("Alice", aliceEntry)
            store.recordVisit("bob", bobEntry)

            assertEquals(listOf(aliceEntry), store.load("alice"))
            assertEquals(listOf(bobEntry), store.load("BOB"))

            assertTrue(clearRecentRepositoriesBeforeLogout("ALICE", store))
            assertTrue(store.load("alice").isEmpty())
            assertEquals(listOf(bobEntry), store.load("bob"))
        }

    @Test
    fun `in memory store observe emits live updates for visits and clear isolated by account`() =
        runBlocking {
            val store = InMemoryRecentRepositoriesStore()
            val aliceEntry1 = RecentRepositoryEntry(id = 1L, owner = "alice", name = "alpha", fullName = "alice/alpha")
            val aliceEntry2 = RecentRepositoryEntry(id = 2L, owner = "alice", name = "gamma", fullName = "alice/gamma")
            val bobEntry = RecentRepositoryEntry(id = 3L, owner = "bob", name = "beta", fullName = "bob/beta")

            val emissions = CopyOnWriteArrayList<List<RecentRepositoryEntry>>()
            val collector =
                launch(Dispatchers.Unconfined) {
                    store.observe("Alice").collect { emissions += it }
                }
            try {
                assertEquals(listOf(emptyList<RecentRepositoryEntry>()), emissions)

                store.recordVisit("bob", bobEntry)
                assertEquals(1, emissions.size)

                store.recordVisit("ALICE", aliceEntry1)
                assertEquals(listOf(aliceEntry1), emissions.last())

                store.recordVisit("alice", aliceEntry2)
                assertEquals(listOf(aliceEntry2, aliceEntry1), emissions.last())

                store.clear("alice")
                assertEquals(emptyList<RecentRepositoryEntry>(), emissions.last())
            } finally {
                collector.cancelAndJoin()
            }

            assertEquals(emptyList<RecentRepositoryEntry>(), store.observe("   ").first())
        }

    @Test
    fun `data store observe emits live updates on recordVisit and clear`() =
        runBlocking {
            val file = File(tempFolder.newFolder("recent-prefs"), "recent_repositories.preferences_pb")
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.IO)
            try {
                val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
                val store = DataStoreRecentRepositoriesStore(dataStore)
                val firstEntry =
                    RecentRepositoryEntry(
                        id = 10L,
                        owner = "octocat",
                        name = "one",
                        fullName = "octocat/one",
                    )
                val secondEntry =
                    RecentRepositoryEntry(
                        id = 20L,
                        owner = "octocat",
                        name = "two",
                        fullName = "octocat/two",
                    )

                assertEquals(emptyList<RecentRepositoryEntry>(), store.observe("octocat").first())

                store.recordVisit("OctoCat", firstEntry)
                assertEquals(listOf(firstEntry), store.observe("octocat").first())

                store.recordVisit("octocat", secondEntry)
                assertEquals(listOf(secondEntry, firstEntry), store.observe("OCTOCAT").first())

                store.clear("octocat")
                assertEquals(emptyList<RecentRepositoryEntry>(), store.observe("octocat").first())
                assertEquals(emptyList<RecentRepositoryEntry>(), store.observe("  ").first())
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun `data store observe falls back to empty list on IOException`() =
        runBlocking {
            val failingDataStore =
                object : DataStore<Preferences> {
                    override val data: Flow<Preferences> = flow { throw IOException("disk failure") }

                    override suspend fun updateData(
                        transform: suspend (t: Preferences) -> Preferences,
                    ): Preferences = throw IOException("disk failure")
                }
            val store = DataStoreRecentRepositoriesStore(failingDataStore)
            assertEquals(emptyList<RecentRepositoryEntry>(), store.observe("octocat").first())
        }

    @Test
    fun `default observe fallback delegates to load for custom store implementations`() =
        runBlocking {
            val entry = RecentRepositoryEntry(id = 7L, owner = "octocat", name = "legacy", fullName = "octocat/legacy")
            val customStore =
                object : RecentRepositoriesStore {
                    override suspend fun load(accountLogin: String): List<RecentRepositoryEntry> = listOf(entry)

                    override suspend fun recordVisit(
                        accountLogin: String,
                        entry: RecentRepositoryEntry,
                    ): List<RecentRepositoryEntry> = listOf(entry)

                    override suspend fun clear(accountLogin: String) = Unit
                }

            assertEquals(listOf(entry), customStore.observe("octocat").first())
        }
}
